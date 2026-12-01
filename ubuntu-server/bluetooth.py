# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 the Remote Input contributors
"""BlueZ (Ubuntu's Bluetooth service) over D-Bus, for the desktop app.

In Bluetooth mode the phone is a standard Bluetooth keyboard + mouse (HID);
no Remote Input server is involved. This module lets the desktop app find the
phone, pair with it, check it really offers the keyboard/mouse (HID) service,
connect only that service, and disconnect or forget it.

Uses Gio's D-Bus client from the GTK bindings the app already needs, so no
extra packages.
"""

from __future__ import annotations

from dataclasses import dataclass, field
from typing import Callable

from gi.repository import Gio, GLib

BLUEZ = "org.bluez"
HID_UUID = "00001124-0000-1000-8000-00805f9b34fb"
AGENT_PATH = "/com/onesolution/RemoteInput/agent"

ADAPTER = "org.bluez.Adapter1"
DEVICE = "org.bluez.Device1"
PROPS = "org.freedesktop.DBus.Properties"


@dataclass
class BtDevice:
    path: str
    address: str
    name: str
    icon: str = ""
    paired: bool = False
    connected: bool = False
    trusted: bool = False
    blocked: bool = False
    uuids: list[str] = field(default_factory=list)

    @property
    def has_hid(self) -> bool:
        """The phone offers the keyboard/mouse service (only while the app's Bluetooth mode is on)."""
        return HID_UUID in (u.lower() for u in self.uuids)

    @property
    def looks_like_phone(self) -> bool:
        return self.icon.startswith("phone") or self.has_hid

    @classmethod
    def from_props(cls, path: str, p: dict) -> "BtDevice":
        return cls(
            path=path,
            address=p.get("Address", ""),
            name=p.get("Alias") or p.get("Name") or p.get("Address", "?"),
            icon=p.get("Icon", ""),
            paired=bool(p.get("Paired") or p.get("Bonded")),
            connected=bool(p.get("Connected")),
            trusted=bool(p.get("Trusted")),
            blocked=bool(p.get("Blocked")),
            uuids=list(p.get("UUIDs", [])),
        )


def friendly_error(message: str) -> str:
    m = message or ""
    if "AuthenticationCanceled" in m or "AuthenticationRejected" in m:
        return "Pairing was cancelled or the codes didn't match."
    if "AuthenticationFailed" in m or "AuthenticationTimeout" in m:
        return "Pairing failed. Make sure the phone is still visible (Pair a new computer) and try again."
    if "AlreadyExists" in m:
        return "Already paired."
    if "ConnectionAttemptFailed" in m or "Page Timeout" in m or "HostDown" in m:
        return "The phone didn't answer. Is Bluetooth on and the phone nearby?"
    if "NotReady" in m:
        return "Bluetooth is turned off."
    return m.split(":")[-1].strip() or "Bluetooth error"


