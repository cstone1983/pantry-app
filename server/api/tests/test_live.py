import asyncio
import threading

import pytest

from pantry import live


@pytest.fixture(autouse=True)
def fresh_hub(monkeypatch):
    live.hub.clear()
    monkeypatch.setattr(live, "HEARTBEAT_SECONDS", 0.05)
    monkeypatch.setattr(live, "STREAM_SECONDS", 0.4)
    yield
    live.hub.clear()


def never_disconnected():
    async def check():
        return False

    return check


def test_notice_reaches_phones_on_the_same_pantry_only():
    async def run():
        mine = live.hub.subscribe("house")
        other = live.hub.subscribe("u:jessy")
        live.hub.notify("house", 7, "phone1")
        assert mine.get_nowait() == {"seq": 7, "device": "phone1"}
        assert other.empty()

    asyncio.run(run())


def test_notice_from_another_thread_arrives():
    async def run():
        queue = live.hub.subscribe("house")
        worker = threading.Thread(target=live.hub.notify, args=("house", 3, "phone2"))
        worker.start()
        worker.join()
        got = await asyncio.wait_for(queue.get(), 1)
        assert got == {"seq": 3, "device": "phone2"}

    asyncio.run(run())


def test_a_full_queue_drops_notices_instead_of_failing(monkeypatch):
    monkeypatch.setattr(live, "QUEUE_SIZE", 2)

    async def run():
        queue = live.hub.subscribe("house")
        for n in range(5):
            live.hub.notify("house", n)
        assert queue.qsize() == 2

    asyncio.run(run())


def test_notify_with_nobody_listening_does_nothing():
    live.hub.notify("house", 1, "phone1")  # no loop bound yet: must not raise


def test_stream_says_ready_pings_passes_changes_and_ends():
    async def run():
        parts = []

        async def read():
            async for part in live.stream("house", never_disconnected()):
                parts.append(part)

        task = asyncio.create_task(read())
        await asyncio.sleep(0.12)
        live.hub.notify("house", 9, "phone1")
        await asyncio.wait_for(task, 2)
        return parts

    parts = asyncio.run(run())
    assert parts[0].startswith("retry: 5000\nevent: ready")
    assert ": ping\n\n" in parts
    assert 'event: changed\ndata: {"seq":9,"device":"phone1"}\n\n' in parts
    assert live.hub.count() == 0  # ended after STREAM_SECONDS and stopped listening


def test_stream_stops_when_the_phone_goes_away():
    async def gone():
        return True

    async def run():
        return [p async for p in live.stream("house", gone)]

    parts = asyncio.run(run())
    assert len(parts) == 1 and "ready" in parts[0]
    assert live.hub.count() == 0


def test_too_many_listeners(monkeypatch):
    monkeypatch.setattr(live, "MAX_LISTENERS", 1)

    async def run():
        live.hub.subscribe("house")
        assert live.busy()
        with pytest.raises(live.Full):
            live.hub.subscribe("house")

    asyncio.run(run())


def test_events_need_sign_in():
    from fastapi.testclient import TestClient

    from pantry import main

    with TestClient(main.app) as c:
        assert c.get("/sync/events").status_code == 401


def test_events_stream_over_http(api):
    with api.stream("GET", "/sync/events") as r:
        assert r.status_code == 200
        assert r.headers["content-type"].startswith("text/event-stream")
        body = "".join(r.iter_text())
    assert "event: ready" in body


def test_events_refused_when_full(api, monkeypatch):
    monkeypatch.setattr(live, "busy", lambda: True)
    assert api.get("/sync/events").status_code == 503


def test_a_push_that_changes_something_tells_listeners(api, monkeypatch):
    calls = []
    monkeypatch.setattr(live.hub, "notify", lambda pantry, seq=0, device="": calls.append((pantry, seq, device)))
    op = {"op": "1", "kind": "set", "table": "batches", "id": "b1", "fields": {"count": 1}}
    assert api.post("/sync/push", json={"device": "phone1", "ops": [op]}).status_code == 200
    assert calls == [("house", 1, "phone1")]
    # The same op again changes nothing, so nobody is told.
    api.post("/sync/push", json={"device": "phone1", "ops": [op]})
    assert len(calls) == 1
