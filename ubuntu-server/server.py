#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 the Remote Input contributors
"""Remote Input companion server for Ubuntu.

    server.py serve [--port N] [--no-tls] [--dry-run]      run the server

Port: on first start a random free port is picked and saved to
~/.config/remote-input/config.json ({"port": N, "port_auto": true}). If that
port is taken later, a new free one is picked; phones re-find the computer by
mDNS. Write {"port": N} yourself to pin a port.
    server.py pair                                         open a 5-minute pairing window
    server.py devices                                      list paired phones
    server.py revoke <device-id>                           remove a paired phone

Connection lifecycle (one WebSocket per phone):

    1. Phone connects (wss://). Non-private source addresses are refused.
    2. First message within 10 s must be {"type":"auth","token":...} or
       {"type":"pair","pin":...,"name":...}. Anything else closes the socket.
    3. Input events are validated (protocol.py), rate limited and injected.
    4. On disconnect, every key/button this phone held is released.
"""

from __future__ import annotations

import argparse
import asyncio
import errno
import json
import logging
import os
import random
import signal
import socket
import sys
import time
import uuid
from dataclasses import dataclass, field
from http import HTTPStatus
from pathlib import Path

from authentication import DeviceStore, Pairing, config_dir, ssl_context, certificate_fingerprint, ensure_certificate
from discovery import Advertiser, is_trusted_address, lan_addresses
from input_device import InputSession, create_backend
import mpris
import protocol as p

log = logging.getLogger("remote-input")

PORT_RANGE = (20000, 32000)   # below Linux's ephemeral range (32768+), above common services
EXIT_PORT_IN_USE = 2       # systemd: RestartPreventExitStatus, so a clash doesn't loop
AUTH_TIMEOUT = 10
MAX_INVALID_MESSAGES = 20
CLOSE_AUTH_FAILED = 4001
CLOSE_PROTOCOL = 4002
CLOSE_RATE = 4003
CLOSE_KICKED = 4004      # disconnected from the desktop app: the phone must not auto-reconnect


@dataclass
class LiveSession:
    """A connected, authenticated phone (shown in the desktop app)."""
    ws: object
    device_id: str
    name: str
    address: str
    since: float = field(default_factory=time.time)
    events: int = 0
    id: str = field(default_factory=lambda: uuid.uuid4().hex[:8])

    def info(self) -> dict:
        return {"session_id": self.id, "device_id": self.device_id, "name": self.name,
                "address": self.address, "since": self.since, "events": self.events}


