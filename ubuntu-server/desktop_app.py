#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 the Remote Input contributors
"""Remote Input desktop window: see which phones are connected (Wi-Fi and
Bluetooth), disconnect them, manage paired phones and pair new ones.

Wi-Fi: talks to the running server over its private control socket (control.py).
Bluetooth: talks to BlueZ directly (bluetooth.py); no server involved.
Needs GTK 4 + libadwaita (preinstalled on Ubuntu 22.04+).
"""

from __future__ import annotations

import json
import subprocess
import sys
import time
from pathlib import Path

import gi

gi.require_version("Gtk", "4.0")
gi.require_version("Adw", "1")
from gi.repository import Adw, Gio, GLib, Gtk  # noqa: E402

sys.path.insert(0, str(Path(__file__).resolve().parent))
import control  # noqa: E402
from authentication import Pairing  # noqa: E402
from bluetooth import BlueZ, BtDevice, PairingAgent, friendly_error  # noqa: E402

APP_ID = "com.onesolution.RemoteInput"
POLL_MS = 1500


def last_server_error() -> str | None:
    """Most recent error from the service log, so the window can say *why* it's down."""
    try:
        out = subprocess.run(
            ["journalctl", "--user", "-u", "remote-input.service", "-n", "40", "-o", "cat", "--no-pager"],
            capture_output=True, text=True, timeout=2,
        ).stdout.splitlines()
    except (OSError, subprocess.TimeoutExpired):
        return None
    # Only look at the latest run of the service.
    for i in range(len(out) - 1, -1, -1):
        if out[i].startswith("Started remote-input.service"):
            out = out[i:]
            break
    for line in reversed(out):
        if " ERROR " in line:
            return line.split(": ", 1)[-1]
        if line.startswith(("SystemExit", "PermissionError", "OSError", "FileNotFoundError")) or "Error:" in line:
            return line
    return None


def ago(ts: float | None) -> str:
    if not ts:
        return "never"
    s = max(0, int(time.time() - ts))
    if s < 60:
        return "just now"
    if s < 3600:
        return f"{s // 60} min ago"
    if s < 86400:
        return f"{s // 3600} h ago"
    return f"{s // 86400} d ago"


def duration(ts: float) -> str:
    s = max(0, int(time.time() - ts))
    if s < 60:
        return "under a minute"
    if s < 3600:
        return f"{s // 60} min"
    return f"{s // 3600} h {s % 3600 // 60} min"


