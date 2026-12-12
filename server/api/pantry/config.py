"""Settings from the environment. Every value has a fallback, and problems() lists what is missing."""

from __future__ import annotations

import os
from dataclasses import dataclass, field
from pathlib import Path


def _env(name: str, default: str = "") -> str:
    value = os.environ.get(name)
    return value.strip() if value is not None else default


def _env_int(name: str, default: int) -> int:
    try:
        return int(_env(name, str(default)))
    except ValueError:
        return default


def _env_float(name: str, default: float) -> float:
    try:
        return float(_env(name, str(default)))
    except ValueError:
        return default


def _env_list(name: str) -> list[str]:
    return [part.strip() for part in _env(name).split(",") if part.strip()]


@dataclass
class Settings:
    database_url: str = ""
    oidc_issuer: str = ""
    oidc_audience: str = ""
    allowed_users: list[str] = field(default_factory=list)
    data_dir: Path = Path("/data")
    off_contact: str = ""
    upcitemdb_daily: int = 90
    kroger_daily: int = 9000
    setup_hosts: list[str] = field(default_factory=list)
    claude_hook_url: str = ""
    claude_hook_key: str = ""
    claude_daily: int = 50
    claude_min_confidence: float = 0.85
    claude_photo_min_confidence: float = 0.5
    # Where the server reads Authentik's user list. Empty: the issuer's host. The public address
    # doesn't serve Authentik's API, so this is usually the home-network address.
    authentik_url: str = ""

    @classmethod
    def from_env(cls) -> "Settings":
        return cls(
            database_url=_env("PANTRY_DATABASE_URL"),
            oidc_issuer=_env("PANTRY_OIDC_ISSUER"),
            oidc_audience=_env("PANTRY_OIDC_AUDIENCE", "pantry-app"),
            allowed_users=_env_list("PANTRY_ALLOWED_USERS"),
            data_dir=Path(_env("PANTRY_DATA_DIR", "/data") or "/data"),
            off_contact=_env("PANTRY_OFF_CONTACT"),
            upcitemdb_daily=_env_int("PANTRY_UPCITEMDB_DAILY", 90),
            kroger_daily=_env_int("PANTRY_KROGER_DAILY", 9000),
            setup_hosts=_env_list("PANTRY_SETUP_HOSTS"),
            claude_hook_url=_env("PANTRY_CLAUDE_HOOK_URL"),
            claude_hook_key=_env("PANTRY_CLAUDE_HOOK_KEY"),
            claude_daily=_env_int("PANTRY_CLAUDE_DAILY", 50),
            claude_min_confidence=_env_float("PANTRY_CLAUDE_MIN_CONFIDENCE", 0.85),
            claude_photo_min_confidence=_env_float("PANTRY_CLAUDE_PHOTO_MIN_CONFIDENCE", 0.5),
            authentik_url=_env("PANTRY_AUTHENTIK_URL"),
        )

    @property
    def images_dir(self) -> Path:
        return self.data_dir / "images"

    @property
    def secrets_dir(self) -> Path:
        return self.data_dir / "secrets"

    def problems(self) -> list[str]:
        out: list[str] = []
        if not self.database_url:
            out.append("PANTRY_DATABASE_URL is not set")
        if not self.oidc_issuer:
            out.append("PANTRY_OIDC_ISSUER is not set, so nobody can sign in")
        if not self.allowed_users:
            out.append("PANTRY_ALLOWED_USERS is empty, so nobody can sign in")
        if not self.off_contact:
            out.append("PANTRY_OFF_CONTACT is not set; Open Food Facts asks for a contact address")
        return out


settings = Settings.from_env()
