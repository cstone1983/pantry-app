"""One-time page for the Kroger keys and the Authentik user-list token. Served on the home network only (its own port, which the
tunnel doesn't route), and closed once keys are saved."""

from __future__ import annotations

import html
import logging
from urllib.parse import parse_qs, urlsplit

import httpx
from fastapi import FastAPI, Request
from fastapi.responses import HTMLResponse, PlainTextResponse

from . import directory, secrets
from .config import settings
from .lookup import Kroger

log = logging.getLogger("pantry.setup")
app = FastAPI(docs_url=None, redoc_url=None, openapi_url=None)

STYLE = """
body{font-family:system-ui,sans-serif;max-width:34rem;margin:3rem auto;padding:0 1rem;color:#1d2321;background:#f7f6f2}
h1{font-size:1.4rem}label{display:block;margin:1rem 0 .3rem;font-weight:600}
input{width:100%;box-sizing:border-box;padding:.6rem;border:1px solid #b9bdb7;border-radius:.4rem;font-size:1rem}
button{margin-top:1.4rem;padding:.7rem 1.2rem;border:0;border-radius:.4rem;background:#2f6b4f;color:#fff;font-size:1rem}
.note{color:#58605c}.bad{color:#a33b2b}.ok{color:#2f6b4f}
"""


def page(body: str, status: int = 200) -> HTMLResponse:
    return HTMLResponse(
        f"<!doctype html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>"
        f"<meta name=robots content=noindex><title>Pantry server keys</title><style>{STYLE}</style></head>"
        f"<body>{body}</body></html>",
        status_code=status,
        headers={"Cache-Control": "no-store", "X-Frame-Options": "DENY", "Referrer-Policy": "same-origin"},
    )


KROGER_SAVED = "<h1>Kroger keys are saved</h1><p class=ok>The pantry server is using them.</p>"
DIRECTORY_SAVED = (
    "<h1>Authentik user list key is saved</h1>"
    "<p class=ok>The app can now list your Authentik users when you add family members.</p>"
)
ALL_CLOSED = "<p class=note>Everything is saved, so this page is now closed. To replace a key, ask Claude to reopen it.</p>"


def kroger_form(message: str = "") -> str:
    return (
        "<h1>Kroger keys for the pantry server</h1>"
        "<p class=note>From your Kroger developer app, Stone Home Pantry. They're saved on the server only and "
        "never shown again.</p>"
        f"{message}"
        "<form method=post action=/kroger autocomplete=off>"
        "<label for=cid>Client ID</label><input id=cid name=client_id required maxlength=200 autocomplete=off spellcheck=false>"
        "<label for=sec>Client secret</label><input id=sec name=client_secret type=password required maxlength=200 autocomplete=new-password>"
        "<button type=submit>Check and save</button></form>"
    )


def directory_form(message: str = "") -> str:
    return (
        "<h1>Authentik user list key</h1>"
        "<p class=note>Lets the app list the people already in Authentik when you add family members. "
        "In Authentik, open Directory, then Tokens and App passwords, and copy the token "
        "<b>pantry-directory-api</b>. It can only view users. It's saved on the server only and never shown again.</p>"
        f"{message}"
        "<form method=post action=/directory autocomplete=off>"
        "<label for=tok>Token</label><input id=tok name=token type=password required maxlength=400 autocomplete=new-password>"
        "<button type=submit>Check and save</button></form>"
    )


def whole_page(kroger_message: str = "", directory_message: str = "") -> str:
    """Each key's form while it's missing, a saved note once it's there."""
    kroger_done = secrets.load_kroger() is not None
    directory_done = secrets.load_directory_token() is not None
    parts = [
        KROGER_SAVED if kroger_done else kroger_form(kroger_message),
        DIRECTORY_SAVED if directory_done else directory_form(directory_message),
    ]
    if kroger_done and directory_done:
        parts.append(ALL_CLOSED)
    return "<hr>".join(parts)


