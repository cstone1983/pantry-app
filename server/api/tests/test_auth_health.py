from fastapi.testclient import TestClient

from conftest import make_token
from pantry import main


def test_health_is_open_and_reports_ok():
    with TestClient(main.app) as c:
        body = c.get("/health").json()
    assert body["db"] == "ok"
    assert body["ok"] is True
    assert body["problems"] == []


def test_signed_in_owner_gets_through(api):
    assert api.get("/me").json() == {"username": "owner", "pantry": "house", "owner": True}


def test_no_token_is_refused():
    with TestClient(main.app) as c:
        resp = c.get("/me")
    assert resp.status_code == 401


def test_bad_tokens_are_refused():
    cases = {
        "expired": (make_token(expires_in=-3600), 401),
        "other app": (make_token(audience="homebrain-app"), 401),
        "other issuer": (make_token(issuer="https://evil.example.test/"), 401),
        "no sign-in name": (make_token(username=""), 403),
        "garbage": ("not-a-token", 401),
    }
    with TestClient(main.app) as c:
        for name, (tok, code) in cases.items():
            resp = c.get("/me", headers={"Authorization": f"Bearer {tok}"})
            assert resp.status_code == code, name


def test_server_error_shows_traceback_only_to_owner(api, monkeypatch):
    def boom(*a, **k):
        raise RuntimeError("kaboom")

    monkeypatch.setattr(main.sync, "counts", boom)
    with TestClient(main.app, raise_server_exceptions=False) as c:
        owner = c.get("/sync/counts", headers={"Authorization": api.headers["Authorization"]})
        assert owner.status_code == 500 and "kaboom" in owner.text and "Traceback" in owner.text
