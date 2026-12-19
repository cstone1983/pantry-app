"""The pantry API, reached by the phones through the tunnel at pantry.stoneyshome.com."""

from __future__ import annotations

import logging
import traceback
from contextlib import asynccontextmanager

import httpx
from fastapi import Depends, FastAPI, File, HTTPException, Query, Request, UploadFile
from fastapi.concurrency import run_in_threadpool
from fastapi.responses import FileResponse, JSONResponse, PlainTextResponse, StreamingResponse

from . import VERSION, db, directory, household, identify, images, live, lookup, secrets, sync
from .auth import User, require_user
from .config import settings

log = logging.getLogger("pantry")
logging.basicConfig(level=logging.INFO, format="%(asctime)s %(levelname)s %(name)s %(message)s")

MAX_UPLOAD = 15 * 1024 * 1024
http_client: httpx.Client | None = None


def client() -> httpx.Client:
    global http_client
    if http_client is None:
        http_client = httpx.Client(timeout=15, headers={"Accept": "application/json"})
    return http_client


@asynccontextmanager
async def lifespan(app: FastAPI):
    if settings.database_url:
        try:
            db.init(settings.database_url)
            sync.prune_ops()
        except Exception:  # noqa: BLE001 - /health reports it; keep serving
            log.exception("database start failed")
    for problem in settings.problems():
        log.warning("setup: %s", problem)
    yield
    db.close()
    if http_client is not None:
        http_client.close()


app = FastAPI(title="Pantry server", version=VERSION, lifespan=lifespan, docs_url=None, redoc_url=None)


@app.exception_handler(Exception)
async def unhandled(request: Request, exc: Exception):
    log.error("error on %s %s\n%s", request.method, request.url.path, traceback.format_exc())
    # The full traceback goes to the server's owners only; everyone else gets a plain message.
    if getattr(getattr(request.state, "user", None), "admin", False):
        return PlainTextResponse(traceback.format_exc(), status_code=500)
    return JSONResponse({"detail": "Server error"}, status_code=500)


@app.get("/health")
def health() -> dict:
    db_state = "not configured"
    if db.ready():
        db_state = "ok" if db.fetch_value("SELECT 1 AS one", default=0) == 1 else "error"
    problems = settings.problems()
    return {"ok": db_state == "ok" and not problems, "version": VERSION, "db": db_state, "problems": problems}


@app.get("/me")
def me(user: User = Depends(require_user)) -> dict:
    return {"username": user.username, "pantry": user.pantry, "owner": user.owner}


def _place(user: User) -> household.Place:
    return household.Place(user.pantry, user.owner, user.admin)


def require_owner(user: User = Depends(require_user)) -> User:
    if not user.owner:
        raise HTTPException(403, "Only the owner can change the family group")
    return user


@app.get("/household")
def household_view(user: User = Depends(require_user)) -> dict:
    """Who shares this pantry. Everyone in it can see the list."""
    return household.view(user.username, _place(user))


@app.post("/household/members")
async def household_add(request: Request, user: User = Depends(require_owner)) -> dict:
    try:
        body = await request.json()
    except ValueError:
        raise HTTPException(400, "Send JSON") from None
    if not isinstance(body, dict):
        raise HTTPException(400, "Send a JSON object")
    name = str(body.get("username") or "")
    where = _place(user)
    try:
        result = household.add(name, str(body.get("name") or ""), user.username, where)
    except household.BadMember as exc:
        raise HTTPException(400, str(exc)) from None
    # The person's own stock may have moved into the group: both pantries changed.
    live.hub.notify(where.pantry)
    live.hub.notify(household.own_pantry(name))
    return result


@app.get("/household/people")
def household_people(user: User = Depends(require_owner)) -> dict:
    """People already in Authentik, for picking family members. Owner only; names only."""
    try:
        found = directory.people(client())
    except directory.DirectoryUnavailable as exc:
        raise HTTPException(exc.status, str(exc)) from None
    return {"people": household.people(found, user.username, _place(user))}


