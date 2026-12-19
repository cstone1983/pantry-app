"""Live change notices for phones that have the app open.

A phone keeps GET /sync/events open while the app is on screen. When a push changes a pantry, every
phone listening on that pantry gets a short "changed" event and pulls as usual; the event carries
no stock, only the new sequence number and which device made the change, so a phone can skip its
own. A notice that can't be delivered (a slow phone) is dropped: the phone pulls everything new
the next time anyway.

The server runs as one uvicorn process, so the listeners live in memory here. A stream ends after
STREAM_SECONDS so the phone reconnects with a fresh sign-in token and the current pantry.
"""

from __future__ import annotations

import asyncio
import json
import logging
import threading
from collections import defaultdict
from typing import AsyncIterator

log = logging.getLogger("pantry.live")

HEARTBEAT_SECONDS = 20.0
STREAM_SECONDS = 600.0
MAX_LISTENERS = 200
QUEUE_SIZE = 16


class Full(Exception):
    """Too many phones are listening already."""


class Hub:
    def __init__(self) -> None:
        self._listeners: dict[str, set[asyncio.Queue]] = defaultdict(set)
        self._loop: asyncio.AbstractEventLoop | None = None
        self._lock = threading.Lock()

    def count(self, pantry: str | None = None) -> int:
        with self._lock:
            if pantry is not None:
                return len(self._listeners.get(pantry, ()))
            return sum(len(s) for s in self._listeners.values())

    def subscribe(self, pantry: str) -> asyncio.Queue:
        """Call from the event loop. Raises Full when too many phones listen."""
        loop = asyncio.get_running_loop()
        with self._lock:
            if sum(len(s) for s in self._listeners.values()) >= MAX_LISTENERS:
                raise Full()
            self._loop = loop
            queue: asyncio.Queue = asyncio.Queue(maxsize=QUEUE_SIZE)
            self._listeners[pantry].add(queue)
            return queue

    def unsubscribe(self, pantry: str, queue: asyncio.Queue) -> None:
        with self._lock:
            found = self._listeners.get(pantry)
            if found is None:
                return
            found.discard(queue)
            if not found:
                self._listeners.pop(pantry, None)

    def notify(self, pantry: str, seq: int = 0, device: str = "") -> None:
        """Tells phones on this pantry that it changed. Safe from any thread; never raises."""
        try:
            message = {"seq": int(seq or 0), "device": str(device or "")}
            with self._lock:
                loop = self._loop
                if loop is None or not self._listeners.get(pantry):
                    return
            try:
                running = asyncio.get_running_loop()
            except RuntimeError:
                running = None
            if running is loop:
                self._deliver(pantry, message)
            elif not loop.is_closed():
                loop.call_soon_threadsafe(self._deliver, pantry, message)
        except Exception:  # noqa: BLE001 - a notice is a nicety; the push already worked
            log.exception("live notice failed")

    def _deliver(self, pantry: str, message: dict) -> None:
        with self._lock:
            queues = list(self._listeners.get(pantry, ()))
        for queue in queues:
            try:
                queue.put_nowait(message)
            except asyncio.QueueFull:
                pass

    def clear(self) -> None:
        with self._lock:
            self._listeners.clear()
            self._loop = None


hub = Hub()


def busy() -> bool:
    """Whether another phone would be one too many."""
    return hub.count() >= MAX_LISTENERS


async def stream(pantry: str, disconnected) -> AsyncIterator[str]:
    """Server-sent events for one phone. `disconnected` is an async callable (Request.is_disconnected).
    Listens only while the response is being sent, so a phone that never reads leaves nothing behind."""
    loop = asyncio.get_running_loop()
    ends = loop.time() + STREAM_SECONDS
    try:
        queue = hub.subscribe(pantry)
    except Full:
        yield "event: busy\ndata: {}\n\n"
        return
    try:
        # retry: how long the phone's own reconnect waits; "ready" tells it the line is open.
        yield "retry: 5000\nevent: ready\ndata: {}\n\n"
        while True:
            left = ends - loop.time()
            if left <= 0:
                break
            if await disconnected():
                break
            try:
                message = await asyncio.wait_for(queue.get(), timeout=min(HEARTBEAT_SECONDS, left))
            except asyncio.TimeoutError:
                yield ": ping\n\n"
                continue
            yield "event: changed\ndata: " + json.dumps(message, separators=(",", ":")) + "\n\n"
    finally:
        hub.unsubscribe(pantry, queue)