class Window(Adw.ApplicationWindow):
    def __init__(self, app: Adw.Application):
        super().__init__(application=app, title="Remote Input", default_width=500, default_height=680)
        self.status: dict | None = None
        self.bt_adapter: tuple[str, bool] | None = None
        self.bt_devices: list[BtDevice] = []
        self._last_rendered = None
        self._pair_dialog: PairDialog | None = None
        try:
            self.bluez: BlueZ | None = BlueZ()
        except GLib.Error:
            self.bluez = None

        self.toasts = Adw.ToastOverlay()
        view = Adw.ToolbarView()
        header = Adw.HeaderBar()

        # "Pair phone" offers both ways
        menu = Gio.Menu()
        menu.append("Over Wi-Fi (QR code)", "win.pair-wifi")
        menu.append("Over Bluetooth", "win.pair-bt")
        pair = Gtk.MenuButton(label="Pair phone", menu_model=menu)
        pair.add_css_class("suggested-action")
        header.pack_end(pair)
        for name, handler in (("pair-wifi", self.open_pairing), ("pair-bt", self.open_bt_pairing)):
            action = Gio.SimpleAction.new(name, None)
            action.connect("activate", lambda *_a, h=handler: h())
            self.add_action(action)
        self.pair_wifi_action = self.lookup_action("pair-wifi")
        view.add_top_bar(header)

        # Wi-Fi server down: a slim banner, the rest of the window (Bluetooth) still works
        self.banner = Adw.Banner(button_label="Start server")
        self.banner.connect("button-clicked", self.on_start_server)
        view.add_top_bar(self.banner)

        page = Adw.PreferencesPage()
        self.wifi_group = Adw.PreferencesGroup(
            title="Wi-Fi",
            description="Paired phones. Forgetting one revokes its access.",
        )
        self.bt_group = Adw.PreferencesGroup(
            title="Bluetooth",
            description="No server needed: the phone acts as a normal Bluetooth keyboard and mouse.",
        )
        self.info_group = Adw.PreferencesGroup()
        self.info_label = Gtk.Label(css_classes=["dim-label", "caption"], wrap=True)
        self.info_group.add(self.info_label)
        for g in (self.wifi_group, self.bt_group, self.info_group):
            page.add(g)
        self._rows: dict[Adw.PreferencesGroup, list[Gtk.Widget]] = {self.wifi_group: [], self.bt_group: []}

        view.set_content(page)
        self.toasts.set_child(view)
        self.set_content(self.toasts)

        self.refresh()
        GLib.timeout_add(POLL_MS, self.refresh)

    # -- data ---------------------------------------------------------------

    def refresh(self) -> bool:
        try:
            self.status = control.request("status")
        except (control.ServerNotRunning, OSError, ValueError):
            self.status = None
        if self.bluez:
            self.bt_adapter = self.bluez.adapter()
            self.bt_devices = self.bluez.devices()
        self.render()
        if self._pair_dialog:
            self._pair_dialog.check_paired(self.status)
        return GLib.SOURCE_CONTINUE

    def bt_phones(self) -> list[BtDevice]:
        """Paired devices that are (or could be) a Remote Input phone."""
        return sorted(
            (d for d in self.bt_devices if d.paired and d.looks_like_phone),
            key=lambda d: (not d.connected, not d.has_hid, d.name.lower()),
        )

    def render(self) -> None:
        st = self.status
        self.pair_wifi_action.set_enabled(st is not None)
        self.banner.set_revealed(st is None)
        if st is None:
            self.banner.set_title(last_server_error() or "The Wi-Fi server isn't running.")

        phones = self.bt_phones()
        key = json.dumps([
            st and st["connected"], st and st["paired"], self.bt_adapter,
            [(d.path, d.name, d.connected, d.has_hid, d.blocked) for d in phones],
            int(time.time() // 60),
        ], sort_keys=True, default=str)
        if key == self._last_rendered:
            return
        self._last_rendered = key
        self._render_wifi(st)
        self._render_bluetooth(phones)
        self.info_label.set_label(
            f"{st['server']} · {', '.join(st['addresses']) or 'no LAN address'} · port {st['port']}" if st else ""
        )

    def _render_wifi(self, st: dict | None) -> None:
        self._clear(self.wifi_group)
        if st is None:
            self._add(self.wifi_group, Adw.ActionRow(title="Start the server to use Wi-Fi", css_classes=["dim-label"]))
            return
        sessions = {c["device_id"]: c for c in st["connected"]}
        if not st["paired"]:
            self._add(self.wifi_group, Adw.ActionRow(
                title="No phones yet", subtitle="Pair phone → Over Wi-Fi", css_classes=["dim-label"]))
        for d in sorted(st["paired"], key=lambda d: (d["id"] not in sessions, -(d.get("last_seen") or 0))):
            live = sessions.get(d["id"])
            subtitle = (f"Connected · {live['address']} · {duration(live['since'])}" if live
                        else f"Last used {ago(d.get('last_seen'))}")
            row = Adw.ActionRow(title=GLib.markup_escape_text(d["name"]), subtitle=subtitle)
            row.add_prefix(Gtk.Image(icon_name="network-wireless-symbolic"))
            if live:
                b = Gtk.Button(label="Disconnect", valign=Gtk.Align.CENTER)
                b.add_css_class("destructive-action")
                b.connect("clicked", self.on_disconnect, live)
                row.add_suffix(b)
            forget = Gtk.Button(icon_name="user-trash-symbolic", valign=Gtk.Align.CENTER, tooltip_text="Forget")
            forget.add_css_class("flat")
            forget.connect("clicked", self.on_forget, d)
            row.add_suffix(forget)
            self._add(self.wifi_group, row)

    def _render_bluetooth(self, phones: list[BtDevice]) -> None:
        self._clear(self.bt_group)
        if self.bluez is None or self.bt_adapter is None:
            self._add(self.bt_group, Adw.ActionRow(title="No Bluetooth adapter found", css_classes=["dim-label"]))
            return
        adapter_path, powered = self.bt_adapter
        if not powered:
            row = Adw.ActionRow(title="Bluetooth is off")
            on = Gtk.Button(label="Turn on", valign=Gtk.Align.CENTER)
            on.connect("clicked", lambda *_: self._bt_power_on(adapter_path))
            row.add_suffix(on)
            self._add(self.bt_group, row)
            return

        for d in phones:
            if d.blocked:
                subtitle, kind = "Disconnected. It can't reconnect until you allow it", "blocked"
            elif d.connected and d.has_hid:
                subtitle, kind = "Connected as keyboard and mouse", "ok"
            elif d.has_hid:
                subtitle, kind = "Ready. On the phone tap this computer under Bluetooth", "ready"
            else:
                subtitle, kind = "Paired as a phone, not as keyboard and mouse. Re-pair to fix", "repair"
            row = Adw.ActionRow(title=GLib.markup_escape_text(d.name), subtitle=subtitle)
            row.add_prefix(Gtk.Image(icon_name="bluetooth-active-symbolic" if kind == "ok" else "bluetooth-symbolic"))
            if kind == "ok":
                b = Gtk.Button(label="Disconnect", valign=Gtk.Align.CENTER)
                b.add_css_class("destructive-action")
                b.connect("clicked", lambda *_x, dev=d: self.on_bt_disconnect(dev))
                row.add_suffix(b)
            elif kind == "blocked":
                b = Gtk.Button(label="Allow", valign=Gtk.Align.CENTER)
                b.connect("clicked", lambda *_x, dev=d: self._bt_unblock(dev))
                row.add_suffix(b)
            elif kind == "repair":
                b = Gtk.Button(label="Re-pair", valign=Gtk.Align.CENTER)
                b.add_css_class("suggested-action")
                b.connect("clicked", lambda *_x, dev=d: self.on_bt_repair(dev))
                row.add_suffix(b)
            forget = Gtk.Button(icon_name="user-trash-symbolic", valign=Gtk.Align.CENTER, tooltip_text="Forget")
            forget.add_css_class("flat")
            forget.connect("clicked", lambda *_x, dev=d: self.on_bt_forget(dev))
            row.add_suffix(forget)
            self._add(self.bt_group, row)

        pair = Adw.ActionRow(title="Pair a phone over Bluetooth", activatable=True)
        pair.add_prefix(Gtk.Image(icon_name="list-add-symbolic"))
        pair.add_suffix(Gtk.Image(icon_name="go-next-symbolic"))
        pair.connect("activated", lambda *_: self.open_bt_pairing())
        self._add(self.bt_group, pair)

    def _clear(self, group: Adw.PreferencesGroup) -> None:
        for row in self._rows[group]:
            group.remove(row)
        self._rows[group] = []

    def _add(self, group: Adw.PreferencesGroup, row: Gtk.Widget) -> None:
        group.add(row)
        self._rows[group].append(row)

    def toast(self, text: str) -> None:
        self.toasts.add_toast(Adw.Toast(title=text, timeout=4))

    def _refresh_soon(self) -> None:
        self._last_rendered = None
        GLib.timeout_add(600, lambda: (self.refresh(), GLib.SOURCE_REMOVE)[1])

    # -- Wi-Fi actions --------------------------------------------------------

    def on_disconnect(self, _button, conn: dict) -> None:
        try:
            control.request("disconnect", session_id=conn["session_id"])
            self.toast(f"Disconnected {conn['name']}")
        except control.ServerNotRunning:
            pass
        self.refresh()

    def on_forget(self, _button, device: dict) -> None:
        def go():
            try:
                control.request("revoke", device_id=device["id"])
                self.toast(f"Forgot {device['name']}")
            except control.ServerNotRunning:
                pass
            self.refresh()
        self._confirm(f"Forget {device['name']}?",
                      "It will be disconnected and will need to pair again to control this computer.", "Forget", go)

    def on_start_server(self, *_args) -> None:
        # --no-block: never freeze the window waiting on systemd (e.g. mid auto-restart).
        result = subprocess.run(
            ["systemctl", "--user", "--no-block", "restart", "remote-input.service"],
            capture_output=True, text=True, timeout=5,
        )
        self.toast("Couldn't start the service. See: journalctl --user -u remote-input"
                   if result.returncode != 0 else "Starting server…")

    def open_pairing(self) -> None:
        if not self.status:
            self.toast("Start the server first")
            return
        self._pair_dialog = PairDialog(self.status, on_done=self.on_paired)
        self._pair_dialog.present(self)

    def on_paired(self, name: str | None) -> None:
        self._pair_dialog = None
        if name:
            self.toast(f"Paired {name}")

    # -- Bluetooth actions ----------------------------------------------------

    def open_bt_pairing(self) -> None:
        if not self.bluez or not self.bt_adapter:
            self.toast("No Bluetooth adapter found")
            return
        if not self.bt_adapter[1]:
            self._bt_power_on(self.bt_adapter[0])
        BluetoothPairDialog(self.bluez, self.bt_adapter[0], on_done=self._bt_paired).present(self)

    def _bt_paired(self, message: str | None) -> None:
        if message:
            self.toast(message)
        self._refresh_soon()

    def _bt_power_on(self, adapter_path: str) -> None:
        try:
            self.bluez.power_on(adapter_path)
        except GLib.Error as e:
            self.toast(friendly_error(e.message))
        self._refresh_soon()

    def on_bt_disconnect(self, dev: BtDevice) -> None:
        # Block it too: the phone app reconnects on its own, which would undo the disconnect.
        try:
            self.bluez.set_blocked(dev.path, True)
        except GLib.Error:
            pass
        self.bluez.disconnect(dev.path, lambda err: (self.toast(friendly_error(err) if err else f"Disconnected {dev.name}"),
                                                     self._refresh_soon()))

    def _bt_unblock(self, dev: BtDevice) -> None:
        try:
            self.bluez.set_blocked(dev.path, False)
            self.bluez.set_trusted(dev.path, True)
            self.toast(f"{dev.name} can connect again")
        except GLib.Error as e:
            self.toast(friendly_error(e.message))
        self._refresh_soon()

    def on_bt_forget(self, dev: BtDevice) -> None:
        def go():
            try:
                self.bluez.remove(self.bt_adapter[0], dev.path)
                self.toast(f"Forgot {dev.name}. Also forget this computer in the phone's Bluetooth settings")
            except GLib.Error as e:
                self.toast(friendly_error(e.message))
            self._refresh_soon()
        self._confirm(f"Forget {dev.name}?",
                      "Removes the Bluetooth pairing with this phone.", "Forget", go)

    def on_bt_repair(self, dev: BtDevice) -> None:
        def go():
            try:
                self.bluez.remove(self.bt_adapter[0], dev.path)
            except GLib.Error:
                pass
            self._refresh_soon()
            self.open_bt_pairing()
        self._confirm(
            f"Re-pair {dev.name}?",
            "This removes the current pairing, then pairs again as keyboard and mouse.\n\n"
            "On the phone first: Android Settings → Bluetooth → forget this computer. "
            "Then in Remote Input: Connect → Bluetooth → Pair a new computer.",
            "Re-pair", go,
        )

    def _confirm(self, heading: str, body: str, action: str, on_yes) -> None:
        dialog = Adw.AlertDialog(heading=heading, body=body)
        dialog.add_response("cancel", "Cancel")
        dialog.add_response("yes", action)
        dialog.set_response_appearance("yes", Adw.ResponseAppearance.DESTRUCTIVE)
        dialog.connect("response", lambda _d, r: on_yes() if r == "yes" else None)
        dialog.present(self)


class BluetoothPairDialog(Adw.Dialog):
    """Finds the phone, pairs, confirms the code, and checks it arrived as keyboard + mouse."""

    def __init__(self, bluez: BlueZ, adapter_path: str, on_done):
        super().__init__(title="Pair over Bluetooth", content_width=420, content_height=520)
        self.bluez = bluez
        self.adapter_path = adapter_path
        self.on_done = on_done
        self.result: str | None = None
        self.busy = False
        self._shown: dict[str, Adw.ActionRow] = {}

        steps = Gtk.Label(
            label="1. On the phone open Remote Input → Connect → Bluetooth → <b>Pair a new computer</b>.\n"
                  "2. Tap this computer in the phone's list, <i>or</i> choose the phone below.",
            use_markup=True, wrap=True, xalign=0,
        )
        self.list = Gtk.ListBox(selection_mode=Gtk.SelectionMode.NONE, css_classes=["boxed-list"])
        self.list.set_placeholder(Gtk.Label(label="Looking for phones…", css_classes=["dim-label"], margin_top=24, margin_bottom=24))
        self.status = Gtk.Label(wrap=True, xalign=0, css_classes=["dim-label"])

        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=16,
                      margin_top=12, margin_bottom=24, margin_start=24, margin_end=24)
        box.append(steps)
        box.append(self.list)
        box.append(self.status)
        scroller = Gtk.ScrolledWindow(child=box, vexpand=True, hscrollbar_policy=Gtk.PolicyType.NEVER)

        view = Adw.ToolbarView()
        header = Adw.HeaderBar()
        self.spinner = Adw.Spinner() if hasattr(Adw, "Spinner") else Gtk.Spinner(spinning=True)
        header.pack_start(self.spinner)
        view.add_top_bar(header)
        view.set_content(scroller)
        self.set_child(view)

        self.agent = PairingAgent(bluez, self._ask_code, self._agent_cancelled)
        self.known_paired = {d.path for d in bluez.devices() if d.paired}
        self.was_discoverable = bluez.discoverable(adapter_path)
        bluez.set_discoverable(adapter_path, True)        # so the phone can find us too
        try:
            self.agent.register()
            bluez.start_discovery(adapter_path)
        except GLib.Error as e:
            self.status.set_label(friendly_error(e.message))
        self._timer = GLib.timeout_add(1000, self._update)
        self._update()
        self.connect("closed", self._closed)

    def _update(self) -> bool:
        if self.busy:
            return GLib.SOURCE_CONTINUE
        devices = self.bluez.devices()
        # Pairing started from the phone: pick it up and carry on as if we started it.
        for d in devices:
            if d.paired and d.path not in self.known_paired:
                self.known_paired.add(d.path)
                self.busy = True
                self.list.set_sensitive(False)
                self._paired(d, None)
                return GLib.SOURCE_CONTINUE
        nearby = sorted(
            (d for d in devices if not d.paired and d.name and d.name != d.address.replace(":", "-")),
            key=lambda d: (not d.looks_like_phone, d.name.lower()),
        )
        for d in nearby:
            if d.path in self._shown:
                continue
            row = Adw.ActionRow(title=GLib.markup_escape_text(d.name), activatable=True,
                                subtitle="Phone" if d.looks_like_phone else "")
            row.add_prefix(Gtk.Image(icon_name="phone-symbolic" if d.looks_like_phone else "bluetooth-symbolic"))
            row.connect("activated", lambda _r, dev=d: self._pair(dev))
            self._shown[d.path] = row
            self.list.append(row)
        return GLib.SOURCE_CONTINUE

    def _pair(self, dev: BtDevice) -> None:
        if self.busy:
            return
        self.busy = True
        self.list.set_sensitive(False)
        self.bluez.stop_discovery(self.adapter_path)   # discovery slows pairing down
        self.status.set_label(f"Pairing with {dev.name}… confirm on the phone too.")
        self.known_paired.add(dev.path)
        self.bluez.pair(dev.path, lambda err: self._paired(dev, err))

    def _ask_code(self, name: str, code: str | None, reply) -> None:
        if code:
            dialog = Adw.AlertDialog(heading="Confirm pairing code",
                                     body=f"Does {name} show this code?\n\n{code[:3]} {code[3:]}")
        else:
            dialog = Adw.AlertDialog(heading=f"Pair with {name}?",
                                     body="Only accept if this is your phone.")
        dialog.add_response("no", "No")
        dialog.add_response("yes", "Yes, pair")
        dialog.set_response_appearance("yes", Adw.ResponseAppearance.SUGGESTED)
        dialog.connect("response", lambda _d, r: reply(r == "yes"))
        dialog.present(self)

    def _agent_cancelled(self) -> None:
        self.status.set_label("Pairing was cancelled.")

    def _paired(self, dev: BtDevice, err: str | None) -> None:
        if err and "AlreadyExists" not in err:
            self.busy = False
            self.list.set_sensitive(True)
            self.status.set_label(friendly_error(err))
            try:
                self.bluez.start_discovery(self.adapter_path)
            except GLib.Error:
                pass
            return
        try:
            self.bluez.set_trusted(dev.path, True)       # lets the phone reconnect by itself later
        except GLib.Error:
            pass
        self.status.set_label("Paired. Connecting as keyboard and mouse…")
        self._wait_for_hid(dev, tries=0)

    def _wait_for_hid(self, dev: BtDevice, tries: int) -> None:
        d = self.bluez.device(dev.path)
        if d and d.connected and d.has_hid:
            self._finish(f"{dev.name} is connected as keyboard and mouse")
            return
        if d and d.has_hid and tries in (3, 8):
            self.bluez.connect_hid(dev.path, lambda _err: None)
        if tries >= 15:
            if d and d.has_hid:
                self._finish(f"Paired {dev.name}. On the phone tap this computer under Bluetooth to connect")
            else:
                self.status.set_label(
                    "Paired, but the phone isn't offering keyboard and mouse. On the phone tap "
                    "Pair a new computer in Remote Input first, then forget the phone here and pair again."
                )
                self.busy = False
            return
        GLib.timeout_add(1000, lambda: (self._wait_for_hid(dev, tries + 1), GLib.SOURCE_REMOVE)[1])

    def _finish(self, message: str) -> None:
        self.result = message
        self.close()

    def _closed(self, *_):
        if self._timer:
            GLib.source_remove(self._timer)
            self._timer = None
        self.bluez.stop_discovery(self.adapter_path)
        if not self.was_discoverable:
            self.bluez.set_discoverable(self.adapter_path, False)
        self.agent.unregister()
        self.on_done(self.result)


