import json

import httpx
import pytest
from psycopg.types.json import Jsonb

from conftest import png_bytes
from pantry import db, identify, lookup
from pantry.config import settings

CODE = "012345678905"
HOOK_HOST = "hook.example.test"


@pytest.fixture
def claude(monkeypatch, fake_web):
    """A stand-in for the n8n hook that records what it was sent."""
    handlers, calls = fake_web
    monkeypatch.setattr(settings, "claude_hook_url", f"https://{HOOK_HOST}/webhook/pantry-identify")
    monkeypatch.setattr(settings, "claude_hook_key", "test-key")
    monkeypatch.setattr(settings, "claude_daily", 5)
    sent = []
    answers = {}

    def hook(request: httpx.Request):
        assert request.headers["x-pantry-key"] == "test-key"
        body = json.loads(request.content)
        sent.append(body)
        reply = {"ok": True, "error": "", "known": False, "name": "", "brand": "", "size": "", "category": "",
                 "confidence": 0, "reason": "not sure"}
        reply.update(answers.get(body["mode"], {}))
        return httpx.Response(200, json=reply)

    handlers[HOOK_HOST] = hook
    handlers["world.openfoodfacts.org"] = lambda r: httpx.Response(404)
    yield sent, answers


def test_miss_offers_claude_only_when_set_up(api, fake_web, monkeypatch):
    handlers, _ = fake_web
    handlers["world.openfoodfacts.org"] = lambda r: httpx.Response(404)
    assert api.get(f"/lookup/{CODE}").json()["can_identify"] is False
    monkeypatch.setattr(settings, "claude_hook_url", "https://hook.example.test/x")
    monkeypatch.setattr(settings, "claude_hook_key", "k")
    assert api.get(f"/lookup/{CODE}").json()["can_identify"] is True


def test_barcode_guess_below_the_bar_is_never_shown(api, claude):
    sent, answers = claude
    answers["barcode"] = {"known": True, "name": "Tomato Soup", "brand": "Acme", "confidence": 0.6}
    body = api.post(f"/identify/{CODE}/barcode").json()
    assert body["asked"] is True and body["known"] is False and body["name"] == ""
    assert sent[0]["mode"] == "barcode" and sent[0]["barcode"] == CODE
    # Asked once: the same barcode isn't sent again.
    again = api.post(f"/identify/{CODE}/barcode").json()
    assert again["cached"] is True and len(sent) == 1
    # Nothing was saved as a product.
    assert db.fetch_value("SELECT count(*) AS n FROM lookup_cache WHERE found", default=0) == 0


def test_confident_barcode_answer_is_returned_not_saved(api, claude):
    _, answers = claude
    answers["barcode"] = {"known": True, "name": "Tomato Soup", "brand": "Acme", "size": "10 oz",
                          "category": "Canned soup", "confidence": 0.95, "reason": "listed on a barcode site",
                          "source_url": "https://www.barcodes.example/upc/012345678905?ref=x#top"}
    body = api.post(f"/identify/{CODE}/barcode").json()
    assert body["known"] is True and body["name"] == "Tomato Soup" and body["source"] == "Claude (barcode)"
    assert body["found_at"] == "https://www.barcodes.example/upc/012345678905"
    assert db.fetch_value("SELECT count(*) AS n FROM lookup_cache WHERE found", default=0) == 0


PAGE = "https://www.barcodes.example/upc/012345678905"
PICTURE = "https://img.example/p/soup.jpg?w=450&h=450"


def test_barcode_answer_keeps_the_picture_shown_on_its_page(api, claude, fake_web):
    handlers, _ = fake_web
    _, answers = claude
    answers["barcode"] = {"known": True, "name": "Tomato Soup", "confidence": 0.9, "source_url": PAGE, "image_url": PICTURE}
    handlers["www.barcodes.example"] = lambda r: httpx.Response(
        200, text=f'<html><img src="{PICTURE.replace("&", "&amp;")}"></html>')
    handlers["img.example"] = lambda r: httpx.Response(200, content=png_bytes(), headers={"content-type": "image/png"})
    body = api.post(f"/identify/{CODE}/barcode").json()
    assert body["known"] is True and body["image"].startswith("/images/")
    assert api.get(body["image"]).status_code == 200
    # Accepting it keeps the server's copy as the product's picture.
    accepted = api.post(f"/identify/{CODE}/accept", json={
        "name": "Tomato Soup", "source": "Claude (barcode)", "image": body["image"], "found_at": PAGE}).json()
    assert accepted["image"] == body["image"]