class RemoteInputServer:
    def __init__(self, backend, devices: DeviceStore, pairing: Pairing, unicode_fallback: bool = True):
        self.backend = backend
        self.devices = devices
        self.pairing = pairing
        self.unicode_fallback = unicode_fallback
        self.pair_limiter = p.TokenBucket(rate=0.5, burst=3)   # global: slows PIN guessing
        self.hostname = socket.gethostname()
        self.live: dict[str, LiveSession] = {}

    # -- used by the control socket (desktop app) ----------------------------
    async def kick(self, session_id: str, reason: str = "disconnected by the computer") -> bool:
        live = self.live.get(session_id)
        if not live:
            return False
        await live.ws.close(CLOSE_KICKED, reason)
        return True

    async def revoke(self, device_id: str) -> bool:
        ok = self.devices.revoke(device_id)
        for live in [s for s in self.live.values() if s.device_id == device_id]:
            await live.ws.close(CLOSE_AUTH_FAILED, "device was unpaired")
        return ok

    # -- HTTP upgrade hook: refuse anything that isn't on the local network --
    def process_request(self, connection, request):
        host = connection.remote_address[0] if connection.remote_address else ""
        if not is_trusted_address(host):
            log.warning("refused connection from untrusted address %s", host)
            return connection.respond(HTTPStatus.FORBIDDEN, "Forbidden\n")
        return None

    async def handler(self, ws) -> None:
        peer = ws.remote_address[0] if ws.remote_address else "?"
        device = await self._authenticate(ws, peer)
        if device is None:
            return
        log.info("%s (%s) connected from %s", device["name"], device["id"], peer)
        session = InputSession(self.backend, self.unicode_fallback)
        live = LiveSession(ws, device["id"], device["name"], peer)
        self.live[live.id] = live
        limiter = p.TokenBucket(rate=500, burst=1000)
        invalid = 0
        try:
            async for raw in ws:
                if isinstance(raw, bytes):
                    raw = raw.decode("utf-8", "replace")
                try:
                    event = p.parse_event(json.loads(raw))
                except (json.JSONDecodeError, p.ProtocolError) as exc:
                    invalid += 1
                    log.debug("invalid message from %s: %s", peer, exc)
                    if invalid > MAX_INVALID_MESSAGES:
                        await ws.close(CLOSE_PROTOCOL, "too many invalid messages")
                        break
                    continue
                live.events += 1
                cost = 1 + (len(event.value) / 20 if isinstance(event, p.Text) else 0)
                if not limiter.allow(cost):
                    # Moves and scrolls are safe to drop; key/button state changes
                    # are not (dropping a release could leave a key stuck), so
                    # those are always processed.
                    if isinstance(event, (p.Move, p.Scroll, p.Text, p.Click, p.Shortcut, p.Seek)):
                        continue
                await self._dispatch(ws, session, event)
        except Exception:  # noqa: BLE001 - connection errors end the session
            log.debug("connection error", exc_info=True)
        finally:
            self.live.pop(live.id, None)
            session.release_all()
            log.info("%s disconnected; released all keys", device["name"])

    async def _authenticate(self, ws, peer: str) -> dict | None:
        try:
            raw = await asyncio.wait_for(ws.recv(), AUTH_TIMEOUT)
            msg = json.loads(raw)
            if not isinstance(msg, dict):
                raise ValueError
        except (asyncio.TimeoutError, ValueError, TypeError):
            await ws.close(CLOSE_AUTH_FAILED, "authentication required")
            return None
        except Exception:  # noqa: BLE001
            return None

        if msg.get("type") == "auth":
            device = self.devices.verify(msg.get("token"))
            if device:
                await ws.send(json.dumps({"type": "auth_ok", "server": self.hostname}))
                return device
            log.warning("rejected invalid token from %s", peer)

        elif msg.get("type") == "pair":
            name = msg.get("name") if isinstance(msg.get("name"), str) else "Android"
            if not self.pair_limiter.allow():
                log.warning("pairing rate limit hit (%s)", peer)
            elif self.pairing.check(msg.get("pin")):
                device_id, token = self.devices.add(name)
                await ws.send(json.dumps({
                    "type": "paired", "token": token, "device_id": device_id,
                    "server": self.hostname,
                }))
                log.info("paired new device %r (%s) from %s", name, device_id, peer)
                return {"id": device_id, "name": name}
            else:
                log.warning("pairing failed from %s (wrong/expired PIN or pairing closed)", peer)

        await ws.send(json.dumps({"type": "auth_failed"}))
        await ws.close(CLOSE_AUTH_FAILED, "authentication failed")
        return None

    async def _dispatch(self, ws, s: InputSession, e) -> None:
        if isinstance(e, p.Move):
            s.move(e.dx, e.dy)
        elif isinstance(e, p.Button):
            s.press(e.button, e.pressed)
        elif isinstance(e, p.Click):
            s.click(e.button, e.count)
        elif isinstance(e, p.Scroll):
            s.scroll(e.dx, e.dy, e.hires)
        elif isinstance(e, p.Key):
            s.press(e.key, e.pressed)
        elif isinstance(e, p.Shortcut):
            s.tap_combo(e.keys)
        elif isinstance(e, p.Text):
            await s.type_text(e.value)
        elif isinstance(e, p.Seek):
            # Exact seek in the playing app via MPRIS; otherwise the arrow key most players use.
            loop = asyncio.get_running_loop()
            if not await loop.run_in_executor(None, mpris.seek, e.seconds):
                s.tap_combo(("KEY_RIGHT",) if e.seconds > 0 else ("KEY_LEFT",))
        elif isinstance(e, p.ReleaseAll):
            s.release_all()
        elif isinstance(e, p.Ping):
            await ws.send(json.dumps({"type": "pong", "id": e.id}))


# --------------------------------------------------------------------------
# CLI
# --------------------------------------------------------------------------

def _load_config() -> dict:
    try:
        cfg = json.loads((config_dir() / "config.json").read_text())
        return cfg if isinstance(cfg, dict) else {}
    except (FileNotFoundError, ValueError):
        return {}


def port_is_free(port: int, host: str = "0.0.0.0") -> bool:
    with socket.socket(socket.AF_INET, socket.SOCK_STREAM) as s:
        try:
            s.bind((host, port))
            return True
        except OSError:
            return False


def configured_port() -> int | None:
    port = _load_config().get("port")
    return port if isinstance(port, int) and 1024 <= port <= 65535 else None


