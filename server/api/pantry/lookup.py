"""Barcode lookups: the server's own cache, then Open Food Facts, Kroger and UPCitemdb."""

from __future__ import annotations

import base64
import datetime as dt
import logging
import threading
import time
from collections import deque
from dataclasses import dataclass, field
from typing import Any, Callable
from urllib.parse import urlsplit

import httpx
from psycopg.types.json import Jsonb

from . import VERSION, db, images, secrets
from .config import settings

log = logging.getLogger("pantry.lookup")

FOUND_FRESH = dt.timedelta(days=90)
MISS_RETRY = dt.timedelta(days=7)
PARTIAL_RETRY = dt.timedelta(hours=1)

OFF_HOSTS = ("openfoodfacts.org", "openbeautyfacts.org", "openpetfoodfacts.org", "openproductsfacts.org")


def normalize(code: str) -> str | None:
    digits = "".join(ch for ch in (code or "") if ch.isdigit())
    if len(digits) < 6 or len(digits) > 14:
        return None
    return digits


def empty_result(code: str) -> dict[str, Any]:
    return {
        "code": code,
        "found": False,
        "name": None,
        "brand": None,
        "size": None,
        "categories": [],
        "source": None,
        "image": None,
        "credit": None,
    }


class SourceSkipped(Exception):
    """The source wasn't asked (no keys, over its limit, or down), so a miss isn't final."""


@dataclass
class Found:
    name: str
    brand: str | None = None
    size: str | None = None
    categories: list[str] = field(default_factory=list)
    image_url: str | None = None


class RateLimit:
    """At most `per_minute` calls in any 60 seconds, and `per_day` a day (counted in the database)."""

    def __init__(self, source: str, per_minute: int, per_day: Callable[[], int] | None = None):
        self.source = source
        self.per_minute = per_minute
        self.per_day = per_day
        self._calls: deque[float] = deque()
        self._lock = threading.Lock()

    def take(self) -> None:
        now = time.monotonic()
        with self._lock:
            while self._calls and now - self._calls[0] > 60:
                self._calls.popleft()
            if len(self._calls) >= self.per_minute:
                raise SourceSkipped(f"{self.source}: over its per-minute limit")
            if self.per_day is not None:
                limit = self.per_day()
                if used_today(self.source) >= limit:
                    raise SourceSkipped(f"{self.source}: over its daily limit")
            self._calls.append(now)
        count_call(self.source)


def used_today(source: str) -> int:
    return int(
        db.fetch_value(
            "SELECT calls FROM source_usage WHERE source = %s AND day = current_date", (source,), 0
        )
    )


def count_call(source: str) -> None:
    try:
        with db.connect() as conn:
            conn.execute(
                "INSERT INTO source_usage (source, day, calls) VALUES (%s, current_date, 1)"
                " ON CONFLICT (source, day) DO UPDATE SET calls = source_usage.calls + 1",
                (source,),
            )
    except Exception:  # noqa: BLE001 - counting must not stop a lookup
        log.exception("could not count a call to %s", source)


# Last outcome of each source, for the status page. Never holds keys.
source_state: dict[str, dict[str, Any]] = {}


def _note(source: str, ok: bool, detail: str) -> None:
    source_state[source] = {"ok": ok, "detail": detail, "at": dt.datetime.now(dt.UTC).isoformat()}