class BlueZ:
    def __init__(self) -> None:
        self.bus = Gio.bus_get_sync(Gio.BusType.SYSTEM, None)

    # -- sync helpers (fast, local) -------------------------------------------

    def _call(self, path: str, iface: str, method: str, args: GLib.Variant | None = None, timeout: int = 3000):
        return self.bus.call_sync(BLUEZ, path, iface, method, args, None, Gio.DBusCallFlags.NONE, timeout, None)

    def _objects(self) -> dict:
        res = self._call("/", "org.freedesktop.DBus.ObjectManager", "GetManagedObjects")
        return res.unpack()[0]

    def adapter(self) -> tuple[str, bool] | None:
        """(adapter path, powered) or None when there's no Bluetooth adapter."""
        try:
            objs = self._objects()
        except GLib.Error:
            return None
        adapters = [(p, i[ADAPTER]) for p, i in objs.items() if ADAPTER in i]
        if not adapters:
            return None
        adapters.sort(key=lambda a: not a[1].get("Powered"))
        return adapters[0][0], bool(adapters[0][1].get("Powered"))

    def devices(self) -> list[BtDevice]:
        try:
            objs = self._objects()
        except GLib.Error:
            return []
        return [BtDevice.from_props(p, i[DEVICE]) for p, i in objs.items() if DEVICE in i]

    def device(self, path: str) -> BtDevice | None:
        return next((d for d in self.devices() if d.path == path), None)

    def _set(self, path: str, iface: str, prop: str, value: GLib.Variant) -> None:
        self._call(path, PROPS, "Set", GLib.Variant("(ssv)", (iface, prop, value)))

    def power_on(self, adapter_path: str) -> None:
        self._set(adapter_path, ADAPTER, "Powered", GLib.Variant("b", True))

    def set_trusted(self, path: str, value: bool = True) -> None:
        self._set(path, DEVICE, "Trusted", GLib.Variant("b", value))

    def set_blocked(self, path: str, value: bool) -> None:
        """Blocked devices can't connect: used so a disconnected phone doesn't jump straight back."""
        self._set(path, DEVICE, "Blocked", GLib.Variant("b", value))

    def start_discovery(self, adapter_path: str) -> None:
        try:   # Classic Bluetooth only: HID-device mode on Android is BR/EDR
            self._call(adapter_path, ADAPTER, "SetDiscoveryFilter",
                       GLib.Variant("(a{sv})", ({"Transport": GLib.Variant("s", "bredr")},)))
        except GLib.Error:
            pass
        try:
            self._call(adapter_path, ADAPTER, "StartDiscovery")
        except GLib.Error as e:
            if "InProgress" not in e.message:
                raise

    def stop_discovery(self, adapter_path: str) -> None:
        try:
            self._call(adapter_path, ADAPTER, "StopDiscovery")
        except GLib.Error:
            pass

    def discoverable(self, adapter_path: str) -> bool:
        try:
            res = self._call(adapter_path, PROPS, "Get", GLib.Variant("(ss)", (ADAPTER, "Discoverable")))
            return bool(res.unpack()[0])
        except GLib.Error:
            return False

    def set_discoverable(self, adapter_path: str, value: bool) -> None:
        """Lets the phone find this computer while the pairing dialog is open."""
        try:
            if value:
                self._set(adapter_path, ADAPTER, "DiscoverableTimeout", GLib.Variant("u", 300))
            self._set(adapter_path, ADAPTER, "Discoverable", GLib.Variant("b", value))
        except GLib.Error:
            pass

    def remove(self, adapter_path: str, device_path: str) -> None:
        self._call(adapter_path, ADAPTER, "RemoveDevice", GLib.Variant("(o)", (device_path,)))

    # -- async (can take seconds) ---------------------------------------------

    def _call_async(self, path: str, iface: str, method: str, args, timeout: int,
                    done: Callable[[str | None], None]) -> None:
        def finish(bus, res, _data):
            try:
                bus.call_finish(res)
                done(None)
            except GLib.Error as e:
                done(e.message)
        self.bus.call(BLUEZ, path, iface, method, args, None, Gio.DBusCallFlags.NONE, timeout, None, finish, None)

    def pair(self, path: str, done: Callable[[str | None], None]) -> None:
        self._call_async(path, DEVICE, "Pair", None, 60_000, done)

    def connect_hid(self, path: str, done: Callable[[str | None], None]) -> None:
        """Connects only the keyboard/mouse service (not audio)."""
        self._call_async(path, DEVICE, "ConnectProfile", GLib.Variant("(s)", (HID_UUID,)), 20_000, done)

    def disconnect(self, path: str, done: Callable[[str | None], None]) -> None:
        self._call_async(path, DEVICE, "Disconnect", None, 10_000, done)