class PairDialog(Adw.Dialog):
    """Shows a one-time PIN and the QR code the phone app scans."""

    def __init__(self, status: dict, on_done):
        super().__init__(title="Pair a phone", content_width=360)
        self.on_done = on_done
        self.known = {d["id"] for d in status["paired"]}
        self.pin = Pairing().open()
        self.expires = time.time() + 300

        tls = status.get("fingerprint") is not None
        uri = (
            f"remoteinput://pair?h={','.join(status['addresses'])}&p={status['port']}&pin={self.pin}"
            f"&tls={1 if tls else 0}&n={status['server']}"
            + (f"&fp={status['fingerprint']}" if tls else "")
        )

        box = Gtk.Box(orientation=Gtk.Orientation.VERTICAL, spacing=16,
                      margin_top=12, margin_bottom=24, margin_start=24, margin_end=24)
        qr = qr_widget(uri)
        if qr:
            box.append(qr)
            box.append(Gtk.Label(
                label="Scan with your phone's camera,\nor in the app: Connect → Scan QR",
                justify=Gtk.Justification.CENTER, css_classes=["dim-label"],
            ))
        pin_label = Gtk.Label(label=f"{self.pin[:3]} {self.pin[3:]}", selectable=True)
        pin_label.add_css_class("title-1")
        pin_label.add_css_class("monospace")
        box.append(pin_label)
        box.append(Gtk.Label(
            label=f"{', '.join(status['addresses']) or '?'}  ·  port {status['port']}",
            css_classes=["dim-label"], selectable=True,
        ))
        self.caption = Gtk.Label(css_classes=["dim-label", "caption"])
        box.append(self.caption)
        if tls:
            fp = status["fingerprint"]
            box.append(Gtk.Label(
                label="Certificate " + ":".join(fp[i:i + 4] for i in range(0, 16, 4)),
                css_classes=["dim-label", "caption", "monospace"],
            ))

        view = Adw.ToolbarView()
        view.add_top_bar(Adw.HeaderBar())
        view.set_content(box)
        self.set_child(view)
        self.connect("closed", self._closed)
        self._paired_name = None
        self._timer = GLib.timeout_add(1000, self._tick)
        self._tick()

    def _tick(self) -> bool:
        left = int(self.expires - time.time())
        if left <= 0:
            self.caption.set_label("PIN expired — close and try again")
            self._timer = None
            return GLib.SOURCE_REMOVE
        self.caption.set_label(f"Single use · expires in {left // 60}:{left % 60:02d}")
        return GLib.SOURCE_CONTINUE

    def check_paired(self, status: dict | None) -> None:
        if not status:
            return
        new = [d for d in status["paired"] if d["id"] not in self.known]
        if new:
            self._paired_name = new[0]["name"]
            self.close()

    def _closed(self, *_):
        if self._timer:
            GLib.source_remove(self._timer)
            self._timer = None
        if not self._paired_name:
            Pairing().close()      # don't leave an open pairing window behind
        self.on_done(self._paired_name)


