"""Lookup-source keys kept in the server's data folder (never in the repo, never logged)."""

from __future__ import annotations

import json
import os
import time
from dataclasses import dataclass

from .config import settings

KROGER_FILE = "kroger.json"


@dataclass(frozen=True)
class KrogerKeys:
    client_id: str
    client_secret: str
    saved_at: float

    def __repr__(self) -> str:  # never print the secret by accident
        return f"KrogerKeys(client_id=<hidden>, client_secret=<hidden>, saved_at={self.saved_at})"


def _path():
    return settings.secrets_dir / KROGER_FILE


def load_kroger() -> KrogerKeys | None:
    try:
        raw = json.loads(_path().read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None
    client_id = str(raw.get("client_id") or "").strip()
    client_secret = str(raw.get("client_secret") or "").strip()
    if not client_id or not client_secret:
        return None
    try:
        saved_at = float(raw.get("saved_at") or 0)
    except (TypeError, ValueError):
        saved_at = 0.0
    return KrogerKeys(client_id, client_secret, saved_at)


def save_kroger(client_id: str, client_secret: str) -> None:
    """Write the keys readable by this server's own user only."""
    folder = settings.secrets_dir
    folder.mkdir(parents=True, exist_ok=True)
    os.chmod(folder, 0o700)
    target = _path()
    tmp = target.with_suffix(".tmp")
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w", encoding="utf-8") as fh:
        json.dump(
            {"client_id": client_id, "client_secret": client_secret, "saved_at": time.time()}, fh
        )
    os.replace(tmp, target)
