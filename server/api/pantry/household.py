"""Pantries and family groups.

The owners in PANTRY_ALLOWED_USERS share the house pantry. Anyone else who signs in gets a pantry
of their own, and can start a family group of their own by adding people to it. People in a group
share its owner's pantry; only the owner changes the group. A person is in one group at most.
When someone who has their own pantry is added to a group, their stock moves into the group's
pantry, so nothing is lost.
"""

from __future__ import annotations

import re
from dataclasses import dataclass

from . import db, sync
from .config import settings

HOUSE = sync.HOUSE

# Authentik usernames: letters, digits and . _ - @ + (an email address works too).
_USERNAME = re.compile(r"^[A-Za-z0-9._@+-]{1,150}$")


class BadMember(ValueError):
    pass


@dataclass
class Place:
    """Where a signed-in person stands: which pantry they use, whether they own its group, and
    whether they are one of the server's owners (PANTRY_ALLOWED_USERS)."""

    pantry: str
    owner: bool
    admin: bool


def own_pantry(username: str) -> str:
    return "u:" + (username or "").lower()


def is_admin(username: str) -> bool:
    return username in settings.allowed_users


def _admin_any_case(username: str) -> bool:
    low = (username or "").lower()
    return any(o.lower() == low for o in settings.allowed_users)


def membership(username: str) -> dict | None:
    """The group this person was added to, or None."""
    if not db.ready():
        return None
    rows = db.fetch_all(
        "SELECT username, pantry FROM household_members WHERE lower(username) = lower(%s)", (username,)
    )
    return rows[0] if rows else None


def is_member(username: str) -> bool:
    """Whether this person was added to someone's family group."""
    return membership(username) is not None


def place(username: str) -> Place:
    if is_admin(username):
        return Place(HOUSE, True, True)
    found = membership(username)
    if found:
        return Place(str(found.get("pantry") or HOUSE), False, False)
    return Place(own_pantry(username), True, False)


def owners_of(pantry: str) -> list[str]:
    if pantry == HOUSE:
        return list(settings.allowed_users)
    return [pantry[2:]] if pantry.startswith("u:") else []


def members(pantry: str = HOUSE) -> list[dict]:
    rows = db.fetch_all(
        "SELECT username, coalesce(name, '') AS name, coalesce(added_by, '') AS added_by, added_at"
        " FROM household_members WHERE pantry = %s ORDER BY lower(coalesce(nullif(name, ''), username))",
        (pantry,),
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


def view(username: str, where: Place | None = None) -> dict:
    where = where or place(username)
    return {
        "you": username,
        "owner": where.owner,
        "owners": owners_of(where.pantry),
        "members": members(where.pantry),
    }


def add(username: str, name: str, by: str, where: Place | None = None) -> dict:
    """Adds a person to the family group of `by` (who must own it). Returns the group as `by` sees
    it, plus how many of the person's own rows moved into the group's pantry."""
    where = where or place(by)
    username = (username or "").strip()
    name = (name or "").strip()[:80]
    if not _USERNAME.match(username):
        raise BadMember("Use their sign-in name: letters, numbers and . _ - @ + only")
    if not where.owner:
        raise BadMember("Only the owner can change the family group")
    if username.lower() == (by or "").lower():
        raise BadMember("That's you")
    if _admin_any_case(username):
        if where.pantry == HOUSE:
            raise BadMember(f"{username} is already an owner")
        raise BadMember(f"{username} has the house pantry and can't join another group")
    moved = 0
    with db.connect() as conn:
        # One change to groups and stock at a time (the same lock pushes take).
        conn.execute("SELECT pg_advisory_xact_lock(%s)", (sync.PUSH_LOCK,))
        exists = conn.execute(
            "SELECT username, pantry FROM household_members WHERE lower(username) = lower(%s)", (username,)
        ).fetchone()
        if exists and exists["pantry"] == where.pantry:
            conn.execute(
                "UPDATE household_members SET name = %s WHERE username = %s",
                (name or None, exists["username"]),
            )
        elif exists:
            raise BadMember(f"{username} is already in someone else's family group")
        else:
            theirs = own_pantry(username)
            has_group = conn.execute(
                "SELECT 1 AS one FROM household_members WHERE pantry = %s LIMIT 1", (theirs,)
            ).fetchone()
            if has_group:
                raise BadMember(f"{username} has a family group of their own. They need to remove its people first.")
            conn.execute(
                "INSERT INTO household_members (username, name, added_by, pantry) VALUES (%s, %s, %s, %s)",
                (username, name or None, by, where.pantry),
            )
            moved = sync.move(conn, theirs, where.pantry)
    out = view(by, where)
    out["moved"] = moved
    return out


def remove(username: str, by: str, where: Place | None = None) -> dict:
    """Takes a person out of the group. What they added stays in the group's pantry; they go back
    to a pantry of their own."""
    where = where or place(by)
    if any(o.lower() == (username or "").lower() for o in owners_of(where.pantry)):
        raise BadMember("Owners are set on the server and can't be removed here")
    with db.connect() as conn:
        gone = conn.execute(
            "DELETE FROM household_members WHERE lower(username) = lower(%s) AND pantry = %s RETURNING username",
            (username, where.pantry),
        ).fetchone()
    if not gone:
        raise LookupError(f"{username} isn't in the family group")
    return view(by, where)


def people(found: list[dict], by: str, where: Place | None = None) -> list[dict]:
    """Authentik people with where they stand, for the owner's picker. `elsewhere` marks people
    who can't be added here: in another group, owners of the house pantry, or owners of a group
    of their own."""
    where = where or place(by)
    groups = {
        str(r.get("u") or ""): str(r.get("pantry") or "")
        for r in db.fetch_all("SELECT lower(username) AS u, pantry FROM household_members")
    }
    with_groups = {str(r.get("pantry") or "") for r in db.fetch_all("SELECT DISTINCT pantry FROM household_members")}
    owners = {o.lower() for o in owners_of(where.pantry)}
    admins = {o.lower() for o in settings.allowed_users}
    out = []
    for p in found:
        username = str(p.get("username") or "")
        if not username or not _USERNAME.match(username):
            continue
        low = username.lower()
        member = groups.get(low) == where.pantry
        elsewhere = (
            (low in groups and not member)
            or (low in admins and where.pantry != HOUSE)
            or (low not in owners and own_pantry(low) in with_groups)
        )
        out.append(
            {
                "username": username,
                "name": str(p.get("name") or ""),
                "owner": low in owners,
                "member": member,
                "you": low == (by or "").lower(),
                "elsewhere": bool(elsewhere),
            }
        )
    return out