def qr_widget(data: str) -> Gtk.Widget | None:
    """QR code as a plain RGB texture: no cairo / python3-gi-cairo needed."""
    try:
        import qrcode
    except ImportError:
        return None
    from gi.repository import Gdk
    qr = qrcode.QRCode(border=2, error_correction=qrcode.constants.ERROR_CORRECT_M)
    qr.add_data(data)
    qr.make(fit=True)
    matrix = qr.get_matrix()
    scale = max(1, 240 // len(matrix))          # whole pixels per module keeps edges sharp
    size = len(matrix) * scale
    rows = bytearray()
    for row in matrix:
        line = b"".join((b"\x00\x00\x00" if on else b"\xff\xff\xff") * scale for on in row)
        rows += line * scale
    texture = Gdk.MemoryTexture.new(size, size, Gdk.MemoryFormat.R8G8B8, GLib.Bytes.new(bytes(rows)), size * 3)
    picture = Gtk.Picture.new_for_paintable(texture)
    picture.set_can_shrink(False)
    picture.set_halign(Gtk.Align.CENTER)
    picture.set_size_request(size, size)
    picture.set_tooltip_text("Scan with the Remote Input app")
    return picture


class App(Adw.Application):
    def __init__(self):
        super().__init__(application_id=APP_ID)

    def do_startup(self):
        Adw.Application.do_startup(self)
        # Installed icon comes from the hicolor theme; when run from the source
        # tree, fall back to the bundled PNG.
        from gi.repository import Gdk
        theme = Gtk.IconTheme.get_for_display(Gdk.Display.get_default())
        theme.add_search_path(str(Path(__file__).resolve().parent / "icons" / "256"))
        Gtk.Window.set_default_icon_name("remote-input")

    def do_activate(self):
        (self.props.active_window or Window(self)).present()


if __name__ == "__main__":
    sys.exit(App().run(sys.argv))
