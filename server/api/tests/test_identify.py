import json

import httpx
import pytest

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
                          "category": "Canned soup", "confidence": 0.95, "reason": "known code"}
    body = api.post(f"/identify/{CODE}/barcode").json()
    assert body["known"] is True and body["name"] == "Tomato Soup" and body["source"] == "Claude (barcode)"
    assert db.fetch_value("SELECT count(*) AS n FROM lookup_cache WHERE found", default=0) == 0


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
    looked = api.get(f"/lookup/{CODE}").json()
    assert looked["name"] == "Black Beans" and looked["can_identify"] is False
    refreshed = api.get(f"/lookup/{CODE}?refresh=true").json()
    assert refreshed["found"] and refreshed["name"] == "Black Beans"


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
