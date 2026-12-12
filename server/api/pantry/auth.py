"""Checks Authentik access tokens (RS256/ES256 JWTs) against the issuer's published keys."""

from __future__ import annotations

import threading
from dataclasses import dataclass

import jwt
from fastapi import HTTPException, Request

from .config import settings


@dataclass
class User:
    username: str
    subject: str
    # Owners (PANTRY_ALLOWED_USERS) manage the family group; members only share the pantry.
    owner: bool = True


class _Keys:
    """One cached PyJWKClient per issuer."""

    def __init__(self) -> None:
        self._clients: dict[str, jwt.PyJWKClient] = {}
        self._lock = threading.Lock()

    def signing_key(self, issuer: str, token: str):
        with self._lock:
            client = self._clients.get(issuer)
            if client is None:
                # Cloudflare turns away urllib's default User-Agent, so send our own.
                client = jwt.PyJWKClient(
                    issuer.rstrip("/") + "/jwks/",
                    cache_keys=True,
                    lifespan=3600,
                    headers={"User-Agent": "pantry-api/1"},
                    timeout=10,
                )
                self._clients[issuer] = client
        return client.get_signing_key_from_jwt(token).key


_keys = _Keys()


def verify(token: str) -> User:
    issuer = settings.oidc_issuer
    if not issuer or not settings.allowed_users:
        raise HTTPException(503, "Sign-in is not set up on this server yet")
    try:
        unverified = jwt.decode(token, options={"verify_signature": False})
    except jwt.PyJWTError:
        raise HTTPException(401, "Not a valid sign-in token") from None
    if str(unverified.get("iss", "")).rstrip("/") != issuer.rstrip("/"):
        raise HTTPException(401, "Token is from another sign-in server")
    try:
        key = _keys.signing_key(issuer, token)
    except jwt.PyJWKClientError:
        raise HTTPException(503, "Could not reach the sign-in server's keys") from None
    try:
        claims = jwt.decode(
            token,
            key,
            algorithms=["RS256", "ES256"],
            audience=settings.oidc_audience,
            issuer=unverified.get("iss"),
            leeway=60,
            options={"require": ["exp", "iss", "aud"]},
        )
    except jwt.ExpiredSignatureError:
        raise HTTPException(401, "Sign-in has expired") from None
    except jwt.PyJWTError:
        raise HTTPException(401, "Not a valid sign-in token") from None
    username = str(claims.get("preferred_username") or "").strip()
    if not username:
        raise HTTPException(403, "This account isn't allowed to use the pantry server")
    if username in settings.allowed_users:
        return User(username=username, subject=str(claims.get("sub") or ""), owner=True)
    # Family members the owner added in the app.
    from . import household

    if household.is_member(username):
        return User(username=username, subject=str(claims.get("sub") or ""), owner=False)
    raise HTTPException(403, "This account isn't in the family group. Ask the owner to add it in Settings.")


def require_user(request: Request) -> User:
    header = request.headers.get("authorization", "")
    scheme, _, token = header.partition(" ")
    if scheme.lower() != "bearer" or not token.strip():
        raise HTTPException(401, "Sign in first", headers={"WWW-Authenticate": "Bearer"})
    user = verify(token.strip())
    request.state.user = user
    return user
