"""Shared stock between phones.

Phones send numbered changes ("ops"); the server applies each one once, in the order it
arrives, and gives every changed record the next number from one sequence. Phones then ask
for "everything after number N".

Rules:
- set: the listed fields take the new values (the last change to reach the server wins, per field)
- add: a number field goes up or down by an amount, so two phones counting at once both count
- delete: the record is marked deleted, and a later set doesn't bring it back
- undelete: brings a deleted record back (undo)
"""

from __future__ import annotations

import re
from typing import Any

from psycopg.types.json import Jsonb

from . import db

TABLES = {"locations", "products", "barcodes", "batches", "list_items"}
HOUSE = "house"
KINDS = {"set", "add", "delete", "undelete"}
FIELD_NAME = re.compile(r"^[A-Za-z][A-Za-z0-9_]{0,40}$")
RESERVED = {"id", "deleted"}
MAX_OPS = 2000
MAX_TEXT = 4000
PUSH_LOCK = 784513


class BadOp(ValueError):
    pass


def _check_value(value: Any) -> Any:
    if value is None or isinstance(value, bool):
        return value
    if isinstance(value, int):
        if abs(value) > 2**53:
            raise BadOp("number too large")
        return value
    if isinstance(value, float):
        if value != value or value in (float("inf"), float("-inf")):
            raise BadOp("not a number")
        return value
    if isinstance(value, str):
        if len(value) > MAX_TEXT:
            raise BadOp("text too long")
        return value
    raise BadOp("field values must be text, numbers, true/false or null")


def validate(op: Any) -> dict:
    if not isinstance(op, dict):
        raise BadOp("each change must be an object")
    op_id = op.get("op")
    table = op.get("table")
    record_id = op.get("id")
    kind = op.get("kind")
    if not isinstance(op_id, str) or not 1 <= len(op_id) <= 100:
        raise BadOp("op must be text of 1 to 100 characters")
    if table not in TABLES:
        raise BadOp(f"unknown table: {str(table)[:40]}")
    if not isinstance(record_id, str) or not 1 <= len(record_id) <= 200:
        raise BadOp("id must be text of 1 to 200 characters")
    if kind not in KINDS:
        raise BadOp(f"unknown kind: {str(kind)[:20]}")
    clean: dict[str, Any] = {"op": op_id, "table": table, "id": record_id, "kind": kind}
    if kind == "set":
        fields = op.get("fields")
        if not isinstance(fields, dict) or len(fields) > 60:
            raise BadOp("set needs fields (at most 60)")
        out = {}
        for name, value in fields.items():
            if not isinstance(name, str) or not FIELD_NAME.match(name):
                raise BadOp("bad field name")
            if name in RESERVED:
                continue
            out[name] = _check_value(value)
        clean["fields"] = out
    elif kind == "add":
        name = op.get("field")
        by = op.get("by")
        if not isinstance(name, str) or not FIELD_NAME.match(name) or name in RESERVED:
            raise BadOp("add needs a field")
        if isinstance(by, bool) or not isinstance(by, int) or abs(by) > 1_000_000:
            raise BadOp("add needs a whole number in by")
        clean["field"] = name
        clean["by"] = by
    return clean


def push(device: str, ops: list[Any], pantry: str = HOUSE) -> dict:
    """Apply the ops to this pantry in order, each at most once. All or nothing."""
    if not isinstance(ops, list):
        raise BadOp("ops must be a list")
    if len(ops) > MAX_OPS:
        raise BadOp(f"send at most {MAX_OPS} changes at a time")
    clean = [validate(op) for op in ops]
    applied = skipped = 0
    with db.connect() as conn:
        # One push at a time, so sequence numbers become visible in order and a phone
        # reading "after N" never skips a change that commits late.
        conn.execute("SELECT pg_advisory_xact_lock(%s)", (PUSH_LOCK,))
        for op in clean:
            key = f"{device}:{op['op']}"
            fresh = conn.execute(
                "INSERT INTO applied_ops (op_id) VALUES (%s) ON CONFLICT DO NOTHING RETURNING op_id",
                (key,),
            ).fetchone()
            if fresh is None:
                skipped += 1
                continue
            _apply(conn, op, pantry)
            applied += 1
        seq = conn.execute(
            "SELECT coalesce(max(seq), 0) AS s FROM records WHERE pantry = %s", (pantry,)
        ).fetchone()["s"]
    return {"applied": applied, "skipped": skipped, "seq": int(seq), "pantry": pantry}


