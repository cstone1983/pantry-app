"""Asking Claude about a barcode no source knows, through the owner's n8n web hook.

Claude runs on the owner's subscription inside n8n; this server never holds an Anthropic key.
Nothing Claude says is saved as a product until the owner accepts it in the app (see accept()).
"""

from __future__ import annotations

import base64
import datetime as dt
import io
import html
import logging
import re
from typing import Any
from urllib.parse import urlsplit

import httpx
from PIL import Image, ImageOps
from psycopg.types.json import Jsonb

from . import VERSION, db, images, lookup
from .config import settings

log = logging.getLogger("pantry.identify")

KEY = "claude"
SOURCE_BARCODE = "Claude (barcode)"
SOURCE_PHOTO = "Claude (photo)"
CREDIT = "Identified by Claude, confirmed by you"
CREDIT_FOUND_AT = "Identified by Claude from {host}, confirmed by you"
# The page Claude found a barcode on is read once more here, only to check that its picture is on it.
MAX_PAGE = 2 * 1024 * 1024
# Barcode lookups let Claude search the web, so it can take longer than a photo read.
HOOK_TIMEOUT = 140
_HOST = re.compile(r"^(?=.{1,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$")
# A barcode-only answer is remembered this long, so the same code isn't asked about again.
BARCODE_TRY_FRESH = dt.timedelta(days=30)
# The web hook takes about 125,000 characters in all, so the photo sent to Claude stays well under.
MAX_PHOTO_B64 = 95_000
PHOTO_SIDES = (1024, 896, 768, 640, 512)
PHOTO_QUALITIES = (80, 70, 60, 50)

limit = lookup.RateLimit(KEY, per_minute=6, per_day=lambda: settings.claude_daily)


class NotAvailable(Exception):
    """Claude can't be asked right now (not set up, over its limit, or the hook failed)."""


def configured() -> bool:
    return bool(settings.claude_hook_url and settings.claude_hook_key and settings.claude_daily > 0)


def blank_answer(code: str, mode: str) -> dict[str, Any]:
    return {
        "code": code,
        "mode": mode,
        "asked": False,
        "known": False,
        "name": "",
        "brand": "",
        "size": "",
        "category": "",
        "confidence": 0.0,
        "reason": "",
        "source": SOURCE_BARCODE if mode == "barcode" else SOURCE_PHOTO,
        "image": None,
        "found_at": "",
        "cached": False,
        # Only for a photo with no barcode (mode "item"): sold loose, pieces counted, what one piece is.
        "loose": False,
        "count": 0,
        "unit": "",
    }


def found_at(value: Any) -> str:
    """The https page Claude says it found the barcode on, reduced to host and path; "" if it isn't one."""
    if not isinstance(value, str) or not value.strip() or len(value) > 500:
        return ""
    try:
        parts = urlsplit(value.strip())
        port = parts.port
    except ValueError:
        return ""
    host = (parts.hostname or "").lower()
    if parts.scheme != "https" or parts.username or parts.password or port or not _HOST.match(host):
        return ""
    path = parts.path if re.fullmatch(r"[A-Za-z0-9/._~%+-]*", parts.path or "") else ""
    return f"https://{host}{path}"[:300]


def found_at_host(value: Any) -> str:
    url = found_at(value)
    return urlsplit(url).hostname or "" if url else ""


def _clean(value: Any, length: int) -> str:
    return value.strip()[:length] if isinstance(value, str) else ""


def _ask(payload: dict, client: httpx.Client) -> dict:
    """Send one request to the n8n hook and return its normalized answer."""
    if not configured():
        raise NotAvailable("Claude lookups are not set up on the server")
    try:
        limit.take()
    except lookup.SourceSkipped as exc:
        raise NotAvailable(str(exc)) from None
    try:
        resp = client.post(
            settings.claude_hook_url,
            json=payload,
            headers={"x-pantry-key": settings.claude_hook_key, "User-Agent": f"PantryServer/{VERSION}"},
            timeout=HOOK_TIMEOUT,
        )
    except httpx.HTTPError as exc:
        lookup._note(KEY, False, type(exc).__name__)
        raise NotAvailable("Couldn't reach Claude just now") from None
    try:
        body = resp.json() if resp.status_code == 200 else {}
    except ValueError:
        body = {}
    if not isinstance(body, dict) or body.get("ok") is not True:
        detail = body.get("error") if isinstance(body, dict) and body.get("error") else f"answered {resp.status_code}"
        lookup._note(KEY, False, str(detail)[:200])
        log.info("claude hook failed: %s", str(detail)[:200])
        raise NotAvailable("Claude couldn't answer just now")
    lookup._note(KEY, True, "known" if body.get("known") else "unknown")
    return body


