# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 the Remote Input contributors
"""Client for the server's local control socket (used by the desktop app and CLI)."""

from __future__ import annotations

import json
import os
import socket
from pathlib import Path


class ServerNotRunning(Exception):
    pass


def socket_path() -> Path:
    base = Path(os.environ.get("XDG_RUNTIME_DIR") or f"/tmp/remote-input-{os.getuid()}")
    return base / "remote-input" / "control.sock"


def request(cmd: str, **params) -> dict:
    try:
        with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as s:
            s.settimeout(1)
            s.connect(str(socket_path()))
            s.sendall((json.dumps({"cmd": cmd, **params}) + "\n").encode())
            buf = b""
            while not buf.endswith(b"\n"):
                chunk = s.recv(65536)
                if not chunk:
                    break
                buf += chunk
    except OSError as exc:   # missing/stale socket, refused, timeout
        raise ServerNotRunning() from exc
    return json.loads(buf)
