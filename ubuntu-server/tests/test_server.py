# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 the Remote Input contributors
"""Tests run without /dev/uinput (LoggingBackend). Run: python -m pytest tests"""

import asyncio
import json
import ssl
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import protocol as p  # noqa: E402
from authentication import DeviceStore, Pairing, ssl_context  # noqa: E402
from discovery import is_trusted_address  # noqa: E402
from input_device import InputSession, LoggingBackend  # noqa: E402
from server import CLOSE_AUTH_FAILED, RemoteInputServer  # noqa: E402


# -- protocol ---------------------------------------------------------------

def test_spec_examples_parse():
    assert p.parse_event({"type": "move", "dx": 12, "dy": 8}) == p.Move(12, 8)
    assert p.parse_event({"type": "button", "button": "left", "pressed": True}) == p.Button("BTN_LEFT", True)
    assert p.parse_event({"type": "scroll", "dx": 0, "dy": 5}) == p.Scroll(0, 5, False)
    assert p.parse_event({"type": "key", "key": "KEY_ENTER", "pressed": True}) == p.Key("KEY_ENTER", True)
    assert p.parse_event({"type": "shortcut", "keys": ["KEY_LEFTCTRL", "KEY_C"]}) == p.Shortcut(("KEY_LEFTCTRL", "KEY_C"))
    assert p.parse_event({"type": "media", "action": "play_pause"}) == p.Shortcut(("KEY_PLAYPAUSE",))
    assert p.parse_event({"type": "presentation", "action": "next"}) == p.Shortcut(("KEY_RIGHT",))


@pytest.mark.parametrize("msg", [
    {"type": "key", "key": "KEY_POWER", "pressed": True},       # not allowlisted
    {"type": "key", "key": "KEY_A", "pressed": 1},              # wrong type
    {"type": "move", "dx": 10**6, "dy": 0},                     # out of range
    {"type": "move", "dx": True, "dy": 0},                      # bool is not int
    {"type": "button", "button": "BTN_LEFT", "pressed": True},  # raw names not accepted
    {"type": "shortcut", "keys": ["KEY_A"] * 6},
    {"type": "text", "value": "x" * 1001},
    {"type": "exec", "cmd": "rm -rf /"},
    ["move"],
])
def test_rejects_invalid(msg):
    with pytest.raises(p.ProtocolError):
        p.parse_event(msg)


def test_token_bucket():
    now = [0.0]
    b = p.TokenBucket(rate=10, burst=2, clock=lambda: now[0])
    assert b.allow() and b.allow() and not b.allow()
    now[0] += 0.1
    assert b.allow()


def test_trusted_addresses():
    for ok in ["192.168.1.4", "10.0.0.2", "172.16.5.5", "127.0.0.1", "fe80::1", "::ffff:192.168.0.3"]:
        assert is_trusted_address(ok), ok
    for bad in ["8.8.8.8", "2001:4860::8888", "not-an-ip", ""]:
        assert not is_trusted_address(bad), bad


# -- input session ----------------------------------------------------------

def test_release_all_on_disconnect():
    be = LoggingBackend()
    s = InputSession(be)
    s.press("KEY_LEFTCTRL", True)
    s.press("BTN_LEFT", True)
    s.press("KEY_A", True)
    be.events.clear()
    s.release_all()
    released = [e[1] for e in be.events]
    assert set(released) == {"KEY_LEFTCTRL", "BTN_LEFT", "KEY_A"}
    assert released[-1] == "KEY_LEFTCTRL"        # modifiers released last
    assert all(e[2] is False for e in be.events)
    assert not s.held


def test_type_text_us_layout():
    be = LoggingBackend()
    asyncio.run(InputSession(be, unicode_fallback=False).type_text("Hi!"))
    assert be.events == [
        ("key", "KEY_LEFTSHIFT", True), ("key", "KEY_H", True),
        ("key", "KEY_H", False), ("key", "KEY_LEFTSHIFT", False),
        ("key", "KEY_I", True), ("key", "KEY_I", False),
        ("key", "KEY_LEFTSHIFT", True), ("key", "KEY_1", True),
        ("key", "KEY_1", False), ("key", "KEY_LEFTSHIFT", False),
    ]


def test_hires_scroll_accumulates_notches():
    be = LoggingBackend()
    s = InputSession(be)
    s.scroll(0, 60, hires=True)
    s.scroll(0, 60, hires=True)
    assert be.events[0] == ("rel", {"REL_WHEEL_HI_RES": 60})
    assert be.events[1] == ("rel", {"REL_WHEEL_HI_RES": 60, "REL_WHEEL": 1})


