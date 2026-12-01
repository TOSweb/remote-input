# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 the Remote Input contributors
"""Virtual mouse and keyboard backed by Linux uinput (via python-evdev).

Two separate uinput devices are created (one keyboard, one mouse) so libinput
classifies each one correctly on both Wayland and X11.

Each client connection gets an ``InputSession`` that remembers which keys and
buttons *it* is holding down, so everything can be released when that client
disconnects (no stuck Ctrl or stuck drag).
"""

from __future__ import annotations

import asyncio
import logging

from protocol import ALLOWED_KEYS, BUTTONS, CHAR_MAP, MODIFIER_KEYS

log = logging.getLogger("remote-input.device")

HIRES_PER_NOTCH = 120
TYPE_DELAY = 0.004      # seconds between characters when typing text


class _Backend:
    """Minimal interface the session needs from a device."""

    def key(self, name: str, pressed: bool) -> None: ...
    def rel(self, axes: dict[str, int]) -> None: ...
    def close(self) -> None: ...


class UInputBackend(_Backend):
    def __init__(self) -> None:
        from evdev import UInput, ecodes  # imported lazily so tests run without evdev

        self.ecodes = ecodes
        key_codes = sorted(ecodes.ecodes[name] for name in ALLOWED_KEYS)
        self.keyboard = UInput(
            {ecodes.EV_KEY: key_codes},
            name="Remote Input Keyboard",
            vendor=0x1209, product=0x7201, version=1,
        )
        btn_codes = sorted(ecodes.ecodes[name] for name in BUTTONS.values())
        rel_codes = [
            ecodes.REL_X, ecodes.REL_Y, ecodes.REL_WHEEL, ecodes.REL_HWHEEL,
            ecodes.REL_WHEEL_HI_RES, ecodes.REL_HWHEEL_HI_RES,
        ]
        self.mouse = UInput(
            {ecodes.EV_KEY: btn_codes, ecodes.EV_REL: rel_codes},
            name="Remote Input Mouse",
            vendor=0x1209, product=0x7202, version=1,
        )
        # Don't touch .device: python-evdev leaves it None when the new
        # /dev/input/event* node isn't readable, which is fine for writing.
        log.info("uinput devices created: %s, %s", self.keyboard.name, self.mouse.name)

    def key(self, name: str, pressed: bool) -> None:
        dev = self.mouse if name.startswith("BTN_") else self.keyboard
        dev.write(self.ecodes.EV_KEY, self.ecodes.ecodes[name], 1 if pressed else 0)
        dev.syn()

    def rel(self, axes: dict[str, int]) -> None:
        wrote = False
        for name, value in axes.items():
            if value:
                self.mouse.write(self.ecodes.EV_REL, self.ecodes.ecodes[name], value)
                wrote = True
        if wrote:
            self.mouse.syn()

    def close(self) -> None:
        self.keyboard.close()
        self.mouse.close()


class LoggingBackend(_Backend):
    """Dry-run backend: logs instead of injecting. Used for --dry-run and tests."""

    def __init__(self) -> None:
        self.events: list[tuple] = []

    def key(self, name: str, pressed: bool) -> None:
        self.events.append(("key", name, pressed))
        log.info("key %s %s", name, "down" if pressed else "up")

    def rel(self, axes: dict[str, int]) -> None:
        axes = {k: v for k, v in axes.items() if v}
        if axes:
            self.events.append(("rel", axes))
            log.debug("rel %s", axes)

    def close(self) -> None:
        pass