def same_page(request: Request, host: str) -> bool:
    """True when the form post came from this page. Browsers send Origin "null" when a page
    hides its address (an older copy of this page did), so the browser's own same-origin flag
    counts too; a post from any other site carries neither."""
    origin = request.headers.get("origin")
    if origin and origin != "null":
        return urlsplit(origin).netloc.lower() == host
    return request.headers.get("sec-fetch-site", "").lower() == "same-origin"


@app.middleware("http")
async def home_network_only(request: Request, call_next):
    host = (request.headers.get("host") or "").lower()
    if not settings.setup_hosts or host not in [h.lower() for h in settings.setup_hosts]:
        return PlainTextResponse("Not found", status_code=404)
    if request.method == "POST" and not same_page(request, host):
        log.info("key page: refused a form post that didn't come from this page")
        return PlainTextResponse("This form only works from its own page", status_code=403)
    return await call_next(request)


@app.get("/")
def index():
    return page(whole_page())


@app.post("/kroger")
async def save(request: Request):
    if secrets.load_kroger() is not None:
        return page(whole_page(), status=409)
    raw = (await request.body())[:4096]
    fields = parse_qs(raw.decode("utf-8", "replace"))
    client_id = (fields.get("client_id") or [""])[0].strip()
    client_secret = (fields.get("client_secret") or [""])[0].strip()
    if not client_id or not client_secret or len(client_id) > 200 or len(client_secret) > 200:
        log.info("key page: a box was empty")
        return page(whole_page(kroger_message="<p class=bad>Fill in both boxes.</p>"), status=400)
    try:
        with httpx.Client(timeout=15) as http:
            Kroger.fetch_token(client_id, client_secret, http)
    except PermissionError:
        log.info("key page: Kroger did not accept the keys")
        return page(
            whole_page(kroger_message="<p class=bad>Kroger didn't accept that client ID and secret. Nothing was saved.</p>"),
            400,
        )
    except (httpx.HTTPError, KeyError, ValueError) as exc:
        log.warning("could not reach Kroger to check the keys: %s", type(exc).__name__)
        return page(
            whole_page(
                kroger_message=f"<p class=bad>Couldn't reach Kroger to check them ({html.escape(type(exc).__name__)}). "
                "Nothing was saved; try again.</p>"
            ),
            502,
        )
    secrets.save_kroger(client_id, client_secret)
    log.info("Kroger keys saved")
    return page(whole_page())


@app.post("/directory")
async def save_directory(request: Request):
    if secrets.load_directory_token() is not None:
        return page(whole_page(), status=409)
    raw = (await request.body())[:4096]
    fields = parse_qs(raw.decode("utf-8", "replace"))
    token = (fields.get("token") or [""])[0].strip()
    if not token or len(token) > 400 or any(ch.isspace() for ch in token):
        log.info("key page: the Authentik token box was empty or not a token")
        return page(whole_page(directory_message="<p class=bad>Paste the token from Authentik.</p>"), status=400)
    try:
        with httpx.Client(timeout=15) as http:
            directory.check_token(token, http)
    except PermissionError:
        log.info("key page: Authentik did not accept the token")
        return page(
            whole_page(directory_message="<p class=bad>Authentik didn't accept that token. Nothing was saved.</p>"),
            400,
        )
    except httpx.HTTPStatusError as exc:
        code = exc.response.status_code
        log.warning("Authentik answered %s when checking the token", code)
        return page(
            whole_page(
                directory_message=f"<p class=bad>Authentik answered {code} instead of the user list, so the server "
                "may be using the wrong Authentik address. Nothing was saved.</p>"
            ),
            502,
        )
    except (httpx.HTTPError, ValueError) as exc:
        log.warning("could not reach Authentik to check the token: %s", type(exc).__name__)
        return page(
            whole_page(
                directory_message=f"<p class=bad>Couldn't reach Authentik to check it ({html.escape(type(exc).__name__)}). "
                "Nothing was saved; try again.</p>"
            ),
            502,
        )
    secrets.save_directory_token(token)
    directory.clear_cache()
    log.info("Authentik user list token saved")
    return page(whole_page())