def _fill(answer: dict, body: dict, min_confidence: float, need_page: bool = False) -> dict:
    try:
        confidence = max(0.0, min(1.0, float(body.get("confidence") or 0)))
    except (TypeError, ValueError):
        confidence = 0.0
    answer.update(
        asked=True,
        name=_clean(body.get("name"), 120),
        brand=_clean(body.get("brand"), 80),
        size=_clean(body.get("size"), 40),
        category=_clean(body.get("category"), 60),
        confidence=confidence,
        reason=_clean(body.get("reason"), 240),
        found_at=found_at(body.get("source_url")),
    )
    answer["known"] = bool(body.get("known") is True and answer["name"] and confidence >= min_confidence)
    if need_page and not answer["found_at"]:
        # A barcode answer has to come from a page that lists the code, never from memory alone.
        answer["known"] = False
    if not answer["known"]:
        # Below the bar it's a guess, and guesses are never shown as answers.
        answer.update(name="", brand="", size="", category="", found_at="")
    return answer


def _page_text(url: str, client: httpx.Client) -> str:
    """The page at `url` (public https only, no redirects to elsewhere), or "" if it can't be read."""
    if not images.url_allowed(url):
        return ""
    try:
        with client.stream("GET", url, follow_redirects=False, timeout=15,
                           headers={"User-Agent": f"PantryServer/{VERSION}"}) as resp:
            if resp.status_code != 200:
                return ""
            body = bytearray()
            for chunk in resp.iter_bytes():
                body.extend(chunk)
                if len(body) > MAX_PAGE:
                    return ""
        return body.decode(resp.encoding or "utf-8", errors="replace")
    except httpx.HTTPError as exc:
        log.info("could not read the page %s (%s)", urlsplit(url).hostname, type(exc).__name__)
        return ""


def picture_from_page(page_url: str, picture_url: Any, client: httpx.Client) -> str | None:
    """Keep the product picture Claude named, but only if the page it found the barcode on shows it.

    Returns `/images/<id>` for the server's own copy, or None."""
    if not page_url or not isinstance(picture_url, str):
        return None
    picture = picture_url.strip()
    if not picture.startswith("https://") or len(picture) > 1000 or not images.url_allowed(picture):
        return None
    page = _page_text(page_url, client)
    if not page or (picture not in page and html.escape(picture, quote=True) not in page):
        log.info("picture not on the page Claude named (%s)", urlsplit(page_url).hostname)
        return None
    image_id = images.download(picture, client, KEY)
    return f"/images/{image_id}" if image_id else None


def _remember(code: str, mode: str, answer: dict) -> None:
    stored = {k: v for k, v in answer.items() if k != "cached"}
    try:
        with db.connect() as conn:
            conn.execute(
                "INSERT INTO claude_tries (code, mode, answer, asked_at) VALUES (%s, %s, %s, now())"
                " ON CONFLICT (code, mode) DO UPDATE SET answer = excluded.answer, asked_at = now()",
                (code, mode, Jsonb(stored)),
            )
    except Exception:  # noqa: BLE001 - an answer without remembering it is still an answer
        log.exception("could not remember the Claude answer for %s", code)


def _recent_barcode_try(code: str) -> dict | None:
    rows = db.fetch_all("SELECT answer, asked_at FROM claude_tries WHERE code = %s AND mode = 'barcode'", (code,))
    if not rows or not isinstance(rows[0].get("answer"), dict):
        return None
    if dt.datetime.now(dt.UTC) - rows[0]["asked_at"] > BARCODE_TRY_FRESH:
        return None
    if "found_at" not in rows[0]["answer"]:
        return None  # asked before Claude could search the web, so worth asking again
    answer = blank_answer(code, "barcode")
    answer.update(rows[0]["answer"])
    answer["cached"] = True
    return answer


def _hints(code: str) -> str:
    """Whatever the sources found, as a short line (a found name without a match is still a clue)."""
    rows = db.fetch_all("SELECT result FROM lookup_cache WHERE code = %s", (code,))
    result = rows[0].get("result") if rows else None
    if not isinstance(result, dict):
        return ""
    parts = [str(result.get(k) or "").strip() for k in ("name", "brand", "size")]
    return ", ".join(p for p in parts if p)[:300]