def choose_port(host: str = "0.0.0.0") -> int:
    """The saved port if usable; otherwise a random free one, which is saved.

    A port the user wrote themselves (no "port_auto") is never changed.
    """
    cfg = _load_config()
    port = configured_port()
    if port is not None and (not cfg.get("port_auto") or port_is_free(port, host)):
        return port
    rng = random.SystemRandom()
    for _ in range(200):
        candidate = rng.randint(*PORT_RANGE)
        if port_is_free(candidate, host):
            break
    else:
        raise SystemExit("couldn't find a free port")
    if port is not None:
        log.warning("port %d is now used by another program; switched to %d", port, candidate)
    cfg.update(port=candidate, port_auto=True)
    (config_dir() / "config.json").write_text(json.dumps(cfg, indent=2) + "\n")
    return candidate


def _runtime_file() -> Path:
    return config_dir() / "server.json"


async def serve(args) -> None:
    from websockets.asyncio.server import serve as ws_serve

    if args.port is None:
        args.port = choose_port(args.host)
    backend = create_backend(args.dry_run)
    server = RemoteInputServer(backend, DeviceStore(), Pairing(), not args.no_unicode)

    ssl_ctx, fingerprint = (None, None) if args.no_tls else ssl_context()
    if args.no_tls:
        log.warning("TLS disabled: traffic (including your token) is unencrypted")

    _runtime_file().write_text(json.dumps({
        "port": args.port, "tls": not args.no_tls, "fingerprint": fingerprint,
    }))

    advertiser = Advertiser(args.port, not args.no_tls, fingerprint)
    stop = asyncio.get_running_loop().create_future()
    for sig in (signal.SIGINT, signal.SIGTERM):
        asyncio.get_running_loop().add_signal_handler(sig, lambda: stop.done() or stop.set_result(None))

    try:
        ws_server = await ws_serve(
            server.handler, args.host, args.port,
            ssl=ssl_ctx,
            process_request=server.process_request,
            max_size=p.MAX_MESSAGE_BYTES,
            max_queue=64,
            ping_interval=10, ping_timeout=10,
            compression=None,
        )
    except OSError as exc:
        if exc.errno == errno.EADDRINUSE:
            log.error(
                "Port %d is already used by another program. Remove \"port\" from %s to "
                "let Remote Input pick a free one, then: systemctl --user restart remote-input",
                args.port, config_dir() / "config.json",
            )
            backend.close()
            sys.exit(EXIT_PORT_IN_USE)
        raise
    async with ws_server:
        log.info("listening on %s:%d (%s)", args.host, args.port, "wss" if ssl_ctx else "ws")
        if fingerprint:
            log.info("certificate SHA-256: %s", fingerprint)
        log.info("pair a phone from the Remote Input app, or run: remote-input pair")
        control = await start_control_socket(server, fingerprint, args.port)
        if not args.no_mdns:
            try:
                await advertiser.start()
            except Exception:  # noqa: BLE001 - discovery is optional
                log.exception("mDNS advertisement failed; manual connection still works")
        await stop
        control.close()
        await advertiser.stop()
    backend.close()


# --------------------------------------------------------------------------
# Control socket: local-only API for the desktop app
# --------------------------------------------------------------------------

def control_socket_path() -> Path:
    base = Path(os.environ.get("XDG_RUNTIME_DIR") or f"/tmp/remote-input-{os.getuid()}")
    d = base / "remote-input"
    d.mkdir(mode=0o700, parents=True, exist_ok=True)
    os.chmod(d, 0o700)
    return d / "control.sock"


async def start_control_socket(server: RemoteInputServer, fingerprint: str | None, port: int):
    """Newline-delimited JSON over a Unix socket only this user can open.

    {"cmd":"status"}                          -> connected + paired devices
    {"cmd":"disconnect","session_id":"..."}   -> close that phone's connection
    {"cmd":"revoke","device_id":"..."}        -> unpair (and disconnect) a phone
    """
    async def handle(reader: asyncio.StreamReader, writer: asyncio.StreamWriter) -> None:
        try:
            while line := await reader.readline():
                try:
                    req = json.loads(line)
                    cmd = req.get("cmd")
                    if cmd == "status":
                        resp = {
                            "ok": True, "server": server.hostname, "port": port,
                            "addresses": lan_addresses(), "fingerprint": fingerprint,
                            "connected": [s.info() for s in server.live.values()],
                            "paired": server.devices.list(),
                        }
                        for d in resp["paired"]:
                            d.pop("token_sha256", None)
                    elif cmd == "disconnect":
                        resp = {"ok": await server.kick(str(req.get("session_id")))}
                    elif cmd == "revoke":
                        resp = {"ok": await server.revoke(str(req.get("device_id")))}
                    else:
                        resp = {"ok": False, "error": "unknown command"}
                except (ValueError, AttributeError):
                    resp = {"ok": False, "error": "bad request"}
                writer.write((json.dumps(resp) + "\n").encode())
                await writer.drain()
        except ConnectionError:
            pass
        finally:
            writer.close()

    path = control_socket_path()
    path.unlink(missing_ok=True)
    old_umask = os.umask(0o177)          # socket file mode 0600
    try:
        srv = await asyncio.start_unix_server(handle, path=str(path))
    finally:
        os.umask(old_umask)
    log.info("control socket at %s", path)
    return srv