# -- pairing / tokens -------------------------------------------------------

def test_pairing_single_use_and_lockout(tmp_path):
    pairing = Pairing(tmp_path)
    assert not pairing.check("000000")          # closed
    pin = pairing.open()
    assert pairing.check(pin)
    assert not pairing.check(pin)               # single use
    pin = pairing.open()
    wrong = "%06d" % ((int(pin) + 1) % 10**6)
    for _ in range(5):
        assert not pairing.check(wrong)
    assert not pairing.check(pin)               # locked out after 5 failures


def test_device_tokens(tmp_path):
    store = DeviceStore(tmp_path)
    device_id, token = store.add("Pixel")
    assert store.verify(token)["id"] == device_id
    assert token not in (tmp_path / "devices.json").read_text()   # only hash stored
    assert (tmp_path / "devices.json").stat().st_mode & 0o077 == 0
    assert store.verify("x" * 43) is None
    assert store.revoke(device_id)
    assert store.verify(token) is None


# -- end to end over TLS ----------------------------------------------------

async def _e2e(tmp_path):
    from websockets.asyncio.client import connect
    from websockets.asyncio.server import serve
    from websockets.exceptions import ConnectionClosed

    backend = LoggingBackend()
    devices, pairing = DeviceStore(tmp_path), Pairing(tmp_path)
    srv = RemoteInputServer(backend, devices, pairing)
    server_ctx, fingerprint = ssl_context(tmp_path)
    client_ctx = ssl.create_default_context()
    client_ctx.check_hostname = False
    client_ctx.verify_mode = ssl.CERT_NONE   # the app pins the fingerprint instead

    async with serve(srv.handler, "127.0.0.1", 0, ssl=server_ctx,
                     process_request=srv.process_request, max_size=p.MAX_MESSAGE_BYTES) as server:
        port = server.sockets[0].getsockname()[1]
        url = f"wss://127.0.0.1:{port}"

        # unauthenticated input is refused
        async with connect(url, ssl=client_ctx) as ws:
            await ws.send(json.dumps({"type": "move", "dx": 1, "dy": 1}))
            assert json.loads(await ws.recv()) == {"type": "auth_failed"}
            with pytest.raises(ConnectionClosed) as exc:
                await ws.recv()
            assert exc.value.rcvd.code == CLOSE_AUTH_FAILED

        # pair with the PIN
        pin = pairing.open()
        async with connect(url, ssl=client_ctx) as ws:
            await ws.send(json.dumps({"type": "pair", "pin": pin, "name": "Test phone"}))
            reply = json.loads(await ws.recv())
            assert reply["type"] == "paired"
            token = reply["token"]

        # reconnect with token, send input, disconnect while holding keys
        backend.events.clear()
        async with connect(url, ssl=client_ctx) as ws:
            await ws.send(json.dumps({"type": "auth", "token": token}))
            assert json.loads(await ws.recv())["type"] == "auth_ok"
            for msg in [
                {"type": "move", "dx": 12, "dy": 8},
                {"type": "key", "key": "KEY_POWER", "pressed": True},   # ignored
                {"type": "key", "key": "KEY_LEFTCTRL", "pressed": True},
                {"type": "button", "button": "left", "pressed": True},
                {"type": "ping", "id": 7},
            ]:
                await ws.send(json.dumps(msg))
            assert json.loads(await ws.recv()) == {"type": "pong", "id": 7}
        await asyncio.sleep(0.1)

    assert ("rel", {"REL_X": 12, "REL_Y": 8}) in backend.events
    assert not any(e[1] == "KEY_POWER" for e in backend.events if e[0] == "key")
    assert backend.events[-2:] == [("key", "BTN_LEFT", False), ("key", "KEY_LEFTCTRL", False)]
    return fingerprint


def test_end_to_end(tmp_path):
    fp = asyncio.run(_e2e(tmp_path))
    assert len(fp) == 64


# -- control socket / desktop-app disconnect ---------------------------------

