import pytest

from pantry import sync


def op(n, kind, table="batches", id="b1", **extra):
    return {"op": str(n), "kind": kind, "table": table, "id": id, **extra}


def test_set_then_pull_returns_the_record(api):
    r = api.post("/sync/push", json={"device": "phone1", "ops": [op(1, "set", fields={"count": 3, "productId": "p1"})]})
    assert r.status_code == 200 and r.json()["applied"] == 1
    body = api.get("/sync/pull", params={"since": 0}).json()
    assert body["records"] == [
        {"table": "batches", "id": "b1", "fields": {"count": 3, "productId": "p1"}, "deleted": False, "seq": 1}
    ]
    assert body["next"] == 1 and body["more"] is False


def test_counts_from_two_phones_both_land():
    sync.push("phone1", [op(1, "set", fields={"count": 5})])
    sync.push("phone1", [op(2, "add", field="count", by=-1)])
    sync.push("phone2", [op(1, "add", field="count", by=-2)])  # same op number, other phone
    rec = sync.pull(0)["records"][0]
    assert rec["fields"]["count"] == 2


def test_resending_the_same_change_applies_it_once():
    first = sync.push("phone1", [op(1, "add", field="count", by=1)])
    again = sync.push("phone1", [op(1, "add", field="count", by=1)])
    assert first["applied"] == 1 and again["skipped"] == 1
    assert sync.pull(0)["records"][0]["fields"]["count"] == 1


def test_last_change_wins_per_field():
    sync.push("phone1", [op(1, "set", fields={"name": "Milk", "brand": "Hood"}, table="products", id="p1")])
    sync.push("phone2", [op(1, "set", fields={"name": "Whole milk"}, table="products", id="p1")])
    rec = sync.pull(0)["records"][0]
    assert rec["fields"] == {"name": "Whole milk", "brand": "Hood"}


def test_delete_wins_until_undone():
    sync.push("phone1", [op(1, "set", fields={"name": "Milk"}, table="list_items", id="l1")])
    sync.push("phone1", [op(2, "delete", table="list_items", id="l1")])
    sync.push("phone2", [op(1, "set", fields={"checked": True}, table="list_items", id="l1")])
    rec = sync.pull(0)["records"][0]
    assert rec["deleted"] is True and rec["fields"]["checked"] is True
    sync.push("phone1", [op(3, "undelete", table="list_items", id="l1")])
    assert sync.pull(0)["records"][0]["deleted"] is False


def test_pull_pages_in_order():
    sync.push("phone1", [op(i, "set", id=f"b{i}", fields={"count": i}) for i in range(1, 6)])
    page1 = sync.pull(0, limit=2)
    assert [r["id"] for r in page1["records"]] == ["b1", "b2"] and page1["more"]
    page2 = sync.pull(page1["next"], limit=10)
    assert [r["id"] for r in page2["records"]] == ["b3", "b4", "b5"] and not page2["more"]
    # A later change moves the record to the end.
    sync.push("phone1", [op(99, "set", id="b1", fields={"count": 0})])
    assert [r["id"] for r in sync.pull(page2["next"])["records"]] == ["b1"]


def test_counts_ignore_deleted(api):
    sync.push("p", [op(1, "set", table="products", id="a", fields={"name": "A"}),
                    op(2, "set", table="products", id="b", fields={"name": "B"}),
                    op(3, "delete", table="products", id="b")])
    assert api.get("/sync/counts").json()["products"] == 1


@pytest.mark.parametrize("bad", [
    {"op": "1", "kind": "set", "table": "events", "id": "x", "fields": {}},
    {"op": "1", "kind": "drop", "table": "batches", "id": "x"},
    {"op": "1", "kind": "set", "table": "batches", "id": "", "fields": {}},
    {"op": "1", "kind": "set", "table": "batches", "id": "x", "fields": {"bad name": 1}},
    {"op": "1", "kind": "set", "table": "batches", "id": "x", "fields": {"a": {"nested": 1}}},
    {"op": "1", "kind": "add", "table": "batches", "id": "x", "field": "count", "by": 1.5},
])
def test_bad_changes_are_refused_and_nothing_is_saved(api, bad):
    good = op(1, "set", fields={"count": 1})
    resp = api.post("/sync/push", json={"device": "phone1", "ops": [good, bad]})
    assert resp.status_code == 400
    assert api.get("/sync/pull").json()["records"] == []


def test_id_and_deleted_fields_are_ignored_in_set():
    sync.push("p", [op(1, "set", fields={"id": "other", "deleted": True, "count": 2})])
    rec = sync.pull(0)["records"][0]
    assert rec["id"] == "b1" and rec["deleted"] is False and rec["fields"] == {"count": 2}
