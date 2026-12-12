import datetime as dt

import httpx

from conftest import png_bytes
from pantry import db, lookup, secrets

CODE = "012345678905"


def off_found(request):
    assert "owner@example.test" in request.headers["user-agent"]
    assert request.url.params.get("product_type") == "all"
    return httpx.Response(200, json={
        "status": "success",
        "product": {
            "product_name": "Rotini", "brands": "Barilla, Other", "quantity": "16 oz",
            "categories_tags": ["en:plant-based-foods-and-beverages", "en:pastas"],
            "image_front_url": "https://images.openfoodfacts.org/images/products/rotini.jpg",
        },
    })


def picture(request):
    return httpx.Response(200, content=png_bytes(), headers={"content-type": "image/png"})


def test_open_food_facts_hit_with_photo_is_cached(api, fake_web):
    handlers, calls = fake_web
    handlers["world.openfoodfacts.org"] = off_found
    handlers["images.openfoodfacts.org"] = picture
    body = api.get(f"/lookup/{CODE}").json()
    assert body["found"] and body["name"] == "Rotini" and body["brand"] == "Barilla"
    assert body["size"] == "16 oz" and body["source"] == "Open Food Facts"
    assert body["categories"][-1] == "en:pastas"
    assert body["image"].startswith("/images/") and "ODbL" in body["credit"]
    img = api.get(body["image"])
    assert img.status_code == 200 and img.headers["content-type"] == "image/jpeg"
    before = len(calls)
    again = api.get(f"/lookup/{CODE}").json()
    assert again["cached"] is True and again["name"] == "Rotini" and len(calls) == before


def test_falls_through_to_upcitemdb_when_others_miss(api, fake_web):
    handlers, _ = fake_web
    handlers["world.openfoodfacts.org"] = lambda r: httpx.Response(404, json={"status": "failure"})
    handlers["api.upcitemdb.com"] = lambda r: httpx.Response(200, json={
        "code": "OK", "items": [{"title": "Paper Towels", "brand": "Bounty", "category": "Home > Paper Towels",
                                  "images": ["http://insecure.example.test/a.jpg", "https://shop.example.test/a.jpg"]}]})
    handlers["shop.example.test"] = picture
    body = api.get(f"/lookup/{CODE}").json()
    assert body["found"] and body["source"] == "UPCitemdb" and body["name"] == "Paper Towels"
    assert body["categories"] == ["Home", "Paper Towels"] and body["image"]


def test_kroger_is_used_when_keys_are_saved(api, fake_web):
    handlers, calls = fake_web
    secrets.save_kroger("id-123", "secret-456")
    handlers["world.openfoodfacts.org"] = lambda r: httpx.Response(404)

    def kroger(request):
        if request.url.path.endswith("/token"):
            assert request.headers["authorization"].startswith("Basic ")
            return httpx.Response(200, json={"access_token": "tok", "expires_in": 1800})
        assert request.headers["authorization"] == "Bearer tok"
        assert request.url.path == "/v1/products/0001234567890"
        return httpx.Response(200, json={"data": {
            "description": "Kroger Rotini", "brand": "Kroger", "items": [{"size": "1 lb"}],
            "categories": ["Pasta, Sauces, Grain"],
            "images": [{"perspective": "back", "sizes": [{"size": "large", "url": "https://www.kroger.com/back.jpg"}]},
                       {"perspective": "front", "sizes": [{"size": "large", "url": "https://www.kroger.com/front.jpg"}]}]}})

    handlers["api.kroger.com"] = kroger
    handlers["www.kroger.com"] = picture
    body = api.get(f"/lookup/{CODE}").json()
    assert body["source"] == "Kroger" and body["size"] == "1 lb" and body["image"]
    assert any(c.url.path == "/front.jpg" for c in calls)
    assert not any(c.url.host == "api.upcitemdb.com" for c in calls)


def test_photo_from_a_later_source_when_the_first_has_none(api, fake_web):
    handlers, _ = fake_web
    handlers["world.openfoodfacts.org"] = lambda r: httpx.Response(200, json={"product": {"product_name": "Tea"}})
    handlers["api.upcitemdb.com"] = lambda r: httpx.Response(200, json={
        "code": "OK", "items": [{"title": "Tea bags", "images": ["https://shop.example.test/t.jpg"]}]})
    handlers["shop.example.test"] = picture
    body = api.get(f"/lookup/{CODE}").json()
    assert body["name"] == "Tea" and body["source"] == "Open Food Facts" and body["image"]
    assert "photo UPCitemdb" in body["credit"]


def test_miss_is_remembered_for_a_week_but_partial_miss_retries_soon(api, fake_web):
    handlers, calls = fake_web
    handlers["world.openfoodfacts.org"] = lambda r: httpx.Response(404)
    handlers["api.upcitemdb.com"] = lambda r: httpx.Response(200, json={"code": "OK", "items": []})
    first = api.get(f"/lookup/{CODE}").json()
    assert first["found"] is False
    # Kroger had no keys, so the miss isn't final: an hour later it asks again.
    with db.connect() as conn:
        conn.execute("UPDATE lookup_cache SET fetched_at = now() - interval '2 hours'")
    n = len(calls)
    api.get(f"/lookup/{CODE}")
    assert len(calls) > n
    # A complete miss waits a week.
    with db.connect() as conn:
        conn.execute("UPDATE lookup_cache SET complete = true, fetched_at = now() - interval '2 days'")
    n = len(calls)
    assert api.get(f"/lookup/{CODE}").json()["cached"] is True and len(calls) == n


def test_daily_limit_skips_upcitemdb(api, fake_web):
    handlers, calls = fake_web
    handlers["world.openfoodfacts.org"] = lambda r: httpx.Response(404)
    with db.connect() as conn:
        conn.execute("INSERT INTO source_usage (source, day, calls) VALUES ('upcitemdb', current_date, 90)")
    body = api.get(f"/lookup/{CODE}").json()
    assert body["found"] is False
    assert not any(c.url.host == "api.upcitemdb.com" for c in calls)
    status = api.get("/status").json()
    upc = next(s for s in status["sources"] if s["name"] == "UPCitemdb")
    assert upc["used_today"] == 90 and upc["last_ok"] is False


def test_pictures_from_the_home_network_are_refused(api, fake_web):
    handlers, calls = fake_web
    handlers["world.openfoodfacts.org"] = lambda r: httpx.Response(404)
    handlers["api.upcitemdb.com"] = lambda r: httpx.Response(200, json={
        "code": "OK", "items": [{"title": "Thing", "images": ["https://internal.example.test/x.jpg"]}]})
    body = api.get(f"/lookup/{CODE}").json()
    assert body["found"] and body["image"] is None
    assert not any(c.url.host == "internal.example.test" for c in calls)


def test_bad_barcode(api):
    assert api.get("/lookup/12ab").status_code == 400


def test_status_never_shows_keys(api, fake_web):
    secrets.save_kroger("id-123", "secret-456")
    text = api.get("/status").text
    assert "secret-456" not in text and "id-123" not in text and '"keys":"saved"' in text


def test_kroger_candidates():
    assert lookup.Kroger.candidates("012345678905") == ["0001234567890", "0012345678905"]
    assert lookup.Kroger.candidates("4006381333931") == ["0400638133393", "4006381333931"]
