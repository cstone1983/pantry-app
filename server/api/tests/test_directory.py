import httpx
from fastapi.testclient import TestClient

from conftest import make_token
from pantry import directory, main, secrets, setup

HOST = "10.0.0.5:8091"


def as_user(name):
    return {"Authorization": f"Bearer {make_token(username=name)}"}


def authentik(pages, seen=None, status=200):
    """A fake Authentik user list, one dict of results per page."""

    def handler(request: httpx.Request) -> httpx.Response:
        if seen is not None:
            seen.append(request)
        if status != 200:
            return httpx.Response(status, json={"detail": "no"})
        page = int(request.url.params.get("page", "1"))
        results = pages[page - 1]
        nxt = page + 1 if page < len(pages) else 0
        return httpx.Response(200, json={"pagination": {"next": nxt, "current": page}, "results": results})

    return httpx.Client(transport=httpx.MockTransport(handler))


def user(username, name="", type_="internal", active=True):
    return {"username": username, "name": name, "type": type_, "is_active": active, "email": f"{username}@x.test"}


def test_people_list_needs_the_key_first(api):
    resp = api.get("/household/people")
    assert resp.status_code == 503 and "isn't set up" in resp.json()["detail"]


def test_only_the_owner_sees_the_people_list(api):
    api.post("/household/members", json={"username": "kid1"})
    assert api.get("/household/people", headers=as_user("kid1")).status_code == 403


def test_people_list_has_names_only_and_skips_service_accounts(api, monkeypatch):
    secrets.save_directory_token("tok-123")
    seen = []
    fake = authentik(
        [
            [user("owner", "Chris"), user("kid1", "Anna"), user("pantry-directory", "Pantry", "service_account")],
            [
                user("old", "Gone", active=False),
                user("zed", ""),
                user("ak-outpost", "", "internal_service_account"),
                user("akadmin", "authentik Default Admin"),
            ],
        ],
        seen,
    )
    monkeypatch.setattr(main, "client", lambda: fake)
    api.post("/household/members", json={"username": "kid1"})
    body = api.get("/household/people").json()
    assert body["people"] == [
        {"username": "kid1", "name": "Anna", "owner": False, "member": True, "you": False, "elsewhere": False},
        {"username": "owner", "name": "Chris", "owner": True, "member": False, "you": True, "elsewhere": False},
        {"username": "zed", "name": "", "owner": False, "member": False, "you": False, "elsewhere": False},
    ]
    assert "email" not in str(body)
    # Both pages read, with the saved key, on the issuer's host only.
    assert [r.url.params.get("page") for r in seen] == [None, "2"]
    assert all(r.url.host == "auth.example.test" and r.url.path == "/api/v3/core/users/" for r in seen)
    assert all(r.headers["authorization"] == "Bearer tok-123" for r in seen)


def test_refused_key_is_reported_plainly(api, monkeypatch):
    secrets.save_directory_token("tok-123")
    fake = authentik([], status=403)
    monkeypatch.setattr(main, "client", lambda: fake)
    resp = api.get("/household/people")
    assert resp.status_code == 502 and "didn't accept" in resp.json()["detail"]
    assert "tok-123" not in resp.text


def test_authentik_address_comes_from_the_issuer():
    assert directory.authentik_url() == "https://auth.example.test"


def setup_client():
    return TestClient(setup.app, base_url=f"http://{HOST}")


def test_setup_page_saves_a_checked_authentik_token(monkeypatch):
    checked = []
    monkeypatch.setattr(directory, "check_token", lambda token, http: checked.append(token))
    with setup_client() as c:
        assert "pantry-directory-api" in c.get("/").text
        resp = c.post("/directory", data={"token": " good-token "}, headers={"Origin": f"http://{HOST}"})
        assert resp.status_code == 200 and "user list key is saved" in resp.text
        assert "good-token" not in resp.text
        assert checked == ["good-token"] and secrets.load_directory_token() == "good-token"
        again = c.post("/directory", data={"token": "other"}, headers={"Origin": f"http://{HOST}"})
        assert again.status_code == 409 and secrets.load_directory_token() == "good-token"


def test_setup_page_keeps_nothing_when_authentik_says_no(monkeypatch):
    def refuse(token, http):
        raise PermissionError("no")

    monkeypatch.setattr(directory, "check_token", refuse)
    with setup_client() as c:
        resp = c.post("/directory", data={"token": "wrong"}, headers={"Origin": f"http://{HOST}"})
        assert resp.status_code == 400 and "didn't accept" in resp.text
        assert c.post("/directory", data={"token": "a"}, headers={"Origin": "https://evil.example"}).status_code == 403
    assert secrets.load_directory_token() is None


def test_page_closes_once_both_keys_are_saved():
    secrets.save_kroger("id", "secret")
    secrets.save_directory_token("tok")
    with setup_client() as c:
        text = c.get("/").text
    assert "Client secret" not in text and "name=token" not in text and "page is now closed" in text


def test_authentik_address_can_be_set_apart_from_the_issuer(monkeypatch):
    from pantry.config import settings

    monkeypatch.setattr(settings, "authentik_url", "https://auth.lan.example.test/")
    assert directory.authentik_url() == "https://auth.lan.example.test"


def test_setup_page_says_what_authentik_answered(monkeypatch):
    def not_found(token, http):
        req = httpx.Request("GET", "https://auth.example.test/api/v3/core/users/")
        raise httpx.HTTPStatusError("404", request=req, response=httpx.Response(404, request=req))

    monkeypatch.setattr(directory, "check_token", not_found)
    with setup_client() as c:
        resp = c.post("/directory", data={"token": "tok"}, headers={"Origin": f"http://{HOST}"})
    assert resp.status_code == 502 and "answered 404" in resp.text
    assert secrets.load_directory_token() is None
