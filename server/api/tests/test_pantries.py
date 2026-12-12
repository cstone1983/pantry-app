"""More than one pantry: the house pantry, pantries of their own, and family groups."""

import psycopg
import pytest
from psycopg.rows import dict_row

from conftest import DB_URL, make_token
from pantry import db


def as_user(name):
    return {"Authorization": f"Bearer {make_token(username=name)}"}


def put(n, table, id, **fields):
    return {"op": str(n), "kind": "set", "table": table, "id": id, "fields": fields}


def push(api, who, *ops, device=None, **extra):
    headers = as_user(who) if who else {}
    return api.post("/sync/push", json={"device": device or f"phone-{who}", "ops": list(ops), **extra}, headers=headers)


def rows(api, who=None):
    headers = as_user(who) if who else {}
    return {(r["table"], r["id"]): r for r in api.get("/sync/pull", headers=headers).json()["records"]}


def test_someone_new_gets_an_empty_pantry_of_their_own(api):
    push(api, None, put(1, "products", "house-rice", name="Rice"))
    me = api.get("/me", headers=as_user("jessy")).json()
    assert me == {"username": "jessy", "pantry": "u:jessy", "owner": True}
    assert rows(api, "jessy") == {}
    assert push(api, "jessy", put(1, "products", "j-milk", name="Milk")).json()["pantry"] == "u:jessy"
    assert set(rows(api, "jessy")) == {("products", "j-milk")}
    assert set(rows(api)) == {("products", "house-rice")}
    assert api.get("/sync/counts", headers=as_user("jessy")).json()["products"] == 1
    assert api.get("/sync/counts").json()["products"] == 1
    # Their own group starts empty, with them as its owner.
    assert api.get("/household", headers=as_user("jessy")).json() == {
        "you": "jessy", "owner": True, "owners": ["jessy"], "members": []
    }


def test_the_same_ids_in_two_pantries_stay_apart(api):
    push(api, None, put(1, "products", "p1", name="House rice"))
    push(api, "jessy", put(1, "products", "p1", name="Jessy rice"))
    assert rows(api)[("products", "p1")]["fields"]["name"] == "House rice"
    assert rows(api, "jessy")[("products", "p1")]["fields"]["name"] == "Jessy rice"


def test_anyone_can_start_a_family_group_of_their_own(api):
    body = api.post("/household/members", json={"username": "kid2", "name": "Sam"}, headers=as_user("jessy")).json()
    assert [m["username"] for m in body["members"]] == ["kid2"]
    push(api, "jessy", put(1, "products", "j1", name="Milk"))
    assert set(rows(api, "kid2")) == {("products", "j1")}
    assert api.get("/me", headers=as_user("kid2")).json()["pantry"] == "u:jessy"
    # Only Jessy changes her group, and the house group doesn't see it.
    assert api.post("/household/members", json={"username": "x"}, headers=as_user("kid2")).status_code == 403
    assert api.get("/household").json()["members"] == []
    assert rows(api) == {}


def test_joining_a_group_moves_their_own_stock_in_and_leaves_the_house_rows_alone(api):
    push(
        api,
        None,
        put(1, "locations", "h-pantry", name="Pantry"),
        put(2, "products", "h-rice", name="Rice", defaultLocationId="h-pantry"),
        put(3, "batches", "h-b1", productId="h-rice", locationId="h-pantry", count=2),
    )
    before = rows(api)
    push(
        api,
        "kid1",
        put(1, "locations", "k-pantry", name=" pantry "),
        put(2, "locations", "k-shelf", name="Dorm shelf"),
        put(3, "products", "k-ramen", name="Ramen", defaultLocationId="k-pantry"),
        put(4, "batches", "k-b1", productId="k-ramen", locationId="k-pantry", count=6),
        put(5, "batches", "k-b2", productId="k-ramen", locationId="k-shelf", count=1),
        put(6, "list_items", "k-l1", name="Eggs"),
        put(7, "products", "h-rice", name="Their rice"),  # same id as a house row: stays behind
    )
    body = api.post("/household/members", json={"username": "kid1"}).json()
    assert body["moved"] == 5
    after = rows(api)
    # The house rows are exactly as they were.
    for key, row in before.items():
        assert after[key]["fields"] == row["fields"] and after[key]["deleted"] == row["deleted"]
    # Their Pantry folded into the house Pantry; their own shelf came along as a new place.
    assert ("locations", "k-pantry") not in after
    assert after[("locations", "k-shelf")]["fields"]["name"] == "Dorm shelf"
    assert after[("batches", "k-b1")]["fields"]["locationId"] == "h-pantry"
    assert after[("batches", "k-b2")]["fields"]["locationId"] == "k-shelf"
    assert after[("products", "k-ramen")]["fields"]["defaultLocationId"] == "h-pantry"
    assert ("list_items", "k-l1") in after
    # Moved rows come after anything a phone already has, so a normal sync picks them up.
    house_latest = max(r["seq"] for r in before.values())
    assert all(after[k]["seq"] > house_latest for k in after if k[1].startswith("k-"))
    # Now they share the house pantry.
    assert rows(api, "kid1").keys() == after.keys()


