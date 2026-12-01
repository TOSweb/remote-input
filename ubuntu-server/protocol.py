# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 the Remote Input contributors
"""Input-event validation for the Remote Input WebSocket protocol.

Every message from the phone is a JSON object with a ``type`` field. Anything
not explicitly allowed here is rejected: unknown types, unknown keys, values
out of range, extra fields of the wrong type.

``parse_event`` turns a raw dict into a small immutable event object that
``server.py`` dispatches to the virtual input device.
"""

from __future__ import annotations

import time
from dataclasses import dataclass

MAX_MESSAGE_BYTES = 4096
MAX_TEXT_CHARS = 1000
MAX_MOVE = 2000          # px per message
MAX_SCROLL = 50          # notches per message
MAX_SCROLL_HIRES = 50 * 120
MAX_SHORTCUT_KEYS = 5
MAX_SEEK_SECONDS = 300


class ProtocolError(ValueError):
    pass


# --------------------------------------------------------------------------
# Allowlists
# --------------------------------------------------------------------------

BUTTONS = {
    "left": "BTN_LEFT",
    "right": "BTN_RIGHT",
    "middle": "BTN_MIDDLE",
    "back": "BTN_SIDE",
    "forward": "BTN_EXTRA",
}

_LETTERS = [f"KEY_{c}" for c in "ABCDEFGHIJKLMNOPQRSTUVWXYZ"]
_DIGITS = [f"KEY_{d}" for d in "0123456789"]
_FKEYS = [f"KEY_F{i}" for i in range(1, 25)]
_KEYPAD = [f"KEY_KP{d}" for d in "0123456789"] + [
    "KEY_KPENTER", "KEY_KPPLUS", "KEY_KPMINUS", "KEY_KPASTERISK",
    "KEY_KPSLASH", "KEY_KPDOT", "KEY_NUMLOCK",
]

# Deliberately excludes system keys such as KEY_POWER, KEY_SLEEP, KEY_WAKEUP,
# KEY_SUSPEND and KEY_REBOOT.
ALLOWED_KEYS = frozenset(
    _LETTERS + _DIGITS + _FKEYS + _KEYPAD + [
        # whitespace / editing
        "KEY_ENTER", "KEY_ESC", "KEY_TAB", "KEY_BACKSPACE", "KEY_SPACE",
        "KEY_DELETE", "KEY_INSERT",
        # punctuation (US layout)
        "KEY_MINUS", "KEY_EQUAL", "KEY_LEFTBRACE", "KEY_RIGHTBRACE",
        "KEY_BACKSLASH", "KEY_SEMICOLON", "KEY_APOSTROPHE", "KEY_GRAVE",
        "KEY_COMMA", "KEY_DOT", "KEY_SLASH", "KEY_102ND",
        # navigation
        "KEY_UP", "KEY_DOWN", "KEY_LEFT", "KEY_RIGHT",
        "KEY_HOME", "KEY_END", "KEY_PAGEUP", "KEY_PAGEDOWN",
        # modifiers / locks
        "KEY_LEFTCTRL", "KEY_RIGHTCTRL", "KEY_LEFTSHIFT", "KEY_RIGHTSHIFT",
        "KEY_LEFTALT", "KEY_RIGHTALT", "KEY_LEFTMETA", "KEY_RIGHTMETA",
        "KEY_CAPSLOCK", "KEY_SCROLLLOCK", "KEY_COMPOSE",
        # misc
        "KEY_SYSRQ", "KEY_PAUSE", "KEY_MENU",
        # media
        "KEY_PLAYPAUSE", "KEY_NEXTSONG", "KEY_PREVIOUSSONG", "KEY_STOPCD",
        "KEY_VOLUMEUP", "KEY_VOLUMEDOWN", "KEY_MUTE",
        "KEY_BRIGHTNESSUP", "KEY_BRIGHTNESSDOWN",
    ]
)

