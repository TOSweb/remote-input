#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 the Remote Input contributors
# Builds dist/remote-input_<version>_all.deb from this directory.
set -euo pipefail
umask 022
VERSION="${VERSION:-1.0.0}"
HERE="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$HERE/../dist"
ROOT="$(mktemp -d)"
trap 'rm -rf "$ROOT"' EXIT
PKG="$ROOT/remote-input"

install -d "$PKG/DEBIAN" "$PKG/usr/lib/remote-input" "$PKG/usr/bin"
install -m644 "$HERE"/{server.py,input_device.py,protocol.py,authentication.py,discovery.py,control.py,desktop_app.py,bluetooth.py,mpris.py} \
  "$PKG/usr/lib/remote-input/"

cat > "$PKG/usr/bin/remote-input" <<'SH'
#!/bin/sh
exec /usr/bin/python3 /usr/lib/remote-input/server.py "$@"
SH
cat > "$PKG/usr/bin/remote-input-manager" <<'SH'
#!/bin/sh
exec /usr/bin/python3 /usr/lib/remote-input/desktop_app.py "$@"
SH
chmod 755 "$PKG/usr/bin/"*

# systemd user unit (started per desktop session)
install -d "$PKG/usr/lib/systemd/user"
sed -e 's|^ExecStart=.*|ExecStart=/usr/bin/remote-input serve|' \
    -e '/^Documentation=/d' "$HERE/remote-input.service" > "$PKG/usr/lib/systemd/user/remote-input.service"

# uinput access for the logged-in desktop user (no group change or relogin needed)
install -d "$PKG/usr/lib/udev/rules.d" "$PKG/usr/lib/modules-load.d"
cat > "$PKG/usr/lib/udev/rules.d/70-remote-input-uinput.rules" <<'RULES'
# Remote Input: let the active desktop session create virtual input devices.
KERNEL=="uinput", SUBSYSTEM=="misc", TAG+="uaccess", OPTIONS+="static_node=uinput"
RULES
echo uinput > "$PKG/usr/lib/modules-load.d/remote-input.conf"

# Bluetooth mode: keep a phone's keyboard/mouse link out of power-saving (see bt-link-active)
install -m755 "$HERE/bt-link-active" "$PKG/usr/lib/remote-input/bt-link-active"
install -Dm644 "$HERE/remote-input-bt-active@.service" "$PKG/usr/lib/systemd/system/remote-input-bt-active@.service"
install -m644 "$HERE/72-remote-input-bt-active.rules" "$PKG/usr/lib/udev/rules.d/72-remote-input-bt-active.rules"

# desktop launcher + icons
install -d "$PKG/usr/share/applications"
sed -e 's|^Exec=.*|Exec=remote-input-manager|' "$HERE/remote-input.desktop" \
  > "$PKG/usr/share/applications/com.onesolution.RemoteInput.desktop"
for px in 48 128 256 512; do
  install -Dm644 "$HERE/icons/$px/remote-input.png" "$PKG/usr/share/icons/hicolor/${px}x${px}/apps/remote-input.png"
done
install -Dm644 "$HERE/../README.md" "$PKG/usr/share/doc/remote-input/README.md"
install -Dm644 "$HERE/../INSTALL.md" "$PKG/usr/share/doc/remote-input/INSTALL.md"
install -Dm644 "$HERE/packaging/copyright" "$PKG/usr/share/doc/remote-input/copyright"

cat > "$PKG/DEBIAN/control" <<CTRL
Package: remote-input
Version: $VERSION
Architecture: all
Maintainer: OneSolution <noreply@onesolution.invalid>
Section: utils
Priority: optional
Depends: python3 (>= 3.10), python3-websockets (>= 13), python3-evdev, python3-zeroconf, python3-qrcode, python3-gi, gir1.2-gtk-4.0, gir1.2-adw-1 (>= 1.5), openssl, systemd, udev
Homepage: https://localhost/remote-input
Description: Use an Android phone as a mouse and keyboard
 Companion server for the Remote Input Android app. Receives touchpad,
 keyboard, media and presentation input over an authenticated, TLS-encrypted
 WebSocket on the local network and injects it through Linux uinput, so it
 works on both Wayland and X11. Includes a desktop app to see connected
 phones, disconnect them, and pair new ones with a PIN or QR code.
CTRL

cat > "$PKG/DEBIAN/postinst" <<'SH'
#!/bin/sh
set -e
if [ "$1" = configure ]; then
  modprobe uinput 2>/dev/null || true
  udevadm control --reload-rules 2>/dev/null || true
  udevadm trigger --name-match=uinput 2>/dev/null || true
  systemctl --global enable remote-input.service >/dev/null 2>&1 || true
  systemctl daemon-reload >/dev/null 2>&1 || true
  # Apply the Bluetooth link fix to a phone that is already connected
  for d in /sys/bus/hid/devices/0005:*; do
    [ -e "$d" ] || continue
    uniq=$(udevadm info --query=property --property=HID_UNIQ --value "$d" 2>/dev/null || true)
    [ -n "$uniq" ] && systemctl start --no-block "remote-input-bt-active@$uniq.service" >/dev/null 2>&1 || true
  done
  gtk-update-icon-cache -q /usr/share/icons/hicolor 2>/dev/null || true
fi
SH
cat > "$PKG/DEBIAN/prerm" <<'SH'
#!/bin/sh
set -e
if [ "$1" = remove ]; then
  systemctl --global disable remote-input.service >/dev/null 2>&1 || true
fi
SH
chmod 755 "$PKG/DEBIAN/postinst" "$PKG/DEBIAN/prerm"

mkdir -p "$OUT"
dpkg-deb --root-owner-group -Zxz --build "$PKG" "$OUT/remote-input_${VERSION}_all.deb" >/dev/null
echo "$OUT/remote-input_${VERSION}_all.deb"
