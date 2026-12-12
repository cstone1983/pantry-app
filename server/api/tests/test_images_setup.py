import os
import stat

from fastapi.testclient import TestClient

from conftest import png_bytes
from pantry import secrets, setup
from pantry.config import settings
from pantry.lookup import Kroger


def test_own_photo_upload_is_reencoded(api):
    resp = api.post("/images", files={"file": ("p.png", png_bytes((3000, 1500)), "image/png")})
    assert resp.status_code == 200
    got = api.get(resp.json()["url"])
    from io import BytesIO

    from PIL import Image

    with Image.open(BytesIO(got.content)) as img:
        assert img.format == "JPEG" and max(img.size) == 1024


def test_upload_that_isnt_a_picture(api):
    resp = api.post("/images", files={"file": ("p.txt", b"hello", "text/plain")})
    assert resp.status_code == 400


def test_image_ids_are_checked(api):
    assert api.get("/images/../../etc/passwd").status_code == 404
    assert api.get("/images/zzzz").status_code == 404


HOST = "10.0.0.5:8091"


def setup_client():
    return TestClient(setup.app, base_url=f"http://{HOST}")


def test_setup_page_only_answers_on_its_home_address():
    with TestClient(setup.app, base_url="https://pantry.stoneyshome.com") as c:
        assert c.get("/").status_code == 404
    with setup_client() as c:
        assert "Client secret" in c.get("/").text


def test_setup_refuses_posts_from_other_pages():
    with setup_client() as c:
        resp = c.post("/kroger", data={"client_id": "a", "client_secret": "b"}, headers={"Origin": "https://evil.example"})
        assert resp.status_code == 403
        resp = c.post("/kroger", data={"client_id": "a", "client_secret": "b"})
        assert resp.status_code == 403
        resp = c.post("/kroger", data={"client_id": "a", "client_secret": "b"}, headers={"Origin": "null"})
        assert resp.status_code == 403
        resp = c.post(
            "/kroger", data={"client_id": "a", "client_secret": "b"},
            headers={"Origin": "null", "Sec-Fetch-Site": "cross-site"},
        )
        assert resp.status_code == 403
    assert secrets.load_kroger() is None


def test_setup_accepts_its_own_form_when_the_browser_hides_the_origin(monkeypatch):
    monkeypatch.setattr(setup.Kroger, "fetch_token", staticmethod(lambda cid, sec, client: "token"))
    with setup_client() as c:
        page = c.get("/")
        assert page.headers["referrer-policy"] == "same-origin"
        resp = c.post(
            "/kroger", data={"client_id": "id", "client_secret": "secret"},
            headers={"Origin": "null", "Sec-Fetch-Site": "same-origin"},
        )
        assert resp.status_code == 200
        assert "Kroger keys are saved" in resp.text
    assert secrets.load_kroger() is not None


def test_setup_saves_checked_keys_then_closes(monkeypatch):
    seen = {}

    def fake_token(cid, sec, client):
        seen["pair"] = (cid, sec)
        return "tok", 1800

    monkeypatch.setattr(Kroger, "fetch_token", staticmethod(fake_token))
    with setup_client() as c:
        resp = c.post("/kroger", data={"client_id": " my-id ", "client_secret": "my-secret"}, headers={"Origin": f"http://{HOST}"})
        assert resp.status_code == 200 and "saved" in resp.text
        assert "my-secret" not in resp.text and "my-id" not in resp.text
        keys = secrets.load_kroger()
        assert keys.client_id == "my-id" and keys.client_secret == "my-secret"
        assert "my-secret" not in repr(keys)
        path = settings.secrets_dir / "kroger.json"
        assert stat.S_IMODE(os.stat(path).st_mode) == 0o600
        # Closed now: the form is gone and a second post changes nothing.
        assert "Client secret" not in c.get("/").text
        again = c.post("/kroger", data={"client_id": "x", "client_secret": "y"}, headers={"Origin": f"http://{HOST}"})
        assert again.status_code == 409 and secrets.load_kroger().client_id == "my-id"


def test_setup_keeps_nothing_when_kroger_says_no(monkeypatch):
    def refuse(cid, sec, client):
        raise PermissionError("no")

    monkeypatch.setattr(Kroger, "fetch_token", staticmethod(refuse))
    with setup_client() as c:
        resp = c.post("/kroger", data={"client_id": "a", "client_secret": "wrong"}, headers={"Origin": f"http://{HOST}"})
        assert resp.status_code == 400 and "didn't accept" in resp.text and "wrong" not in resp.text
    assert secrets.load_kroger() is None