def test_barcode_picture_not_on_its_page_is_dropped(api, claude, fake_web):
    handlers, _ = fake_web
    _, answers = claude
    answers["barcode"] = {"known": True, "name": "Tomato Soup", "confidence": 0.9, "source_url": PAGE, "image_url": PICTURE}
    handlers["www.barcodes.example"] = lambda r: httpx.Response(200, text="<html>no pictures here</html>")
    handlers["img.example"] = lambda r: httpx.Response(200, content=png_bytes(), headers={"content-type": "image/png"})
    body = api.post(f"/identify/{CODE}/barcode").json()
    assert body["known"] is True and body["image"] is None


def test_barcode_picture_on_a_private_address_is_never_fetched(api, claude, fake_web):
    handlers, calls = fake_web
    _, answers = claude
    inside = "https://internal.example.test/a.jpg"
    answers["barcode"] = {"known": True, "name": "Tomato Soup", "confidence": 0.9, "source_url": PAGE, "image_url": inside}
    handlers["www.barcodes.example"] = lambda r: httpx.Response(200, text=f'<img src="{inside}">')
    body = api.post(f"/identify/{CODE}/barcode").json()
    assert body["image"] is None
    assert not any("internal.example.test" in str(c) for c in calls)


def test_barcode_answer_without_a_page_is_never_shown(api, claude):
    _, answers = claude
    answers["barcode"] = {"known": True, "name": "Tomato Soup", "confidence": 0.95, "source_url": "http://x.example/a"}
    body = api.post(f"/identify/{CODE}/barcode").json()
    assert body["known"] is False and body["name"] == "" and body["found_at"] == ""


@pytest.mark.parametrize("url", ["", "http://a.example/x", "javascript:alert(1)", "https://user:pw@a.example/",
                                 "https://a.example:8443/x", "https://localhost/x", "https://10.0.0.1/x", 42])
def test_found_at_keeps_only_plain_https_pages(url):
    assert identify.found_at(url) == ""


def test_old_barcode_tries_from_before_web_search_are_asked_again(api, claude):
    sent, _ = claude
    with db.connect() as conn:
        conn.execute("INSERT INTO claude_tries (code, mode, answer, asked_at) VALUES (%s, 'barcode', %s, now())",
                     (CODE, Jsonb({"known": False, "reason": "old"})))
    body = api.post(f"/identify/{CODE}/barcode").json()
    assert body["cached"] is False and len(sent) == 1


def test_photo_is_kept_and_sent_small(api, claude):
    sent, answers = claude
    answers["photo"] = {"known": True, "name": "Black Beans", "brand": "Greenfield", "size": "15 oz",
                        "category": "Canned beans", "confidence": 0.9}
    big = png_bytes(size=(3000, 2000))
    body = api.post(f"/identify/{CODE}/photo", files={"file": ("front.png", big, "image/png")}).json()
    assert body["known"] is True and body["name"] == "Black Beans" and body["source"] == "Claude (photo)"
    assert body["image"].startswith("/images/") and api.get(body["image"]).status_code == 200
    assert sent[-1]["mode"] == "photo" and sent[-1]["media_type"] == "image/jpeg"
    assert len(sent[-1]["image_b64"]) <= identify.MAX_PHOTO_B64


def test_accept_saves_the_confirmed_answer_and_sources_never_overwrite_it(api, claude):
    accepted = api.post(f"/identify/{CODE}/accept", json={
        "name": "Black Beans", "brand": "Greenfield", "size": "15 oz", "category": "Canned beans",
        "source": "Claude (photo)"}).json()
    assert accepted["found"] and accepted["source"] == "Claude (photo)" and accepted["categories"] == ["Canned beans"]
    assert accepted["credit"] == "Identified by Claude, confirmed by you"
    looked = api.get(f"/lookup/{CODE}").json()
    assert looked["name"] == "Black Beans" and looked["can_identify"] is False
    refreshed = api.get(f"/lookup/{CODE}?refresh=true").json()
    assert refreshed["found"] and refreshed["name"] == "Black Beans"