@app.delete("/household/members/{username}")
def household_remove(username: str, user: User = Depends(require_owner)) -> dict:
    where = _place(user)
    try:
        result = household.remove(username, user.username, where)
        live.hub.notify(where.pantry)
        return result
    except household.BadMember as exc:
        raise HTTPException(400, str(exc)) from None
    except LookupError as exc:
        raise HTTPException(404, str(exc)) from None


@app.get("/lookup/{code}")
def do_lookup(code: str, refresh: bool = False, user: User = Depends(require_user)) -> dict:
    normal = lookup.normalize(code)
    if normal is None:
        raise HTTPException(400, "A barcode is 6 to 14 digits")
    result = lookup.lookup(normal, client(), refresh=refresh)
    # Tells the app it can offer to ask Claude when every source missed.
    result["can_identify"] = (not result.get("found")) and identify.configured()
    return result


def _code_or_400(code: str) -> str:
    normal = lookup.normalize(code)
    if normal is None:
        raise HTTPException(400, "A barcode is 6 to 14 digits")
    return normal


@app.post("/identify/{code}/barcode")
def identify_barcode(code: str, user: User = Depends(require_user)) -> dict:
    """Ask Claude about the barcode alone. The answer is shown to the owner, never saved as a product."""
    normal = _code_or_400(code)
    try:
        return identify.by_barcode(normal, client())
    except identify.NotAvailable as exc:
        raise HTTPException(503, str(exc)) from None


@app.post("/identify/{code}/photo")
async def identify_photo(code: str, file: UploadFile = File(...), user: User = Depends(require_user)) -> dict:
    """Ask Claude to read a photo of the package front. The photo is kept for the item's picture."""
    normal = _code_or_400(code)
    data = await file.read(MAX_UPLOAD + 1)
    if len(data) > MAX_UPLOAD:
        raise HTTPException(413, "Picture is too large (15 MB at most)")
    try:
        image_id = images.store(data, "own")
    except ValueError:
        raise HTTPException(400, "That file isn't a picture") from None
    try:
        return await run_in_threadpool(identify.by_photo, normal, image_id, data, client())
    except ValueError:
        raise HTTPException(400, "That picture couldn't be read") from None
    except identify.NotAvailable as exc:
        raise HTTPException(503, str(exc)) from None


@app.post("/identify/item")
async def identify_item(file: UploadFile = File(...), user: User = Depends(require_user)) -> dict:
    """Ask Claude what's in a photo of something with no barcode. Nothing is saved but the photo,
    kept for the item's picture; the app adds the item only when the owner saves it."""
    data = await file.read(MAX_UPLOAD + 1)
    if len(data) > MAX_UPLOAD:
        raise HTTPException(413, "Picture is too large (15 MB at most)")
    try:
        image_id = images.store(data, "own")
    except ValueError:
        raise HTTPException(400, "That file isn't a picture") from None
    try:
        return await run_in_threadpool(identify.by_item_photo, image_id, data, client())
    except ValueError:
        raise HTTPException(400, "That picture couldn't be read") from None
    except identify.NotAvailable as exc:
        raise HTTPException(503, str(exc)) from None


@app.post("/identify/{code}/accept")
async def identify_accept(code: str, request: Request, user: User = Depends(require_user)) -> dict:
    """The owner confirmed (and maybe corrected) Claude's answer: keep it as this barcode's product."""
    normal = _code_or_400(code)
    try:
        body = await request.json()
    except ValueError:
        raise HTTPException(400, "Send JSON") from None
    try:
        return identify.accept(normal, body)
    except identify.BadAnswer as exc:
        raise HTTPException(400, str(exc)) from None


@app.post("/images")
async def upload_image(file: UploadFile = File(...), user: User = Depends(require_user)) -> dict:
    data = await file.read(MAX_UPLOAD + 1)
    if len(data) > MAX_UPLOAD:
        raise HTTPException(413, "Picture is too large (15 MB at most)")
    try:
        image_id = images.store(data, "own")
    except ValueError:
        raise HTTPException(400, "That file isn't a picture") from None
    return {"id": image_id, "url": f"/images/{image_id}"}


