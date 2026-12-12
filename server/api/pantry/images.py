"""Product pictures: safe download, re-encoding to JPEG, storage on disk by content hash."""

from __future__ import annotations

import hashlib
import io
import ipaddress
import logging
import socket
from pathlib import Path
from urllib.parse import urljoin, urlsplit

import httpx
from PIL import Image, ImageOps

from . import db
from .config import settings

log = logging.getLogger("pantry.images")

MAX_DOWNLOAD = 8 * 1024 * 1024
MAX_SIDE = 1024
Image.MAX_IMAGE_PIXELS = 40_000_000

ID_CHARS = set("0123456789abcdef")


def valid_id(image_id: str) -> bool:
    return len(image_id) == 32 and set(image_id) <= ID_CHARS


def path_for(image_id: str) -> Path:
    return settings.images_dir / image_id[:2] / f"{image_id}.jpg"


def store(data: bytes, origin: str, source_url: str | None = None) -> str:
    """Re-encode `data` as a JPEG no larger than MAX_SIDE and keep it. Returns the image id.

    Raises ValueError if the bytes aren't a picture."""
    try:
        with Image.open(io.BytesIO(data)) as probe:
            probe.verify()
        with Image.open(io.BytesIO(data)) as img:
            img = ImageOps.exif_transpose(img)
            if img.mode not in ("RGB", "L"):
                background = Image.new("RGB", img.size, (255, 255, 255))
                rgba = img.convert("RGBA")
                background.paste(rgba, mask=rgba.split()[-1])
                img = background
            elif img.mode == "L":
                img = img.convert("RGB")
            img.thumbnail((MAX_SIDE, MAX_SIDE))
            out = io.BytesIO()
            img.save(out, "JPEG", quality=85, optimize=True)
            width, height = img.size
    except (OSError, ValueError, Image.DecompressionBombError) as exc:
        raise ValueError("not a picture") from exc
    encoded = out.getvalue()
    image_id = hashlib.sha256(encoded).hexdigest()[:32]
    target = path_for(image_id)
    if not target.exists():
        target.parent.mkdir(parents=True, exist_ok=True)
        tmp = target.with_suffix(".tmp")
        tmp.write_bytes(encoded)
        tmp.replace(target)
    with db.connect() as conn:
        conn.execute(
            "INSERT INTO images (id, width, height, origin, source_url) VALUES (%s, %s, %s, %s, %s)"
            " ON CONFLICT (id) DO NOTHING",
            (image_id, width, height, origin, source_url),
        )
    return image_id


def _public_address(host: str) -> bool:
    """True when every address the host resolves to is on the public internet."""
    try:
        infos = socket.getaddrinfo(host, 443, proto=socket.IPPROTO_TCP)
    except socket.gaierror:
        return False
    if not infos:
        return False
    for info in infos:
        address = ipaddress.ip_address(info[4][0])
        if not address.is_global:
            return False
    return True


def url_allowed(url: str) -> bool:
    if not url or len(url) > 1000:
        return False
    try:
        parts = urlsplit(url.strip())
    except ValueError:
        return False
    if parts.scheme != "https" or parts.username or parts.password:
        return False
    if parts.port not in (None, 443) or not parts.hostname:
        return False
    return _public_address(parts.hostname)


def download(url: str, client: httpx.Client, origin: str) -> str | None:
    """Fetch a picture from a lookup source and store it. Returns the image id, or None."""
    current = url
    try:
        for _ in range(4):
            if not url_allowed(current):
                log.info("image address refused: %s", urlsplit(current).hostname)
                return None
            with client.stream("GET", current, follow_redirects=False, timeout=15) as resp:
                if resp.is_redirect:
                    location = resp.headers.get("location", "")
                    current = urljoin(current, location)
                    continue
                if resp.status_code != 200:
                    return None
                declared = resp.headers.get("content-length")
                if declared and declared.isdigit() and int(declared) > MAX_DOWNLOAD:
                    return None
                body = bytearray()
                for chunk in resp.iter_bytes():
                    body.extend(chunk)
                    if len(body) > MAX_DOWNLOAD:
                        return None
            return store(bytes(body), origin, url)
    except (httpx.HTTPError, ValueError) as exc:
        log.info("image download failed (%s): %s", type(exc).__name__, urlsplit(url).hostname)
    return None
