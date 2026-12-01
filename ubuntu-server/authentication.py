# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 the Remote Input contributors
"""Pairing, device tokens and TLS certificate management.

State lives in ``$XDG_CONFIG_HOME/remote-input`` (default ``~/.config/remote-input``),
directory mode 0700, files mode 0600:

* ``devices.json`` – paired phones. Only a SHA-256 hash of each token is
  stored, so a leaked file can't be replayed.
* ``pairing.json`` – the current one-time PIN and its expiry. Written by
  ``server.py pair``; read by the running server. No PIN file = pairing closed.
* ``cert.pem`` / ``key.pem`` – self-signed TLS certificate. The phone pins its
  SHA-256 fingerprint (delivered by QR code, or trust-on-first-pair).
"""

from __future__ import annotations

import hashlib
import hmac
import json
import os
import secrets
import ssl
import subprocess
import time
import uuid
from pathlib import Path

PIN_TTL_SECONDS = 300
MAX_PIN_ATTEMPTS = 5


def config_dir() -> Path:
    base = Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config")
    path = base / "remote-input"
    path.mkdir(mode=0o700, parents=True, exist_ok=True)
    os.chmod(path, 0o700)
    return path


def _write_private(path: Path, data: str) -> None:
    tmp = path.with_suffix(path.suffix + ".tmp")
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    with os.fdopen(fd, "w") as f:
        f.write(data)
    os.replace(tmp, path)


def _hash(token: str) -> str:
    return hashlib.sha256(token.encode()).hexdigest()


class DeviceStore:
    def __init__(self, directory: Path | None = None) -> None:
        self.path = (directory or config_dir()) / "devices.json"

    def _load(self) -> list[dict]:
        try:
            return json.loads(self.path.read_text())["devices"]
        except FileNotFoundError:
            return []

    def _save(self, devices: list[dict]) -> None:
        _write_private(self.path, json.dumps({"devices": devices}, indent=2))

    def list(self) -> list[dict]:
        return self._load()

    def add(self, name: str) -> tuple[str, str]:
        """Register a new device; returns (device_id, plaintext token)."""
        token = secrets.token_urlsafe(32)
        device_id = uuid.uuid4().hex[:12]
        devices = self._load()
        devices.append({
            "id": device_id,
            "name": name[:64],
            "token_sha256": _hash(token),
            "paired_at": int(time.time()),
            "last_seen": None,
        })
        self._save(devices)
        return device_id, token

    def verify(self, token: object) -> dict | None:
        if not isinstance(token, str) or not 20 <= len(token) <= 128:
            return None
        digest = _hash(token)
        devices = self._load()
        match = None
        for d in devices:  # compare against every entry: constant work per lookup
            if hmac.compare_digest(d["token_sha256"], digest):
                match = d
        if match:
            match["last_seen"] = int(time.time())
            self._save(devices)
        return match

    def revoke(self, device_id: str) -> bool:
        devices = self._load()
        kept = [d for d in devices if d["id"] != device_id]
        if len(kept) == len(devices):
            return False
        self._save(kept)
        return True


class Pairing:
    """One-time PIN, opened by ``server.py pair`` and consumed on success."""

    def __init__(self, directory: Path | None = None) -> None:
        self.path = (directory or config_dir()) / "pairing.json"

    def open(self, ttl: int = PIN_TTL_SECONDS) -> str:
        pin = f"{secrets.randbelow(10**6):06d}"
        _write_private(self.path, json.dumps({
            "pin": pin, "expires": time.time() + ttl, "attempts": 0,
        }))
        return pin

    def close(self) -> None:
        self.path.unlink(missing_ok=True)

    def check(self, pin: object) -> bool:
        """Validate a PIN. Wrong guesses are counted; the PIN dies after 5."""
        try:
            state = json.loads(self.path.read_text())
        except (FileNotFoundError, json.JSONDecodeError):
            return False
        if time.time() > state["expires"] or state["attempts"] >= MAX_PIN_ATTEMPTS:
            self.close()
            return False
        if isinstance(pin, str) and hmac.compare_digest(pin, state["pin"]):
            self.close()   # single use
            return True
        state["attempts"] += 1
        if state["attempts"] >= MAX_PIN_ATTEMPTS:
            self.close()
        else:
            _write_private(self.path, json.dumps(state))
        return False


# --------------------------------------------------------------------------
# TLS
# --------------------------------------------------------------------------

def ensure_certificate(directory: Path | None = None) -> tuple[Path, Path]:
    directory = directory or config_dir()
    cert, key = directory / "cert.pem", directory / "key.pem"
    if not (cert.exists() and key.exists()):
        subprocess.run(
            [
                "openssl", "req", "-x509", "-newkey", "ec",
                "-pkeyopt", "ec_paramgen_curve:prime256v1",
                "-nodes", "-days", "3650", "-subj", "/CN=remote-input",
                "-keyout", str(key), "-out", str(cert),
            ],
            check=True, capture_output=True,
        )
        os.chmod(key, 0o600)
        os.chmod(cert, 0o644)
    return cert, key


def certificate_fingerprint(cert_path: Path) -> str:
    der = ssl.PEM_cert_to_DER_cert(cert_path.read_text())
    return hashlib.sha256(der).hexdigest()


def ssl_context(directory: Path | None = None) -> tuple[ssl.SSLContext, str]:
    cert, key = ensure_certificate(directory)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(cert, key)
    return ctx, certificate_fingerprint(cert)