class OpenFoodFacts:
    name = "Open Food Facts"
    key = "openfoodfacts"
    credit = "Open Food Facts, ODbL; photo CC BY-SA"
    fields = (
        "product_name,product_name_en,generic_name,generic_name_en,brands,quantity,"
        "categories_tags,image_front_url,image_url,image_front_small_url,selected_images"
    )

    def __init__(self) -> None:
        self.limit = RateLimit(self.key, per_minute=12)

    def user_agent(self) -> str:
        contact = settings.off_contact or "no contact set"
        return f"PantryServer/{VERSION} ({contact})"

    def lookup(self, code: str, client: httpx.Client) -> Found | None:
        self.limit.take()
        url = f"https://world.openfoodfacts.org/api/v3/product/{code}"
        params = {"product_type": "all", "fields": self.fields}
        headers = {"User-Agent": self.user_agent()}
        resp = None
        for _ in range(3):  # product_type=all can send us to a sister site
            resp = client.get(url, params=params, headers=headers, follow_redirects=False, timeout=10)
            if resp.is_redirect:
                target = urlsplit(resp.headers.get("location", ""))
                host = (target.hostname or "").lower()
                if target.scheme != "https" or not any(host == h or host.endswith("." + h) for h in OFF_HOSTS):
                    raise SourceSkipped("Open Food Facts sent us somewhere unexpected")
                url, params = resp.headers["location"], None
                continue
            break
        if resp is None or resp.status_code == 404:
            return None
        if resp.status_code == 429 or resp.status_code >= 500:
            raise SourceSkipped(f"Open Food Facts answered {resp.status_code}")
        if resp.status_code != 200:
            return None
        return self.parse(resp.json())

    @staticmethod
    def parse(body: Any) -> Found | None:
        if not isinstance(body, dict):
            return None
        product = body.get("product")
        if not isinstance(product, dict):
            return None
        name = next(
            (
                str(product.get(k) or "").strip()
                for k in ("product_name", "product_name_en", "generic_name", "generic_name_en")
                if str(product.get(k) or "").strip()
            ),
            None,
        )
        if not name:
            return None
        brand = next((b.strip() for b in str(product.get("brands") or "").split(",") if b.strip()), None)
        size = str(product.get("quantity") or "").strip() or None
        tags = product.get("categories_tags")
        categories = [str(t) for t in tags] if isinstance(tags, list) else []
        return Found(name, brand, size, categories, OpenFoodFacts.front_image(product))

    @staticmethod
    def front_image(product: dict) -> str | None:
        candidates = [
            str(product.get(k) or "").strip()
            for k in ("image_front_url", "image_url", "image_front_small_url")
        ]
        selected = product.get("selected_images")
        front = selected.get("front") if isinstance(selected, dict) else None
        if isinstance(front, dict):
            for size in ("display", "small", "thumb"):
                by_lang = front.get(size)
                if isinstance(by_lang, dict):
                    if by_lang.get("en"):
                        candidates.append(str(by_lang["en"]))
                    candidates.extend(str(v) for v in by_lang.values())
        for url in candidates:
            host = (urlsplit(url).hostname or "").lower()
            if url.startswith("https://") and any(host == h or host.endswith("." + h) for h in OFF_HOSTS):
                return url
        return None