_AGENT_XML = """
<node>
  <interface name="org.bluez.Agent1">
    <method name="Release"/>
    <method name="RequestPinCode"><arg type="o" direction="in"/><arg type="s" direction="out"/></method>
    <method name="DisplayPinCode"><arg type="o" direction="in"/><arg type="s" direction="in"/></method>
    <method name="RequestPasskey"><arg type="o" direction="in"/><arg type="u" direction="out"/></method>
    <method name="DisplayPasskey"><arg type="o" direction="in"/><arg type="u" direction="in"/><arg type="q" direction="in"/></method>
    <method name="RequestConfirmation"><arg type="o" direction="in"/><arg type="u" direction="in"/></method>
    <method name="RequestAuthorization"><arg type="o" direction="in"/></method>
    <method name="AuthorizeService"><arg type="o" direction="in"/><arg type="s" direction="in"/></method>
    <method name="Cancel"/>
  </interface>
</node>
"""


class PairingAgent:
    """Answers BlueZ's pairing questions for pairings this app starts.

    Registered as the *default* agent only while the pairing dialog is open,
    so pairings started from the phone are answered too; released on close.

    ``confirm(device_name, code, reply)`` is called when the user must approve:
    ``code`` is the 6-digit code both screens show, or None for a pairing
    without a code. Call ``reply(True/False)``.
    """

    def __init__(self, bluez: BlueZ, confirm: Callable[[str, str, Callable[[bool], None]], None],
                 cancelled: Callable[[], None]):
        self.bluez = bluez
        self.confirm = confirm
        self.cancelled = cancelled
        self._reg_id = None

    def register(self) -> None:
        info = Gio.DBusNodeInfo.new_for_xml(_AGENT_XML).interfaces[0]
        self._reg_id = self.bluez.bus.register_object(AGENT_PATH, info, self._on_call, None, None)
        self.bluez._call("/org/bluez", "org.bluez.AgentManager1", "RegisterAgent",
                         GLib.Variant("(os)", (AGENT_PATH, "DisplayYesNo")))
        try:
            self.bluez._call("/org/bluez", "org.bluez.AgentManager1", "RequestDefaultAgent",
                             GLib.Variant("(o)", (AGENT_PATH,)))
        except GLib.Error:
            pass   # another default agent: our own Pair() calls still come to us

    def unregister(self) -> None:
        if self._reg_id is None:
            return
        try:
            self.bluez._call("/org/bluez", "org.bluez.AgentManager1", "UnregisterAgent",
                             GLib.Variant("(o)", (AGENT_PATH,)))
        except GLib.Error:
            pass
        self.bluez.bus.unregister_object(self._reg_id)
        self._reg_id = None

    def _name(self, path: str) -> str:
        d = self.bluez.device(path)
        return d.name if d else "the phone"

    def _on_call(self, _conn, _sender, _path, _iface, method, params, invocation) -> None:
        args = params.unpack()
        if method == "RequestConfirmation":
            device, passkey = args
            def reply(ok: bool) -> None:
                if ok:
                    invocation.return_value(None)
                else:
                    invocation.return_dbus_error("org.bluez.Error.Rejected", "Rejected by user")
            self.confirm(self._name(device), f"{passkey:06d}", reply)
        elif method == "RequestAuthorization":      # incoming pairing without a code: ask
            (device,) = args
            def allow(ok: bool) -> None:
                if ok:
                    invocation.return_value(None)
                else:
                    invocation.return_dbus_error("org.bluez.Error.Rejected", "Rejected by user")
            self.confirm(self._name(device), None, allow)
        elif method == "AuthorizeService":          # a paired device opening a service
            invocation.return_value(None)
        elif method == "RequestPinCode":            # legacy devices only; phones use codes above
            invocation.return_value(GLib.Variant("(s)", ("0000",)))
        elif method == "RequestPasskey":
            invocation.return_value(GLib.Variant("(u)", (0,)))
        elif method == "Cancel":
            self.cancelled()
            invocation.return_value(None)
        else:                                       # Release, Display*
            invocation.return_value(None)
