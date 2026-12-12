"""People already in Authentik, so the owner can pick family members instead of typing names.

Uses the read-only token of the pantry-directory service account (it can only view users), saved
on the home-network key page. Only sign-in names and display names leave this module.
"""

from __future__ import annotations

import logging
import threading
import time
from urllib.parse import urlsplit

import httpx

from . import secrets
from .config import settings

log = logging.getLogger("pantry.directory")

BUILT_IN = {"akadmin"}

# Kinds of Authentik account a person signs in with; service accounts are left out.
PEOPLE_TYPES = {"internal", "external"}
MAX_PAGES = 20
CACHE_SECONDS = 60


class DirectoryUnavailable(RuntimeError):
    """The user list can't be read; the message says why in plain words."""

    def __init__(self, message: str, status: int = 503) -> None:
        super().__init__(message)
        self.status = status


def authentik_url() -> str:
    """PANTRY_AUTHENTIK_URL if set, else https://auth.example.com from the issuer
    https://auth.example.com/application/o/pantry/."""
    parts = urlsplit(settings.authentik_url or settings.oidc_issuer or "")
    if parts.scheme not in ("http", "https") or not parts.netloc:
        return ""
    return f"{parts.scheme}://{parts.netloc}"


_cache: dict = {"at": 0.0, "people": None}
_lock = threading.Lock()


def clear_cache() -> None:
    with _lock:
        _cache["at"] = 0.0
        _cache["people"] = None


def check_token(token: str, client: httpx.Client) -> None:
    """Raise PermissionError if Authentik refuses the token, httpx errors if it can't be reached."""
    base = authentik_url()
    if not base:
        raise ValueError("no Authentik address")
    resp = client.get(
        f"{base}/api/v3/core/users/",
        params={"page_size": 1},
        headers=_headers(token),
    )
    if resp.status_code in (401, 403):
        raise PermissionError("refused")
    resp.raise_for_status()


def _headers(token: str) -> dict:
    return {"Authorization": f"Bearer {token}", "Accept": "application/json", "User-Agent": "pantry-api/1"}


def people(client: httpx.Client) -> list[dict]:
    """Active people in Authentik, sorted by display name: [{"username", "name"}]."""
    with _lock:
        if _cache["people"] is not None and time.time() - _cache["at"] < CACHE_SECONDS:
            return list(_cache["people"])
    token = secrets.load_directory_token()
    if not token:
        raise DirectoryUnavailable("The user list isn't set up on the server yet")
    base = authentik_url()
    if not base:
        raise DirectoryUnavailable("The server doesn't know where Authentik is")
    found: dict[str, dict] = {}
    url: str | None = f"{base}/api/v3/core/users/"
    params: dict | None = {"is_active": "true", "page_size": 100, "ordering": "username"}
    for _ in range(MAX_PAGES):
        if not url:
            break
        try:
            resp = client.get(url, params=params, headers=_headers(token), timeout=15)
        except httpx.HTTPError as exc:
            log.warning("could not reach Authentik for the user list: %s", type(exc).__name__)
            raise DirectoryUnavailable("Couldn't reach Authentik for the user list", 502) from None
        if resp.status_code in (401, 403):
            log.warning("Authentik refused the user-list token (%s)", resp.status_code)
            raise DirectoryUnavailable("Authentik didn't accept the server's user-list key", 502)
        if resp.status_code != 200:
            log.warning("Authentik user list answered %s", resp.status_code)
            raise DirectoryUnavailable("Authentik couldn't give the user list just now", 502)
        try:
            body = resp.json()
        except ValueError:
            raise DirectoryUnavailable("Authentik sent a user list the server couldn't read", 502) from None
        rows = body.get("results") if isinstance(body, dict) else None
        for row in rows or []:
            if not isinstance(row, dict):
                continue
            username = str(row.get("username") or "").strip()
            if not username or row.get("is_active") is False:
                continue
            if str(row.get("type") or "internal") not in PEOPLE_TYPES:
                continue
            # Authentik's own setup account (akadmin, "authentik Default Admin") isn't a person.
            if username.lower() in BUILT_IN:
                continue
            found[username.lower()] = {"username": username, "name": str(row.get("name") or "").strip()[:80]}
        # Follow Authentik's page numbers, never an address from the answer.
        pagination = body.get("pagination") if isinstance(body, dict) else None
        next_page = pagination.get("next") if isinstance(pagination, dict) else 0
        if isinstance(next_page, int) and next_page > 0:
            url = f"{base}/api/v3/core/users/"
            params = {"is_active": "true", "page_size": 100, "ordering": "username", "page": next_page}
        else:
            url = None
    result = sorted(found.values(), key=lambda p: ((p["name"] or p["username"]).lower(), p["username"].lower()))
    with _lock:
        _cache["at"] = time.time()
        _cache["people"] = result
    return list(result)


def ready() -> bool:
    return bool(secrets.load_directory_token()) and bool(authentik_url())