class Kroger:
    name = "Kroger"
    key = "kroger"
    credit = "Kroger product data"
    token_url = "https://api.kroger.com/v1/connect/oauth2/token"

    def __init__(self) -> None:
        self.limit = RateLimit(self.key, per_minute=60, per_day=lambda: settings.kroger_daily)
        self._token: tuple[str, float, str] | None = None  # (token, expires, client_id)
        self._lock = threading.Lock()

    @staticmethod
    def candidates(code: str) -> list[str]:
        """Kroger's productId is 13 digits; for UPC-A it usually drops the check digit."""
        out: list[str] = []
        if len(code) in (12, 13):
            out.append(code[:-1].zfill(13))
        out.append(code.zfill(13))
        return list(dict.fromkeys(c for c in out if len(c) == 13))

    @staticmethod
    def fetch_token(client_id: str, client_secret: str, client: httpx.Client) -> tuple[str, int]:
        basic = base64.b64encode(f"{client_id}:{client_secret}".encode()).decode()
        resp = client.post(
            Kroger.token_url,
            data={"grant_type": "client_credentials", "scope": "product.compact"},
            headers={"Authorization": f"Basic {basic}", "User-Agent": f"PantryServer/{VERSION}"},
            timeout=10,
        )
        if resp.status_code in (400, 401, 403):
            raise PermissionError("Kroger did not accept the client ID and secret")
        resp.raise_for_status()
        body = resp.json()
        return str(body["access_token"]), int(body.get("expires_in") or 1800)

    def token(self, client: httpx.Client) -> str:
        keys = secrets.load_kroger()
        if keys is None:
            raise SourceSkipped("Kroger keys are not saved yet")
        with self._lock:
            if self._token and self._token[2] == keys.client_id and self._token[1] > time.time() + 60:
                return self._token[0]
            try:
                token, lifetime = self.fetch_token(keys.client_id, keys.client_secret, client)
            except PermissionError as exc:
                raise SourceSkipped(str(exc)) from None
            self._token = (token, time.time() + lifetime, keys.client_id)
            return token

    def lookup(self, code: str, client: httpx.Client) -> Found | None:
        token = self.token(client)
        for product_id in self.candidates(code):
            self.limit.take()
            resp = client.get(
                f"https://api.kroger.com/v1/products/{product_id}",
                headers={"Authorization": f"Bearer {token}", "Accept": "application/json"},
                timeout=10,
            )
            if resp.status_code in (400, 404):
                continue
            if resp.status_code == 401:
                with self._lock:
                    self._token = None
                raise SourceSkipped("Kroger refused the sign-in token")
            if resp.status_code != 200:
                raise SourceSkipped(f"Kroger answered {resp.status_code}")
            found = self.parse(resp.json())
            if found:
                return found
        return None

    @staticmethod
    def parse(body: Any) -> Found | None:
        data = body.get("data") if isinstance(body, dict) else None
        if isinstance(data, list):
            data = data[0] if data else None
        if not isinstance(data, dict):
            return None
        name = str(data.get("description") or "").strip()
        if not name:
            return None
        brand = str(data.get("brand") or "").strip() or None
        size = None
        items = data.get("items")
        if isinstance(items, list) and items and isinstance(items[0], dict):
            size = str(items[0].get("size") or "").strip() or None
        cats = data.get("categories")
        categories = [str(c) for c in cats] if isinstance(cats, list) else []
        image = None
        pictures = data.get("images")
        if isinstance(pictures, list):
            ordered = sorted(
                (p for p in pictures if isinstance(p, dict)),
                key=lambda p: (p.get("perspective") != "front", not p.get("featured")),
            )
            for picture in ordered:
                sizes = {s.get("size"): s.get("url") for s in picture.get("sizes") or [] if isinstance(s, dict)}
                image = next((sizes[s] for s in ("large", "xlarge", "medium") if sizes.get(s)), None)
                if image:
                    break
        return Found(name, brand, size, categories, image)


class UpcItemDb:
    name = "UPCitemdb"
    key = "upcitemdb"
    credit = "UPCitemdb"

    def __init__(self) -> None:
        self.limit = RateLimit(self.key, per_minute=5, per_day=lambda: settings.upcitemdb_daily)

    def lookup(self, code: str, client: httpx.Client) -> Found | None:
        self.limit.take()
        resp = client.get(
            "https://api.upcitemdb.com/prod/trial/lookup",
            params={"upc": code},
            headers={"User-Agent": f"PantryServer/{VERSION}", "Accept": "application/json"},
            timeout=10,
        )
        if resp.status_code == 404:
            return None
        if resp.status_code == 429 or resp.status_code >= 500:
            raise SourceSkipped(f"UPCitemdb answered {resp.status_code}")
        if resp.status_code != 200:
            return None
        return self.parse(resp.json())

    @staticmethod
    def parse(body: Any) -> Found | None:
        if not isinstance(body, dict) or body.get("code") != "OK":
            return None
        items = body.get("items")
        if not isinstance(items, list) or not items or not isinstance(items[0], dict):
            return None
        item = items[0]
        title = str(item.get("title") or "").strip()
        if not title:
            return None
        brand = str(item.get("brand") or "").strip() or None
        size = str(item.get("size") or "").strip() or None
        categories = [c.strip() for c in str(item.get("category") or "").split(">") if c.strip()]
        pics = item.get("images")
        image = next((str(u) for u in pics or [] if str(u).startswith("https://")), None) if isinstance(pics, list) else None
        return Found(title, brand, size, categories, image)