def test_a_phone_holding_the_old_pantry_is_told_to_start_over(api):
    push(api, "kid1", put(1, "products", "k1", name="Ramen"), pantry="u:kid1")
    api.post("/household/members", json={"username": "kid1"})
    resp = push(api, "kid1", put(2, "products", "k1", name="Ramen 2"), pantry="u:kid1")
    assert resp.status_code == 409
    assert api.get("/sync/pull", headers=as_user("kid1")).json()["pantry"] == "house"
    # Phones that don't say which pantry they hold still sync as before.
    assert push(api, "kid1", put(3, "products", "k1", name="Ramen 3")).status_code == 200
    assert push(api, None, put(1, "products", "x", name="X"), pantry="house").status_code == 200


def test_who_cant_be_added(api):
    jessy = as_user("jessy")
    api.post("/household/members", json={"username": "kid2"}, headers=jessy)
    refused = {
        "in another group": api.post("/household/members", json={"username": "kid2"}),
        "owns a group": api.post("/household/members", json={"username": "jessy"}),
        "house owner": api.post("/household/members", json={"username": "owner"}, headers=jessy),
        "yourself": api.post("/household/members", json={"username": "Jessy"}, headers=jessy),
    }
    for why, resp in refused.items():
        assert resp.status_code == 400, why
    assert "someone else's" in refused["in another group"].json()["detail"]
    assert "of their own" in refused["owns a group"].json()["detail"]
    # Nothing moved or changed.
    assert api.get("/household").json()["members"] == []


def test_the_picker_marks_people_who_cant_join(api, monkeypatch):
    from pantry import household

    api.post("/household/members", json={"username": "kid2"}, headers=as_user("jessy"))
    found = [{"username": u, "name": ""} for u in ("owner", "jessy", "kid2", "zed")]
    seen = {p["username"]: p for p in household.people(found, "owner")}
    assert seen["owner"]["you"] and seen["owner"]["owner"]
    assert seen["jessy"]["elsewhere"] and seen["kid2"]["elsewhere"]
    assert not seen["zed"]["elsewhere"]
    as_jessy = {p["username"]: p for p in household.people(found, "jessy")}
    assert as_jessy["owner"]["elsewhere"] and as_jessy["kid2"]["member"] and as_jessy["jessy"]["owner"]


def test_removing_from_their_own_group_is_scoped_to_it(api):
    api.post("/household/members", json={"username": "kid1"})
    # Jessy can't remove someone from the house group.
    assert api.delete("/household/members/kid1", headers=as_user("jessy")).status_code == 404
    assert [m["username"] for m in api.get("/household").json()["members"]] == ["kid1"]


def test_the_upgrade_keeps_existing_stock_in_the_house_pantry():
    """Runs the migrations on a fresh database: rows from before belong to the house pantry."""
    scratch = "pantry_migration_test"
    admin = DB_URL.rsplit("/", 1)[0] + "/postgres"
    with psycopg.connect(admin, autocommit=True) as conn:
        conn.execute(f"DROP DATABASE IF EXISTS {scratch}")
        conn.execute(f"CREATE DATABASE {scratch}")
    url = DB_URL.rsplit("/", 1)[0] + "/" + scratch
    try:
        with psycopg.connect(url, row_factory=dict_row) as conn:
            for sql in db.MIGRATIONS[:3]:
                conn.execute(sql)
            conn.execute(
                "INSERT INTO records (tbl, id, fields, seq) VALUES ('products', 'p1', '{\"name\": \"Rice\"}', nextval('change_seq'))"
            )
            conn.execute("INSERT INTO household_members (username) VALUES ('kid1')")
            for sql in db.MIGRATIONS[3:]:
                conn.execute(sql)
            row = conn.execute("SELECT pantry, tbl, id, fields, seq FROM records").fetchone()
            assert row == {"pantry": "house", "tbl": "products", "id": "p1", "fields": {"name": "Rice"}, "seq": 1}
            assert conn.execute("SELECT pantry FROM household_members").fetchone()["pantry"] == "house"
            # The same id may now live in another pantry, but not twice in one.
            conn.execute("INSERT INTO records (pantry, tbl, id, seq) VALUES ('u:x', 'products', 'p1', 2)")
            with pytest.raises(psycopg.errors.UniqueViolation):
                conn.execute("INSERT INTO records (pantry, tbl, id, seq) VALUES ('house', 'products', 'p1', 3)")
    finally:
        with psycopg.connect(admin, autocommit=True) as conn:
            conn.execute(f"DROP DATABASE IF EXISTS {scratch}")
