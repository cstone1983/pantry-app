from fastapi.testclient import TestClient

from conftest import make_token
from pantry import main


def as_user(name):
    return {"Authorization": f"Bearer {make_token(username=name)}"}


def test_owner_sees_an_empty_family_group(api):
    body = api.get("/household").json()
    assert body == {"you": "owner", "owner": True, "owners": ["owner"], "members": []}


def test_added_member_can_sign_in_and_share_the_pantry(api):
    assert api.get("/me", headers=as_user("kid1")).status_code == 403
    body = api.post("/household/members", json={"username": "kid1", "name": "Anna"}).json()
    assert [(m["username"], m["name"], m["added_by"]) for m in body["members"]] == [("kid1", "Anna", "owner")]
    assert api.get("/me", headers=as_user("kid1")).json() == {"username": "kid1"}
    # Sign-in names match whatever the case.
    assert api.get("/me", headers=as_user("Kid1")).status_code == 200
    assert api.get("/sync/counts", headers=as_user("kid1")).status_code == 200
    seen = api.get("/household", headers=as_user("kid1")).json()
    assert seen["owner"] is False and seen["members"][0]["username"] == "kid1"


def test_only_the_owner_changes_the_group(api):
    api.post("/household/members", json={"username": "kid1"})
    h = as_user("kid1")
    assert api.post("/household/members", json={"username": "friend"}, headers=h).status_code == 403
    assert api.delete("/household/members/kid1", headers=h).status_code == 403


def test_removed_member_is_turned_away(api):
    api.post("/household/members", json={"username": "kid1"})
    body = api.delete("/household/members/KID1").json()
    assert body["members"] == []
    assert api.get("/me", headers=as_user("kid1")).status_code == 403
    assert api.delete("/household/members/kid1").status_code == 404


def test_bad_names_and_owners_are_refused(api):
    assert api.post("/household/members", json={"username": "two words"}).status_code == 400
    assert api.post("/household/members", json={"username": ""}).status_code == 400
    assert api.post("/household/members", json={"username": "Owner"}).status_code == 400
    assert api.delete("/household/members/owner").status_code == 400


def test_adding_again_updates_the_name_without_a_copy(api):
    api.post("/household/members", json={"username": "kid1", "name": "Anna"})
    body = api.post("/household/members", json={"username": "KID1", "name": "Annie"}).json()
    assert [(m["username"], m["name"]) for m in body["members"]] == [("kid1", "Annie")]


def test_members_dont_see_server_tracebacks(api, monkeypatch):
    api.post("/household/members", json={"username": "kid1"})

    def boom(*a, **k):
        raise RuntimeError("kaboom")

    monkeypatch.setattr(main.sync, "counts", boom)
    with TestClient(main.app, raise_server_exceptions=False) as c:
        resp = c.get("/sync/counts", headers=as_user("kid1"))
    assert resp.status_code == 500 and "kaboom" not in resp.text