MODIFIER_KEYS = frozenset({
    "KEY_LEFTCTRL", "KEY_RIGHTCTRL", "KEY_LEFTSHIFT", "KEY_RIGHTSHIFT",
    "KEY_LEFTALT", "KEY_RIGHTALT", "KEY_LEFTMETA", "KEY_RIGHTMETA",
})

MEDIA_ACTIONS = {
    "play_pause": ("KEY_PLAYPAUSE",),
    "next": ("KEY_NEXTSONG",),
    "previous": ("KEY_PREVIOUSSONG",),
    "stop": ("KEY_STOPCD",),
    "volume_up": ("KEY_VOLUMEUP",),
    "volume_down": ("KEY_VOLUMEDOWN",),
    "mute": ("KEY_MUTE",),
}

# Key combinations for LibreOffice Impress; most also work in Google Slides,
# Evince/Okular presentation mode and PowerPoint Online.
PRESENTATION_ACTIONS = {
    "next": ("KEY_RIGHT",),
    "previous": ("KEY_LEFT",),
    "start": ("KEY_F5",),
    "start_current": ("KEY_LEFTSHIFT", "KEY_F5"),
    "exit": ("KEY_ESC",),
    "black": ("KEY_B",),
    "white": ("KEY_W",),
}


# --------------------------------------------------------------------------
# US-layout character map for "text" events
# --------------------------------------------------------------------------

def _build_char_map() -> dict[str, tuple[str, bool]]:
    m: dict[str, tuple[str, bool]] = {}
    for c in "abcdefghijklmnopqrstuvwxyz":
        m[c] = (f"KEY_{c.upper()}", False)
        m[c.upper()] = (f"KEY_{c.upper()}", True)
    for d in "0123456789":
        m[d] = (f"KEY_{d}", False)
    shifted_digits = ")!@#$%^&*("
    for i, c in enumerate(shifted_digits):
        m[c] = (f"KEY_{i}", True)
    pairs = [
        ("KEY_MINUS", "-", "_"), ("KEY_EQUAL", "=", "+"),
        ("KEY_LEFTBRACE", "[", "{"), ("KEY_RIGHTBRACE", "]", "}"),
        ("KEY_BACKSLASH", "\\", "|"), ("KEY_SEMICOLON", ";", ":"),
        ("KEY_APOSTROPHE", "'", '"'), ("KEY_GRAVE", "`", "~"),
        ("KEY_COMMA", ",", "<"), ("KEY_DOT", ".", ">"),
        ("KEY_SLASH", "/", "?"),
    ]
    for key, plain, shifted in pairs:
        m[plain] = (key, False)
        m[shifted] = (key, True)
    m[" "] = ("KEY_SPACE", False)
    m["\n"] = ("KEY_ENTER", False)
    m["\t"] = ("KEY_TAB", False)
    return m


CHAR_MAP = _build_char_map()


# --------------------------------------------------------------------------
# Event objects
# --------------------------------------------------------------------------

@dataclass(frozen=True)
class Move:
    dx: int
    dy: int


@dataclass(frozen=True)
class Button:
    button: str      # evdev name, e.g. BTN_LEFT
    pressed: bool


@dataclass(frozen=True)
class Click:
    button: str
    count: int


@dataclass(frozen=True)
class Scroll:
    dx: int
    dy: int
    hires: bool      # True: units are 1/120 of a wheel notch


@dataclass(frozen=True)
class Key:
    key: str
    pressed: bool


@dataclass(frozen=True)
class Shortcut:
    keys: tuple[str, ...]


@dataclass(frozen=True)
class Text:
    value: str


@dataclass(frozen=True)
class Seek:
    seconds: int     # negative = back


@dataclass(frozen=True)
class ReleaseAll:
    pass


@dataclass(frozen=True)
class Ping:
    id: int


# --------------------------------------------------------------------------
# Validation helpers
# --------------------------------------------------------------------------

def _int(msg: dict, field: str, limit: int, default: int | None = None) -> int:
    value = msg.get(field, default)
    if isinstance(value, bool) or not isinstance(value, int):
        raise ProtocolError(f"'{field}' must be an integer")
    if not -limit <= value <= limit:
        raise ProtocolError(f"'{field}' out of range")
    return value