class InputSession:
    """Per-connection view of the shared devices that tracks held keys."""

    def __init__(self, backend: _Backend, unicode_fallback: bool = True) -> None:
        self.backend = backend
        self.unicode_fallback = unicode_fallback
        self.held: set[str] = set()
        self._hires_x = 0
        self._hires_y = 0

    # -- primitives ---------------------------------------------------------

    def press(self, name: str, pressed: bool) -> None:
        if pressed:
            self.held.add(name)
        else:
            self.held.discard(name)
        self.backend.key(name, pressed)

    def move(self, dx: int, dy: int) -> None:
        self.backend.rel({"REL_X": dx, "REL_Y": dy})

    def scroll(self, dx: int, dy: int, hires: bool) -> None:
        """Positive dy scrolls content up (like a wheel turned away from you)."""
        if not hires:
            self.backend.rel({
                "REL_WHEEL": dy, "REL_WHEEL_HI_RES": dy * HIRES_PER_NOTCH,
                "REL_HWHEEL": dx, "REL_HWHEEL_HI_RES": dx * HIRES_PER_NOTCH,
            })
            return
        # Hi-res: emit the fine-grained axis immediately and a legacy notch each
        # time 120 units have accumulated, as real hi-res mice do.
        self._hires_x += dx
        self._hires_y += dy
        notch_x = int(self._hires_x / HIRES_PER_NOTCH)
        notch_y = int(self._hires_y / HIRES_PER_NOTCH)
        self._hires_x -= notch_x * HIRES_PER_NOTCH
        self._hires_y -= notch_y * HIRES_PER_NOTCH
        self.backend.rel({
            "REL_WHEEL_HI_RES": dy, "REL_WHEEL": notch_y,
            "REL_HWHEEL_HI_RES": dx, "REL_HWHEEL": notch_x,
        })

    # -- composites ---------------------------------------------------------

    def click(self, button: str, count: int) -> None:
        for _ in range(count):
            self.backend.key(button, True)
            self.backend.key(button, False)

    def tap_combo(self, keys: tuple[str, ...]) -> None:
        """Press keys in order, release in reverse (Ctrl+Shift+T style)."""
        pressed = []
        try:
            for k in keys:
                if k not in self.held:
                    self.backend.key(k, True)
                    pressed.append(k)
        finally:
            for k in reversed(pressed):
                self.backend.key(k, False)

    async def type_text(self, text: str) -> None:
        held_shift = bool({"KEY_LEFTSHIFT", "KEY_RIGHTSHIFT"} & self.held)
        for ch in text:
            mapped = CHAR_MAP.get(ch)
            if mapped:
                key, shift = mapped
                combo = ("KEY_LEFTSHIFT", key) if shift and not held_shift else (key,)
                self.tap_combo(combo)
            elif self.unicode_fallback and ch.isprintable():
                await self._type_unicode(ch)
            else:
                log.debug("skipping untypeable character %r", ch)
            await asyncio.sleep(TYPE_DELAY)

    async def _type_unicode(self, ch: str) -> None:
        """GTK/IBus unicode entry: Ctrl+Shift+U, hex digits, space."""
        self.tap_combo(("KEY_LEFTCTRL", "KEY_LEFTSHIFT", "KEY_U"))
        await asyncio.sleep(TYPE_DELAY)
        for digit in f"{ord(ch):x}":
            self.tap_combo((CHAR_MAP[digit][0],))
        self.tap_combo(("KEY_SPACE",))

    def release_all(self) -> None:
        # Release non-modifiers first, then modifiers, so we never synthesise
        # an accidental shortcut on the way out.
        for name in sorted(self.held, key=lambda n: n in MODIFIER_KEYS):
            try:
                self.backend.key(name, False)
            except OSError:
                log.exception("failed to release %s", name)
        self.held.clear()
        self._hires_x = self._hires_y = 0


def create_backend(dry_run: bool) -> _Backend:
    if dry_run:
        log.warning("dry-run mode: input events are logged, not injected")
        return LoggingBackend()
    try:
        return UInputBackend()
    except PermissionError as exc:
        raise SystemExit(
            "Permission denied opening /dev/uinput.\n"
            "Run ./install.sh (installs a udev rule and adds you to the 'input' group),\n"
            "then log out and back in."
        ) from exc
    except FileNotFoundError as exc:
        raise SystemExit("/dev/uinput not found. Try: sudo modprobe uinput") from exc