@app.get("/images/{image_id}")
def get_image(image_id: str, user: User = Depends(require_user)):
    image_id = image_id.removesuffix(".jpg")
    if not images.valid_id(image_id):
        raise HTTPException(404, "No such picture")
    path = images.path_for(image_id)
    if not path.is_file():
        raise HTTPException(404, "No such picture")
    return FileResponse(path, media_type="image/jpeg", headers={"Cache-Control": "private, max-age=31536000, immutable"})


@app.post("/sync/push")
async def sync_push(request: Request, user: User = Depends(require_user)) -> dict:
    try:
        body = await request.json()
    except ValueError:
        raise HTTPException(400, "Send JSON") from None
    if not isinstance(body, dict):
        raise HTTPException(400, "Send a JSON object")
    device = str(body.get("device") or "").strip()
    if not 1 <= len(device) <= 100:
        raise HTTPException(400, "device must be text of 1 to 100 characters")
    # A phone that says which pantry it holds is stopped when this account now uses another
    # (added to or taken out of a family group): it starts over with the right one.
    held = body.get("pantry")
    if isinstance(held, str) and held and held != user.pantry:
        raise HTTPException(409, "This account now uses another pantry")
    try:
        result = sync.push(device, body.get("ops"), user.pantry)
    except sync.BadOp as exc:
        raise HTTPException(400, str(exc)) from None
    if result.get("applied"):
        live.hub.notify(user.pantry, result.get("seq", 0), device)
    return result


@app.get("/sync/events")
async def sync_events(request: Request, user: User = Depends(require_user)) -> StreamingResponse:
    """Stays open while the app is on screen and says when this pantry changes (see live.py)."""
    if live.busy():
        raise HTTPException(503, "Too many phones are listening; sync still works")
    return StreamingResponse(
        live.stream(user.pantry, request.is_disconnected),
        media_type="text/event-stream",
        headers={"Cache-Control": "no-cache", "X-Accel-Buffering": "no"},
    )


@app.get("/sync/pull")
def sync_pull(since: int = Query(0, ge=0), limit: int = Query(1000, ge=1, le=5000), user: User = Depends(require_user)) -> dict:
    return sync.pull(since, limit, user.pantry)


@app.get("/sync/counts")
def sync_counts(user: User = Depends(require_user)) -> dict:
    return sync.counts(user.pantry)


@app.get("/status")
def status(user: User = Depends(require_user)) -> dict:
    keys = secrets.load_kroger()
    sources = []
    for source in lookup.SOURCES:
        state = lookup.source_state.get(source.key, {})
        entry = {
            "name": source.name,
            "used_today": lookup.used_today(source.key),
            "last_ok": state.get("ok"),
            "last_detail": state.get("detail", "N/A"),
            "last_at": state.get("at", "N/A"),
        }
        if source.key == "kroger":
            entry["keys"] = "saved" if keys else "not set"
        sources.append(entry)
    claude_state = lookup.source_state.get(identify.KEY, {})
    sources.append({
        "name": "Claude",
        "used_today": lookup.used_today(identify.KEY),
        "daily_cap": settings.claude_daily,
        "set_up": identify.configured(),
        "last_ok": claude_state.get("ok"),
        "last_detail": claude_state.get("detail", "N/A"),
        "last_at": claude_state.get("at", "N/A"),
    })
    return {
        "version": VERSION,
        "sources": sources,
        "cache": {
            "found": int(db.fetch_value("SELECT count(*) AS n FROM lookup_cache WHERE found", default=0)),
            "missing": int(db.fetch_value("SELECT count(*) AS n FROM lookup_cache WHERE NOT found", default=0)),
        },
        "images": int(db.fetch_value("SELECT count(*) AS n FROM images", default=0)),
        "records": sync.counts(user.pantry),
    }