def _bool(msg: dict, field: str, default: bool | None = None) -> bool:
    value = msg.get(field, default)
    if not isinstance(value, bool):
        raise ProtocolError(f"'{field}' must be a boolean")
    return value


def _str(msg: dict, field: str, max_len: int) -> str:
    value = msg.get(field)
    if not isinstance(value, str) or not value or len(value) > max_len:
        raise ProtocolError(f"'{field}' must be a non-empty string")
    return value


def _key(name: object) -> str:
    if not isinstance(name, str) or name not in ALLOWED_KEYS:
        raise ProtocolError(f"key not allowed: {name!r}")
    return name


def parse_event(msg: object):
    """Validate one decoded JSON message and return an event object."""
    if not isinstance(msg, dict):
        raise ProtocolError("message must be an object")
    kind = msg.get("type")

    if kind == "move":
        return Move(_int(msg, "dx", MAX_MOVE), _int(msg, "dy", MAX_MOVE))

    if kind == "button":
        name = msg.get("button")
        if name not in BUTTONS:
            raise ProtocolError(f"unknown button: {name!r}")
        return Button(BUTTONS[name], _bool(msg, "pressed"))

    if kind == "click":
        name = msg.get("button", "left")
        if name not in BUTTONS:
            raise ProtocolError(f"unknown button: {name!r}")
        count = _int(msg, "count", 3, default=1)
        if count < 1:
            raise ProtocolError("'count' must be 1-3")
        return Click(BUTTONS[name], count)

    if kind == "scroll":
        hires = _bool(msg, "hires", default=False)
        limit = MAX_SCROLL_HIRES if hires else MAX_SCROLL
        return Scroll(_int(msg, "dx", limit, 0), _int(msg, "dy", limit, 0), hires)

    if kind == "key":
        return Key(_key(msg.get("key")), _bool(msg, "pressed"))

    if kind == "shortcut":
        keys = msg.get("keys")
        if not isinstance(keys, list) or not 1 <= len(keys) <= MAX_SHORTCUT_KEYS:
            raise ProtocolError("'keys' must be a list of 1-5 keys")
        return Shortcut(tuple(_key(k) for k in keys))

    if kind == "text":
        value = msg.get("value")
        if not isinstance(value, str) or len(value) > MAX_TEXT_CHARS:
            raise ProtocolError("'value' must be a string of at most 1000 chars")
        return Text(value)

    if kind == "media":
        action = msg.get("action")
        if action not in MEDIA_ACTIONS:
            raise ProtocolError(f"unknown media action: {action!r}")
        return Shortcut(MEDIA_ACTIONS[action])

    if kind == "presentation":
        action = msg.get("action")
        if action not in PRESENTATION_ACTIONS:
            raise ProtocolError(f"unknown presentation action: {action!r}")
        return Shortcut(PRESENTATION_ACTIONS[action])

    if kind == "seek":
        seconds = _int(msg, "seconds", MAX_SEEK_SECONDS)
        if seconds == 0:
            raise ProtocolError("'seconds' must not be 0")
        return Seek(seconds)

    if kind == "release_all":
        return ReleaseAll()

    if kind == "ping":
        return Ping(_int(msg, "id", 2**31, default=0))

    raise ProtocolError(f"unknown message type: {kind!r}")


# --------------------------------------------------------------------------
# Rate limiting
# --------------------------------------------------------------------------

class TokenBucket:
    """Classic token bucket: ``rate`` tokens/second, holds at most ``burst``."""

    def __init__(self, rate: float, burst: float, clock=time.monotonic):
        self.rate = rate
        self.burst = burst
        self.tokens = burst
        self.clock = clock
        self.last = clock()

    def allow(self, cost: float = 1.0) -> bool:
        now = self.clock()
        self.tokens = min(self.burst, self.tokens + (now - self.last) * self.rate)
        self.last = now
        if self.tokens >= cost:
            self.tokens -= cost
            return True
        return False
