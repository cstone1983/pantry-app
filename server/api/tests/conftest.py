import os
import sys
import time
from pathlib import Path

import httpx
import jwt
import pytest
from cryptography.hazmat.primitives.asymmetric import rsa

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

DB_URL = os.environ.get("PANTRY_TEST_DATABASE_URL", "postgresql://postgres@127.0.0.1:55432/pantry_test")
ISSUER = "https://auth.example.test/application/o/pantry/"

from pantry import auth, db, images, lookup, secrets  # noqa: E402
from pantry.config import settings  # noqa: E402

PRIVATE_KEY = rsa.generate_private_key(public_exponent=65537, key_size=2048)


def make_token(username="owner", audience="pantry-app", issuer=ISSUER, expires_in=600):
    now = int(time.time())
    claims = {
        "iss": issuer,
        "aud": audience,
        "sub": "abc",
        "preferred_username": username,
        "iat": now,
        "exp": now + expires_in,
    }
    return jwt.encode(claims, PRIVATE_KEY, algorithm="RS256")


@pytest.fixture(autouse=True)
def configured(tmp_path, monkeypatch):
    monkeypatch.setattr(settings, "database_url", DB_URL)
    monkeypatch.setattr(settings, "oidc_issuer", ISSUER)
    monkeypatch.setattr(settings, "oidc_audience", "pantry-app")
    monkeypatch.setattr(settings, "allowed_users", ["owner"])
    monkeypatch.setattr(settings, "data_dir", tmp_path / "data")
    monkeypatch.setattr(settings, "off_contact", "owner@example.test")
    monkeypatch.setattr(settings, "setup_hosts", ["10.0.0.5:8091"])
    monkeypatch.setattr(auth._keys, "signing_key", lambda issuer, token: PRIVATE_KEY.public_key())
    # Tests never resolve real hosts.
    monkeypatch.setattr(images, "_public_address", lambda host: host != "internal.example.test")
    lookup.source_state.clear()
    from pantry import directory

    directory.clear_cache()
    from pantry import identify

    identify.limit._calls.clear()
    monkeypatch.setattr(settings, "claude_hook_url", "")
    monkeypatch.setattr(settings, "claude_hook_key", "")
    for source in lookup.SOURCES:
        source.limit._calls.clear()
        if hasattr(source, "_token"):
            source._token = None
    db.init(DB_URL)
    with db.connect() as conn:
        conn.execute(
            "TRUNCATE records, applied_ops, lookup_cache, source_usage, images, claude_tries, household_members;"
            " ALTER SEQUENCE change_seq RESTART WITH 1"
        )
    yield
    db.close()


@pytest.fixture
def token():
    return make_token()


@pytest.fixture
def api(token, monkeypatch):
    from fastapi.testclient import TestClient

    from pantry import main

    with TestClient(main.app) as c:
        c.headers["Authorization"] = f"Bearer {token}"
        yield c


def png_bytes(size=(40, 30), color=(200, 30, 30)):
    import io

    from PIL import Image

    out = io.BytesIO()
    Image.new("RGB", size, color).save(out, "PNG")
    return out.getvalue()


@pytest.fixture
def fake_web(monkeypatch):
    """Answers outbound requests from a dict of handlers keyed by host."""
    from pantry import main

    handlers = {}
    calls = []

    def handle(request: httpx.Request):
        calls.append(request)
        handler = handlers.get(request.url.host)
        if handler is None:
            return httpx.Response(404)
        return handler(request)

    client = httpx.Client(transport=httpx.MockTransport(handle))
    monkeypatch.setattr(main, "http_client", client)
    yield handlers, calls
    client.close()
