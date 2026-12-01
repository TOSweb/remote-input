# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 the Remote Input contributors
"""Seek the active media player via MPRIS (the standard Linux media-player D-Bus API).

Works with any player that implements MPRIS seeking: Spotify, VLC, Rhythmbox,
Totem, and browsers (Firefox/Chrome expose YouTube etc.). Uses the GTK GObject
bindings (python3-gi) that the desktop app already depends on.
"""

from __future__ import annotations

import logging

log = logging.getLogger("remote-input.mpris")

_PREFIX = "org.mpris.MediaPlayer2."
_PATH = "/org/mpris/MediaPlayer2"
_PLAYER = "org.mpris.MediaPlayer2.Player"


def seek(seconds: int) -> bool:
    """Seeks the playing (else paused) player by ``seconds``. False if no player could seek."""
    try:
        from gi.repository import Gio, GLib
    except ImportError:
        log.debug("python3-gi not available; can't use MPRIS")
        return False
    try:
        bus = Gio.bus_get_sync(Gio.BusType.SESSION, None)
        names = bus.call_sync("org.freedesktop.DBus", "/org/freedesktop/DBus", "org.freedesktop.DBus",
                              "ListNames", None, None, Gio.DBusCallFlags.NONE, 1000, None).unpack()[0]
    except Exception:  # noqa: BLE001 - no session bus (e.g. headless): fall back to keys
        log.debug("no session bus for MPRIS", exc_info=True)
        return False

    def prop(name: str, key: str):
        try:
            res = bus.call_sync(name, _PATH, "org.freedesktop.DBus.Properties", "Get",
                                GLib.Variant("(ss)", (_PLAYER, key)), None, Gio.DBusCallFlags.NONE, 500, None)
            return res.unpack()[0]
        except Exception:  # noqa: BLE001
            return None

    rank = {"Playing": 0, "Paused": 1}
    players = sorted(
        ((rank.get(prop(n, "PlaybackStatus"), 9), n) for n in names if n.startswith(_PREFIX)),
    )
    for score, name in players:
        if score > 1 or not prop(name, "CanSeek"):
            continue
        try:
            bus.call_sync(name, _PATH, _PLAYER, "Seek", GLib.Variant("(x)", (seconds * 1_000_000,)),
                          None, Gio.DBusCallFlags.NONE, 1000, None)
            log.debug("seeked %s by %+d s", name, seconds)
            return True
        except Exception:  # noqa: BLE001
            log.debug("seek failed on %s", name, exc_info=True)
    return False
