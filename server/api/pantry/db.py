"""Postgres connection pool and schema migrations."""

from __future__ import annotations

import logging
import threading
from contextlib import contextmanager
from typing import Any, Iterator

from psycopg.rows import dict_row
from psycopg_pool import ConnectionPool

log = logging.getLogger("pantry.db")

# Each entry runs once, in order, inside one transaction. Never edit an entry that has shipped:
# add a new one at the end.
MIGRATIONS: list[str] = [
    # 1: shared stock, lookup cache, images
    """
    CREATE SEQUENCE IF NOT EXISTS change_seq;

    CREATE TABLE IF NOT EXISTS records (
        tbl        text        NOT NULL,
        id         text        NOT NULL,
        fields     jsonb       NOT NULL DEFAULT '{}'::jsonb,
        deleted    boolean     NOT NULL DEFAULT false,
        seq        bigint      NOT NULL,
        created_at timestamptz NOT NULL DEFAULT now(),
        updated_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY (tbl, id)
    );
    CREATE INDEX IF NOT EXISTS records_seq ON records (seq);

    CREATE TABLE IF NOT EXISTS applied_ops (
        op_id      text        PRIMARY KEY,
        applied_at timestamptz NOT NULL DEFAULT now()
    );

    CREATE TABLE IF NOT EXISTS lookup_cache (
        code       text        PRIMARY KEY,
        found      boolean     NOT NULL,
        complete   boolean     NOT NULL DEFAULT true,
        source     text,
        result     jsonb,
        fetched_at timestamptz NOT NULL DEFAULT now()
    );

    CREATE TABLE IF NOT EXISTS source_usage (
        source text NOT NULL,
        day    date NOT NULL,
        calls  integer NOT NULL DEFAULT 0,
        PRIMARY KEY (source, day)
    );

    CREATE TABLE IF NOT EXISTS images (
        id           text        PRIMARY KEY,
        width        integer     NOT NULL DEFAULT 0,
        height       integer     NOT NULL DEFAULT 0,
        origin       text        NOT NULL DEFAULT 'own',
        source_url   text,
        created_at   timestamptz NOT NULL DEFAULT now()
    );
    """,
    # 2: what Claude said about barcodes no source knew (answers wait for the owner's OK)
    """
    CREATE TABLE IF NOT EXISTS claude_tries (
        code     text        NOT NULL,
        mode     text        NOT NULL,
        answer   jsonb       NOT NULL DEFAULT '{}'::jsonb,
        asked_at timestamptz NOT NULL DEFAULT now(),
        PRIMARY KEY (code, mode)
    );
    """,
    # 3: the family group: people besides the owners who share the house pantry
    """
    CREATE TABLE IF NOT EXISTS household_members (
        username text        PRIMARY KEY,
        name     text,
        added_by text,
        added_at timestamptz NOT NULL DEFAULT now()
    );
    CREATE UNIQUE INDEX IF NOT EXISTS household_members_lower ON household_members (lower(username));
    """,
    # 4: more than one pantry. Everything so far is the owners' house pantry; anyone else who
    # signs in gets a pantry of their own ("u:" + sign-in name) until someone adds them to a group.
    """
    ALTER TABLE records ADD COLUMN IF NOT EXISTS pantry text NOT NULL DEFAULT 'house';
    ALTER TABLE records DROP CONSTRAINT IF EXISTS records_pkey;
    ALTER TABLE records ADD PRIMARY KEY (pantry, tbl, id);
    CREATE INDEX IF NOT EXISTS records_pantry_seq ON records (pantry, seq);
    ALTER TABLE household_members ADD COLUMN IF NOT EXISTS pantry text NOT NULL DEFAULT 'house';
    CREATE INDEX IF NOT EXISTS household_members_pantry ON household_members (pantry);
    """,
]

_pool: ConnectionPool | None = None
_pool_lock = threading.Lock()


def init(database_url: str) -> None:
    """Open the pool (closing any earlier one) and bring the schema up to date."""
    global _pool
    with _pool_lock:
        if _pool is not None:
            _pool.close()
        _pool = ConnectionPool(
            database_url,
            min_size=1,
            max_size=8,
            kwargs={"row_factory": dict_row, "autocommit": False},
            open=True,
        )
    migrate()


def close() -> None:
    global _pool
    with _pool_lock:
        if _pool is not None:
            _pool.close()
            _pool = None


def ready() -> bool:
    return _pool is not None


@contextmanager
def connect() -> Iterator[Any]:
    """A connection in a transaction: committed on success, rolled back on any error."""
    if _pool is None:
        raise RuntimeError("database is not configured")
    with _pool.connection() as conn:
        yield conn


def migrate() -> None:
    with connect() as conn:
        conn.execute(
            "CREATE TABLE IF NOT EXISTS schema_version ("
            " version integer PRIMARY KEY, applied_at timestamptz NOT NULL DEFAULT now())"
        )
        # One migrator at a time, so two containers starting together don't race.
        conn.execute("SELECT pg_advisory_xact_lock(784512)")
        row = conn.execute("SELECT coalesce(max(version), 0) AS v FROM schema_version").fetchone()
        current = int((row or {}).get("v") or 0)
        for number, sql in enumerate(MIGRATIONS, start=1):
            if number <= current:
                continue
            log.info("applying migration %s", number)
            conn.execute(sql)
            conn.execute("INSERT INTO schema_version (version) VALUES (%s)", (number,))


def fetch_all(sql: str, params: tuple | dict = ()) -> list[dict]:
    """Read rows, or an empty list if the database can't answer (for status pages)."""
    try:
        with connect() as conn:
            return list(conn.execute(sql, params).fetchall())
    except Exception:  # noqa: BLE001 - a status read must never break the page
        log.exception("read failed")
        return []


def fetch_value(sql: str, params: tuple | dict = (), default: Any = 0) -> Any:
    """Read one value, or `default` if there is no row or the database can't answer."""
    rows = fetch_all(sql, params)
    if not rows:
        return default
    value = next(iter(rows[0].values()), None)
    return default if value is None else value