def by_barcode(code: str, client: httpx.Client) -> dict:
    cached = _recent_barcode_try(code)
    if cached is not None:
        return cached
    body = _ask({"mode": "barcode", "barcode": code, "hints": _hints(code)}, client)
    answer = _fill(blank_answer(code, "barcode"), body, settings.claude_min_confidence, need_page=True)
    if answer["known"]:
        answer["image"] = picture_from_page(answer["found_at"], body.get("image_url"), client)
    _remember(code, "barcode", answer)
    return answer


def photo_for_claude(data: bytes) -> tuple[str, str]:
    """A JPEG small enough for the hook, as base64. Raises ValueError if it isn't a picture."""
    try:
        with Image.open(io.BytesIO(data)) as img:
            img = ImageOps.exif_transpose(img).convert("RGB")
            for side in PHOTO_SIDES:
                copy = img.copy()
                copy.thumbnail((side, side))
                for quality in PHOTO_QUALITIES:
                    out = io.BytesIO()
                    copy.save(out, "JPEG", quality=quality, optimize=True)
                    encoded = base64.b64encode(out.getvalue()).decode()
                    if len(encoded) <= MAX_PHOTO_B64:
                        return encoded, "image/jpeg"
    except (OSError, ValueError, Image.DecompressionBombError) as exc:
        raise ValueError("not a picture") from exc
    raise ValueError("picture could not be made small enough")


_UNIT = re.compile(r"[^a-z ]")


def by_item_photo(image_id: str, data: bytes, client: httpx.Client) -> dict:
    """A photo of something with no barcode (produce, bulk, bakery, leftovers).

    Nothing is remembered: with no barcode there is nothing to look up next time. The app keeps
    the item by its name once the owner saves it."""
    encoded, media_type = photo_for_claude(data)
    body = _ask({"mode": "item", "barcode": "", "hints": "", "media_type": media_type, "image_b64": encoded}, client)
    answer = _fill(blank_answer("", "item"), body, settings.claude_photo_min_confidence)
    answer["source"] = SOURCE_PHOTO
    answer["image"] = f"/images/{image_id}"
    if answer["known"]:
        try:
            count = int(round(float(body.get("count") or 0)))
        except (TypeError, ValueError):
            count = 0
        answer.update(
            loose=body.get("loose") is True,
            count=max(0, min(99, count)),
            unit=_UNIT.sub("", _clean(body.get("unit"), 20).lower()).strip(),
        )
    # A photo answer never comes from a web page.
    answer["found_at"] = ""
    return answer


def by_photo(code: str, image_id: str, data: bytes, client: httpx.Client) -> dict:
    encoded, media_type = photo_for_claude(data)
    body = _ask(
        {"mode": "photo", "barcode": code, "hints": _hints(code), "media_type": media_type, "image_b64": encoded},
        client,
    )
    answer = _fill(blank_answer(code, "photo"), body, settings.claude_photo_min_confidence)
    answer["image"] = f"/images/{image_id}"
    _remember(code, "photo", answer)
    return answer


class BadAnswer(ValueError):
    pass


def accept(code: str, body: Any) -> dict:
    """Save the owner's confirmed (and maybe corrected) answer as this barcode's product."""
    if not isinstance(body, dict):
        raise BadAnswer("Send a JSON object")
    name = _clean(body.get("name"), 120)
    if not name:
        raise BadAnswer("A name is required")
    source = body.get("source")
    if source not in (SOURCE_BARCODE, SOURCE_PHOTO):
        raise BadAnswer("source must be one of the Claude sources")
    image = body.get("image")
    image_id = None
    if isinstance(image, str) and image:
        candidate = image.removeprefix("/images/").removesuffix(".jpg")
        from . import images  # local import keeps this module light for tests

        if not images.valid_id(candidate) or not images.path_for(candidate).is_file():
            raise BadAnswer("image must be a picture this server holds")
        image_id = candidate
    category = _clean(body.get("category"), 60)
    host = found_at_host(body.get("found_at")) if source == SOURCE_BARCODE else ""
    result = lookup.empty_result(code)
    result.update(
        found=True,
        name=name,
        brand=_clean(body.get("brand"), 80) or None,
        size=_clean(body.get("size"), 40) or None,
        categories=[category] if category else [],
        source=source,
        image=f"/images/{image_id}" if image_id else None,
        credit=CREDIT_FOUND_AT.format(host=host) if host else CREDIT,
    )
    lookup._save(code, result, True)
    result["cached"] = False
    return result
