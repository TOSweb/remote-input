#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 the Remote Input contributors
# Installs the Remote Input server as a systemd user service.
set -euo pipefail
SRC="$(cd "$(dirname "$0")" && pwd)"
DEST="$HOME/.local/share/remote-input"

echo "==> Installing files to $DEST"
mkdir -p "$DEST"
cp "$SRC"/{server.py,input_device.py,protocol.py,authentication.py,discovery.py,control.py,desktop_app.py,bluetooth.py,mpris.py,requirements.txt} "$DEST"/
[ -f "$SRC/../README.md" ] && cp "$SRC/../README.md" "$DEST"/ || true

echo "==> Creating virtualenv"
# --system-site-packages: the desktop app uses the distro's GTK 4 / libadwaita bindings
python3 -m venv --system-site-packages "$DEST/venv"
"$DEST/venv/bin/pip" install --quiet --upgrade pip
"$DEST/venv/bin/pip" install --quiet -r "$DEST/requirements.txt"

echo "==> uinput permissions (needs sudo)"
echo uinput | sudo tee /etc/modules-load.d/remote-input.conf >/dev/null
sudo modprobe uinput
sudo cp "$SRC/99-remote-input-uinput.rules" /etc/udev/rules.d/
sudo udevadm control --reload-rules
sudo udevadm trigger --name-match=uinput
if ! id -nG "$USER" | grep -qw input; then
  sudo usermod -aG input "$USER"
  NEED_RELOGIN=1
fi

echo "==> Desktop app"
for px in 48 128 256 512; do
  install -Dm644 "$SRC/icons/$px/remote-input.png" "$HOME/.local/share/icons/hicolor/${px}x${px}/apps/remote-input.png"
done
gtk-update-icon-cache -q "$HOME/.local/share/icons/hicolor" 2>/dev/null || true
mkdir -p "$HOME/.local/share/applications"
sed -e "s|@VENV@|$DEST/venv|" -e "s|@DEST@|$DEST|" "$SRC/remote-input.desktop" \
  > "$HOME/.local/share/applications/remote-input.desktop"

echo "==> Bluetooth link fix (phones in keyboard/mouse mode stay out of power-saving)"
sudo install -m755 "$SRC/bt-link-active" /usr/lib/remote-input/bt-link-active 2>/dev/null || {
  sudo install -d /usr/lib/remote-input && sudo install -m755 "$SRC/bt-link-active" /usr/lib/remote-input/bt-link-active; }
sudo install -m644 "$SRC/remote-input-bt-active@.service" /etc/systemd/system/
sudo install -m644 "$SRC/72-remote-input-bt-active.rules" /etc/udev/rules.d/
sudo systemctl daemon-reload
sudo udevadm control --reload-rules

echo "==> systemd user service"
mkdir -p "$HOME/.config/systemd/user"
cp "$SRC/remote-input.service" "$HOME/.config/systemd/user/"
systemctl --user daemon-reload
systemctl --user enable remote-input.service

if command -v ufw >/dev/null && sudo ufw status | grep -q "Status: active"; then
  echo "==> ufw is active. After the server starts, allow its port (shown in the Remote Input window):"
  echo "    sudo ufw allow from 192.168.0.0/16 to any port <PORT> proto tcp"
fi

if [ "${NEED_RELOGIN:-0}" = 1 ]; then
  echo
  echo "You were added to the 'input' group. Log out and back in, then run:"
  echo "    systemctl --user start remote-input"
else
  systemctl --user restart remote-input.service
fi
echo
echo "Open 'Remote Input' from the app grid to see connected phones and pair new ones."
echo "Terminal pairing:  $DEST/venv/bin/python $DEST/server.py pair"
echo "Logs:              journalctl --user -u remote-input -f"
