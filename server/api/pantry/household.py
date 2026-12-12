"""The family group: who besides the owners may sign in and share the house pantry.

Owners come from PANTRY_ALLOWED_USERS and can't be removed here. Members are kept in the
database, so the owner adds and removes them from the app with no restart. Everyone in the group
sees and changes the same stock; only owners change the group.
"""

from __future__ import annotations

import re

from . import db
from .config import settings

# Authentik usernames: letters, digits and . _ - @ + (an email address works too).
_USERNAME = re.compile(r"^[A-Za-z0-9._@+-]{1,150}$")


class BadMember(ValueError):
    pass


def is_owner(username: str) -> bool:
    return username in settings.allowed_users


def is_member(username: str) -> bool:
    """Whether a family member (not an owner) by this name is in the group."""
    if not db.ready():
        return False
    rows = db.fetch_all("SELECT 1 AS one FROM household_members WHERE lower(username) = lower(%s)", (username,))
    return bool(rows)


def members() -> list[dict]:
    rows = db.fetch_all(
        "SELECT username, coalesce(name, '') AS name, coalesce(added_by, '') AS added_by, added_at"
        " FROM household_members ORDER BY lower(coalesce(nullif(name, ''), username))"
    )
    return [
        {
            "username": r.get("username", ""),
            "name": r.get("name", ""),
            "added_by": r.get("added_by", ""),
            "added_at": r["added_at"].isoformat() if r.get("added_at") else "N/A",
        }
        for r in rows
    ]


def view(username: str) -> dict:
    return {
        "you": username,
        "owner": is_owner(username),
        "owners": list(settings.allowed_users),
        "members": members(),
    }


def add(username: str, name: str, added_by: str) -> dict:
    username = (username or "").strip()
    name = (name or "").strip()[:80]
    if not _USERNAME.match(username):
        raise BadMember("Use their sign-in name: letters, numbers and . _ - @ + only")
    if any(o.lower() == username.lower() for o in settings.allowed_users):
        raise BadMember(f"{username} is already an owner")
    with db.connect() as conn:
        exists = conn.execute(
            "SELECT username FROM household_members WHERE lower(username) = lower(%s)", (username,)
        ).fetchone()
        if exists:
            conn.execute(
                "UPDATE household_members SET name = %s WHERE username = %s",
                (name or None, exists["username"]),
            )
        else:
            conn.execute(
                "INSERT INTO household_members (username, name, added_by) VALUES (%s, %s, %s)",
                (username, name or None, added_by),
            )
    return view(added_by)


def remove(username: str, by: str) -> dict:
    if any(o.lower() == (username or "").lower() for o in settings.allowed_users):
        raise BadMember("Owners are set on the server and can't be removed here")
    with db.connect() as conn:
        gone = conn.execute(
            "DELETE FROM household_members WHERE lower(username) = lower(%s) RETURNING username", (username,)
        ).fetchone()
    if not gone:
        raise LookupError(f"{username} isn't in the family group")
    return view(by)


def people(found: list[dict], by: str) -> list[dict]:
    """Authentik people with where they stand in the family group, for the owner's picker."""
    member_names = {m.get("username", "").lower() for m in members()}
    owners = {o.lower() for o in settings.allowed_users}
    out = []
    for p in found:
        username = str(p.get("username") or "")
        if not username or not _USERNAME.match(username):
            continue
        low = username.lower()
        out.append(
            {
                "username": username,
                "name": str(p.get("name") or ""),
                "owner": low in owners,
                "member": low in member_names,
                "you": low == (by or "").lower(),
            }
        )
    return out