def _apply(conn, op: dict, pantry: str) -> None:
    table, record_id, kind = op["table"], op["id"], op["kind"]
    if kind == "set":
        conn.execute(
            "INSERT INTO records (pantry, tbl, id, fields, seq) VALUES (%s, %s, %s, %s, nextval('change_seq'))"
            " ON CONFLICT (pantry, tbl, id) DO UPDATE SET fields = records.fields || excluded.fields,"
            " seq = excluded.seq, updated_at = now()",
            (pantry, table, record_id, Jsonb(op["fields"])),
        )
    elif kind == "add":
        # A field that isn't a number yet counts as 0.
        conn.execute(
            "INSERT INTO records (pantry, tbl, id, fields, seq)"
            " VALUES (%(p)s, %(t)s, %(i)s, jsonb_build_object(%(f)s::text, %(by)s::bigint), nextval('change_seq'))"
            " ON CONFLICT (pantry, tbl, id) DO UPDATE SET fields = records.fields || jsonb_build_object(%(f)s::text,"
            "  (CASE WHEN jsonb_typeof(records.fields -> %(f)s::text) = 'number'"
            "   THEN (records.fields ->> %(f)s::text)::numeric ELSE 0 END) + %(by)s::bigint),"
            " seq = excluded.seq, updated_at = now()",
            {"p": pantry, "t": table, "i": record_id, "f": op["field"], "by": op["by"]},
        )
    elif kind in ("delete", "undelete"):
        conn.execute(
            "INSERT INTO records (pantry, tbl, id, deleted, seq) VALUES (%s, %s, %s, %s, nextval('change_seq'))"
            " ON CONFLICT (pantry, tbl, id) DO UPDATE SET deleted = excluded.deleted,"
            " seq = excluded.seq, updated_at = now()",
            (pantry, table, record_id, kind == "delete"),
        )


def pull(since: int, limit: int = 1000, pantry: str = HOUSE) -> dict:
    limit = max(1, min(limit, 5000))
    with db.connect() as conn:
        rows = conn.execute(
            "SELECT tbl, id, fields, deleted, seq FROM records WHERE pantry = %s AND seq > %s"
            " ORDER BY seq LIMIT %s",
            (pantry, since, limit + 1),
        ).fetchall()
        latest = conn.execute(
            "SELECT coalesce(max(seq), 0) AS s FROM records WHERE pantry = %s", (pantry,)
        ).fetchone()["s"]
    more = len(rows) > limit
    rows = rows[:limit]
    records = [
        {"table": r["tbl"], "id": r["id"], "fields": r["fields"] or {}, "deleted": r["deleted"], "seq": r["seq"]}
        for r in rows
    ]
    next_seq = records[-1]["seq"] if records else max(since, 0)
    # Which pantry this is: a phone that held another one starts over with this one.
    return {
        "records": records,
        "next": int(next_seq),
        "more": more,
        "latest": int(latest),
        "pantry": pantry,
    }


def counts(pantry: str = HOUSE) -> dict:
    result = {table: 0 for table in sorted(TABLES)}
    for row in db.fetch_all(
        "SELECT tbl, count(*) AS n FROM records WHERE pantry = %s AND NOT deleted GROUP BY tbl", (pantry,)
    ):
        if row.get("tbl") in result:
            result[row["tbl"]] = int(row.get("n") or 0)
    return result


def move(conn, source: str, target: str) -> int:
    """Moves one pantry's live rows into another, in a push-locked transaction, so nothing is lost
    when someone with a pantry of their own joins a family group. A place whose name the target
    already has is folded into that place (its stock and items point there); the rest move as they
    are. A row whose id the target already has stays behind. Returns how many rows moved."""
    conn.execute("SELECT pg_advisory_xact_lock(%s)", (PUSH_LOCK,))
    theirs = conn.execute(
        "SELECT id, lower(trim(fields ->> 'name')) AS name FROM records"
        " WHERE pantry = %s AND tbl = 'locations' AND NOT deleted",
        (source,),
    ).fetchall()
    ours = {}
    for row in conn.execute(
        "SELECT id, lower(trim(fields ->> 'name')) AS name FROM records"
        " WHERE pantry = %s AND tbl = 'locations' AND NOT deleted ORDER BY seq",
        (target,),
    ).fetchall():
        if row.get("name"):
            ours.setdefault(row["name"], row["id"])
    folded = {r["id"]: ours[r["name"]] for r in theirs if r.get("name") and r["name"] in ours}
    for old, new in folded.items():
        for table, field in (("batches", "locationId"), ("products", "defaultLocationId")):
            conn.execute(
                "UPDATE records SET fields = jsonb_set(fields, ARRAY[%s], to_jsonb(%s::text))"
                " WHERE pantry = %s AND tbl = %s AND fields ->> %s = %s",
                (field, new, source, table, field, old),
            )
    cur = conn.execute(
        "UPDATE records AS r SET pantry = %(t)s, seq = nextval('change_seq'), updated_at = now()"
        " WHERE r.pantry = %(s)s AND NOT r.deleted"
        " AND NOT (r.tbl = 'locations' AND r.id = ANY(%(folded)s))"
        " AND NOT EXISTS (SELECT 1 FROM records x WHERE x.pantry = %(t)s AND x.tbl = r.tbl AND x.id = r.id)",
        {"t": target, "s": source, "folded": list(folded)},
    )
    return cur.rowcount or 0


def prune_ops(days: int = 60) -> int:
    with db.connect() as conn:
        cur = conn.execute(
            "DELETE FROM applied_ops WHERE applied_at < now() - make_interval(days => %s)", (days,)
        )
        return cur.rowcount or 0