def cmd_pair(args) -> None:
    try:
        runtime = json.loads(_runtime_file().read_text())
    except FileNotFoundError:
        cert, _ = ensure_certificate()
        runtime = {"port": choose_port(), "tls": True, "fingerprint": certificate_fingerprint(cert)}
    pin = Pairing().open()
    hosts = lan_addresses()
    print(f"\n  Pairing PIN:  {pin[:3]} {pin[3:]}    (valid 5 minutes, single use)\n")
    print(f"  Computer:     {socket.gethostname()}")
    print(f"  Address:      {', '.join(hosts) or '?'}  port {runtime['port']}")
    if runtime.get("fingerprint"):
        fp = runtime["fingerprint"]
        print(f"  Certificate:  {':'.join(fp[i:i+4] for i in range(0, 16, 4))}…")
    uri = (
        f"remoteinput://pair?h={','.join(hosts)}&p={runtime['port']}&pin={pin}"
        f"&tls={1 if runtime['tls'] else 0}&n={socket.gethostname()}"
        + (f"&fp={runtime['fingerprint']}" if runtime.get("fingerprint") else "")
    )
    try:
        import qrcode
        qr = qrcode.QRCode(border=1)
        qr.add_data(uri)
        print("\n  Scan with the phone's camera (or in the app: Connect → Scan QR):\n")
        qr.print_ascii(invert=True)
    except ImportError:
        print("\n  (pip install qrcode to show a scannable QR code here)")
    print()


def cmd_devices(_args) -> None:
    devices = DeviceStore().list()
    if not devices:
        print("No paired devices.")
    for d in devices:
        print(f"{d['id']}  {d['name']:<24} paired {d['paired_at']}  last seen {d['last_seen']}")


def cmd_revoke(args) -> None:
    import control
    try:   # via the running server, so an open connection is dropped too
        ok = control.request("revoke", device_id=args.device_id)["ok"]
    except control.ServerNotRunning:
        ok = DeviceStore().revoke(args.device_id)
    print("revoked" if ok else "no such device")
    sys.exit(0 if ok else 1)


def cmd_status(_args) -> None:
    import control
    try:
        st = control.request("status")
    except control.ServerNotRunning:
        print("server is not running")
        sys.exit(1)
    print(f"{st['server']}  port {st['port']}  ({', '.join(st['addresses'])})")
    if not st["connected"]:
        print("no phones connected")
    for c in st["connected"]:
        mins = int((time.time() - c["since"]) // 60)
        print(f"  {c['session_id']}  {c['name']:<24} {c['address']:<16} {mins} min")


def main() -> None:
    parser = argparse.ArgumentParser(description="Remote Input server for Ubuntu")
    parser.add_argument("-v", "--verbose", action="store_true")
    sub = parser.add_subparsers(dest="cmd")

    s = sub.add_parser("serve", help="run the server (default)")
    s.add_argument("--host", default="0.0.0.0", help="bind address (default all; non-LAN peers are refused anyway)")
    s.add_argument("--port", type=int, default=None, help="default: saved port, else a random free one")
    s.add_argument("--no-tls", action="store_true", help="plain ws:// (development only)")
    s.add_argument("--no-mdns", action="store_true", help="don't advertise via mDNS")
    s.add_argument("--no-unicode", action="store_true", help="skip Ctrl+Shift+U for non-ASCII text")
    s.add_argument("--dry-run", action="store_true", help="log events instead of injecting them")

    sub.add_parser("pair", help="open a 5-minute pairing window and show the PIN / QR code")
    sub.add_parser("devices", help="list paired devices")
    sub.add_parser("status", help="show connected phones")
    r = sub.add_parser("revoke", help="unpair a device")
    r.add_argument("device_id")

    args = parser.parse_args()
    logging.basicConfig(
        level=logging.DEBUG if args.verbose else logging.INFO,
        format="%(asctime)s %(levelname)s %(name)s: %(message)s",
    )
    logging.getLogger("websockets").setLevel(logging.WARNING)

    if args.cmd in (None, "serve"):
        if args.cmd is None:
            args = s.parse_args([])
        asyncio.run(serve(args))
    elif args.cmd == "pair":
        cmd_pair(args)
    elif args.cmd == "devices":
        cmd_devices(args)
    elif args.cmd == "revoke":
        cmd_revoke(args)
    elif args.cmd == "status":
        cmd_status(args)


if __name__ == "__main__":
    main()