SOURCES: list[Any] = [OpenFoodFacts(), Kroger(), UpcItemDb()]


def _from_cache(code: str) -> dict | None:
    rows = db.fetch_all(
        "SELECT found, complete, source, result, fetched_at FROM lookup_cache WHERE code = %s", (code,)
    )
    if not rows:
        return None
    row = rows[0]
    age = dt.datetime.now(dt.UTC) - row["fetched_at"]
    if row["found"]:
        fresh = age < FOUND_FRESH
    else:
        fresh = age < (MISS_RETRY if row["complete"] else PARTIAL_RETRY)
    if not fresh:
        return None
    result = empty_result(code)
    if isinstance(row.get("result"), dict):
        result.update(row["result"])
    result["cached"] = True
    return result


def _save(code: str, result: dict, complete: bool) -> None:
    stored = {k: v for k, v in result.items() if k != "cached"}
    try:
        with db.connect() as conn:
            conn.execute(
                "INSERT INTO lookup_cache (code, found, complete, source, result, fetched_at)"
                " VALUES (%s, %s, %s, %s, %s, now())"
                " ON CONFLICT (code) DO UPDATE SET found = excluded.found, complete = excluded.complete,"
                " source = excluded.source, result = excluded.result, fetched_at = now()",
                (code, bool(result["found"]), complete, result.get("source"), Jsonb(stored)),
            )
    except Exception:  # noqa: BLE001 - an answer without caching is still an answer
        log.exception("could not cache lookup for %s", code)


CONFIRMED_SOURCES = ("Claude (barcode)", "Claude (photo)")


def _confirmed(code: str) -> dict | None:
    """An answer the owner confirmed in the app. Sources that still miss never overwrite it."""
    rows = db.fetch_all("SELECT result FROM lookup_cache WHERE code = %s AND found AND source = ANY(%s)",
                        (code, list(CONFIRMED_SOURCES)))
    if not rows or not isinstance(rows[0].get("result"), dict):
        return None
    result = empty_result(code)
    result.update(rows[0]["result"])
    result["cached"] = True
    return result


def lookup(code: str, client: httpx.Client, refresh: bool = False) -> dict:
    if not refresh:
        cached = _from_cache(code)
        if cached is not None:
            return cached
    result = empty_result(code)
    complete = True
    for source in SOURCES:
        try:
            found = source.lookup(code, client)
            _note(source.key, True, "found" if found else "not found")
        except SourceSkipped as exc:
            complete = False
            _note(source.key, False, str(exc))
            continue
        except (httpx.HTTPError, ValueError) as exc:
            complete = False
            _note(source.key, False, f"{type(exc).__name__}")
            log.info("%s failed for a lookup: %s", source.name, type(exc).__name__)
            continue
        if found is None:
            continue
        if not result["found"]:
            result.update(
                found=True,
                name=found.name,
                brand=found.brand,
                size=found.size,
                categories=found.categories,
                source=source.name,
                credit=source.credit,
            )
        if found.image_url:
            image_id = images.download(found.image_url, client, source.key)
            if image_id:
                result["image"] = f"/images/{image_id}"
                if source.name != result["source"]:
                    result["credit"] = f"{result['credit']}; photo {source.credit}"
                break
        # Found without a picture: let the next source try for one.
    if not result["found"]:
        confirmed = _confirmed(code)
        if confirmed is not None:
            return confirmed
    _save(code, result, complete)
    result["cached"] = False
    return result