def test_accept_credits_the_page_a_barcode_answer_came_from(api, claude):
    accepted = api.post(f"/identify/{CODE}/accept", json={
        "name": "Tomato Soup", "source": "Claude (barcode)",
        "found_at": "https://www.barcodes.example/upc/012345678905"}).json()
    assert accepted["credit"] == "Identified by Claude from www.barcodes.example, confirmed by you"


def test_accept_refuses_bad_answers(api, claude):
    assert api.post(f"/identify/{CODE}/accept", json={"name": "", "source": "Claude (photo)"}).status_code == 400
    assert api.post(f"/identify/{CODE}/accept", json={"name": "X", "source": "Kroger"}).status_code == 400
    assert api.post(f"/identify/{CODE}/accept", json={"name": "X", "source": "Claude (photo)",
                                                      "image": "/images/" + "a" * 32}).status_code == 400


def test_hook_failure_and_daily_cap_answer_503(api, claude, fake_web, monkeypatch):
    handlers, _ = fake_web
    handlers[HOOK_HOST] = lambda r: httpx.Response(200, json={"ok": False, "error": "ssh error"})
    assert api.post(f"/identify/{CODE}/barcode").status_code == 503
    monkeypatch.setattr(settings, "claude_daily", 0)
    assert api.post("/identify/0123456789012/barcode").status_code == 503


def test_not_set_up_answers_503(api, fake_web):
    assert api.post(f"/identify/{CODE}/barcode").status_code == 503


def test_status_lists_claude(api, claude):
    names = [s["name"] for s in api.get("/status").json()["sources"]]
    assert "Claude" in names


def test_photo_with_no_barcode_names_a_loose_item(api, claude):
    sent, answers = claude
    answers["item"] = {"known": True, "name": "Bananas", "brand": "", "size": "", "category": "Produce",
                       "loose": True, "count": 6, "unit": "Each", "confidence": 0.93, "reason": "a bunch of bananas",
                       "source_url": "https://ignored.example/x"}
    body = api.post("/identify/item", files={"file": ("bananas.png", png_bytes(size=(1600, 1200)), "image/png")}).json()
    assert body["known"] is True and body["name"] == "Bananas" and body["source"] == "Claude (photo)"
    assert body["loose"] is True and body["count"] == 6 and body["unit"] == "each"
    assert body["found_at"] == "" and body["code"] == "" and body["mode"] == "item"
    assert body["image"].startswith("/images/") and api.get(body["image"]).status_code == 200
    assert sent[-1]["mode"] == "item" and sent[-1]["barcode"] == "" and len(sent[-1]["image_b64"]) <= identify.MAX_PHOTO_B64
    # Nothing is saved as a product and nothing is remembered: there's no barcode to keep it under.
    assert db.fetch_value("SELECT count(*) AS n FROM lookup_cache", default=0) == 0
    assert db.fetch_value("SELECT count(*) AS n FROM claude_tries", default=0) == 0


def test_photo_with_no_barcode_that_claude_cant_tell_shows_nothing(api, claude):
    _, answers = claude
    answers["item"] = {"known": True, "name": "Something green", "loose": True, "count": 3, "unit": "each", "confidence": 0.2}
    body = api.post("/identify/item", files={"file": ("blur.png", png_bytes(), "image/png")}).json()
    assert body["known"] is False and body["name"] == "" and body["loose"] is False and body["count"] == 0
    assert body["image"].startswith("/images/")


def test_photo_with_no_barcode_keeps_odd_counts_in_range(api, claude):
    _, answers = claude
    answers["item"] = {"known": True, "name": "Grapes", "loose": "yes", "count": "lots", "unit": "bunch!", "confidence": 0.8}
    body = api.post("/identify/item", files={"file": ("g.png", png_bytes(), "image/png")}).json()
    assert body["known"] is True and body["loose"] is False and body["count"] == 0 and body["unit"] == "bunch"
    answers["item"] = {"known": True, "name": "Peas", "count": 4000, "confidence": 0.8}
    assert api.post("/identify/item", files={"file": ("p.png", png_bytes(), "image/png")}).json()["count"] == 99


def test_photo_with_no_barcode_refuses_non_pictures_and_answers_503_when_off(api, claude, fake_web, monkeypatch):
    assert api.post("/identify/item", files={"file": ("x.txt", b"not a picture", "text/plain")}).status_code == 400
    monkeypatch.setattr(settings, "claude_hook_url", "")
    assert api.post("/identify/item", files={"file": ("a.png", png_bytes(), "image/png")}).status_code == 503