async def _control(tmp_path, monkeypatch):
    from websockets.asyncio.client import connect
    from websockets.asyncio.server import serve
    from websockets.exceptions import ConnectionClosed
    import control
    import server as server_mod

    monkeypatch.setenv("XDG_RUNTIME_DIR", str(tmp_path))
    backend = LoggingBackend()
    devices = DeviceStore(tmp_path)
    srv = RemoteInputServer(backend, devices, Pairing(tmp_path))
    device_id, token = devices.add("Pixel")
    ctl = await server_mod.start_control_socket(srv, "ab" * 32, 8765)
    assert (control.socket_path().stat().st_mode & 0o777) == 0o600

    async with serve(srv.handler, "127.0.0.1", 0) as ws_server:
        port = ws_server.sockets[0].getsockname()[1]
        async with connect(f"ws://127.0.0.1:{port}") as ws:
            await ws.send(json.dumps({"type": "auth", "token": token}))
            await ws.recv()
            await ws.send(json.dumps({"type": "key", "key": "KEY_LEFTSHIFT", "pressed": True}))
            await asyncio.sleep(0.05)

            st = await asyncio.to_thread(control.request, "status")
            assert [c["name"] for c in st["connected"]] == ["Pixel"]
            assert "token_sha256" not in st["paired"][0]

            sid = st["connected"][0]["session_id"]
            assert (await asyncio.to_thread(control.request, "disconnect", session_id=sid))["ok"]
            with pytest.raises(ConnectionClosed) as exc:
                await ws.recv()
            assert exc.value.rcvd.code == 4004
        await asyncio.sleep(0.05)
        assert ("key", "KEY_LEFTSHIFT", False) in backend.events      # released on kick
        st = await asyncio.to_thread(control.request, "status")
        assert st["connected"] == []

        assert (await asyncio.to_thread(control.request, "revoke", device_id=device_id))["ok"]
        assert devices.verify(token) is None
    ctl.close()


def test_control_socket_disconnect_and_revoke(tmp_path, monkeypatch):
    asyncio.run(_control(tmp_path, monkeypatch))


def test_uinput_backend_tolerates_missing_device_node(monkeypatch):
    """Regression: python-evdev 1.9 leaves UInput.device None when /dev/input/event* isn't readable."""
    import types
    from evdev import ecodes
    import input_device

    class FakeUInput:
        def __init__(self, events, name, **_):
            self.name, self.device, self.writes = name, None, []
        def write(self, *a): self.writes.append(a)
        def syn(self): pass
        def close(self): pass

    monkeypatch.setitem(sys.modules, "evdev", types.SimpleNamespace(UInput=FakeUInput, ecodes=ecodes))
    be = input_device.UInputBackend()
    be.key("KEY_A", True)
    be.rel({"REL_X": 3})
    assert be.keyboard.writes and be.mouse.writes


def test_random_port_is_free_saved_and_replaced_when_taken(tmp_path, monkeypatch):
    import socket as so
    import server as srv
    monkeypatch.setenv("XDG_CONFIG_HOME", str(tmp_path))
    first = srv.choose_port("127.0.0.1")
    assert srv.PORT_RANGE[0] <= first <= srv.PORT_RANGE[1]
    assert srv.choose_port("127.0.0.1") == first                    # stable across restarts

    with so.socket() as blocker:                                    # someone else grabs it
        blocker.bind(("127.0.0.1", first)); blocker.listen()
        second = srv.choose_port("127.0.0.1")
        assert second != first and srv.port_is_free(second, "127.0.0.1")

    cfg = tmp_path / "remote-input" / "config.json"
    cfg.write_text('{"port": %d}' % first)                          # user-pinned port is respected
    with so.socket() as blocker:
        blocker.bind(("127.0.0.1", first)); blocker.listen()
        assert srv.choose_port("127.0.0.1") == first


# -- media skip (seek) ---------------------------------------------------------

def test_seek_validation():
    assert p.parse_event({"type": "seek", "seconds": 10}) == p.Seek(10)
    assert p.parse_event({"type": "seek", "seconds": -5}) == p.Seek(-5)
    for bad in [0, 301, -301, "10", True, None]:
        with pytest.raises(p.ProtocolError):
            p.parse_event({"type": "seek", "seconds": bad})


def test_seek_falls_back_to_arrow_keys_without_a_player(monkeypatch):
    import mpris
    calls = []
    monkeypatch.setattr(mpris, "seek", lambda s: calls.append(s) or False)
    backend = LoggingBackend()
    srv = RemoteInputServer(backend, None, None)

    class FakeWs:
        async def send(self, _):
            pass

    async def run():
        session = InputSession(backend)
        await srv._dispatch(FakeWs(), session, p.Seek(10))
        await srv._dispatch(FakeWs(), session, p.Seek(-5))
    asyncio.run(run())
    assert calls == [10, -5]
    assert backend.events == [("key", "KEY_RIGHT", True), ("key", "KEY_RIGHT", False),
                              ("key", "KEY_LEFT", True), ("key", "KEY_LEFT", False)]
