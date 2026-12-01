# Remote Input — use your Android phone as a mouse, touchpad & keyboard for Ubuntu

**Remote Input turns your Android phone into a wireless mouse, multi-touch touchpad and keyboard for Ubuntu and other Linux desktops**, over **Wi-Fi** or **Bluetooth**. It also works as a **media remote** and a **presentation clicker**. It runs natively on **Wayland and X11**, is free and open source (**GPL-3.0**), and has no ads, accounts or cloud.

[![License: GPL v3](https://img.shields.io/badge/License-GPL%20v3%2B-blue.svg)](LICENSE)
[![Latest release](https://img.shields.io/github/v/release/TOSweb/remote-input?label=download&color=0b52c4)](../../releases/latest)
![Android 9+](https://img.shields.io/badge/Android-9%2B-3ddc84?logo=android&logoColor=white)
![Ubuntu 22.04+](https://img.shields.io/badge/Ubuntu-22.04%2B-e95420?logo=ubuntu&logoColor=white)
![Wayland & X11](https://img.shields.io/badge/Wayland%20%26%20X11-supported-555)

![Remote Input: Android phone as a mouse, touchpad and keyboard for Ubuntu](docs/social-preview.png)

## Download

| | |
|---|---|
| 🐧 **Ubuntu / Debian** | **[remote-input.deb](../../releases/latest/download/remote-input.deb)**, then `sudo apt install ./remote-input.deb` |
| 🤖 **Android phone** | **[remote-input.apk](../../releases/latest/download/remote-input.apk)**, then open it on the phone to install |

All versions and release notes are on the **[Releases page](../../releases)**.

### Get started in 3 steps

1. **Install the `.deb` on Ubuntu** and the **APK on your phone**.
2. **On Ubuntu**, open **Remote Input** from the app grid and click **Pair phone**.
3. **On the phone**, scan the QR code with the camera (or in the app: *Connect → Scan QR*). Done: your phone is now a touchpad and keyboard.

Want Bluetooth instead, with no server needed? See **[INSTALL.md](INSTALL.md)**.

## Features

**🖱️ Touchpad & mouse**
- Smooth pointer with acceleration and adjustable speed
- Tap to click, double tap to double-click, long press to drag
- Two-finger scroll (natural or classic), two-finger tap to right-click, pinch to zoom
- Three-finger swipes for workspaces, overview, show desktop and more (configurable)
- Left / middle / right buttons you can hold to drag

**⌨️ Keyboard**
- Type with your phone's keyboard (including voice typing and other languages via unicode entry)
- A real keyboard layout: Esc, Tab, Backspace, Enter, Space bar, inverted-T arrows, Home/End/PgUp/PgDn, F1–F12
- **Hold to repeat**, exactly like a physical key
- Sticky Ctrl / Alt / Shift / Super modifiers (tap twice to lock)
- A physical keyboard plugged into the phone is forwarded too

**⚡ Shortcut sets per app**
- One-tap Copy, Paste, Undo, Search, Show apps, Switch app…
- Create your own **shortcut sets for each app** you use (an editor, a design tool, an IDE) and switch between them in one tap

**🎵 Media remote:** play/pause, next/previous, volume, mute, and **skip back/forward 5 or 10 seconds** (exact seeking in Spotify, VLC, YouTube in Chrome/Firefox via MPRIS)

**📽️ Presentation clicker:** next/previous slide, start, black screen and exit for LibreOffice Impress and others. The **volume keys change slides**, with **haptic feedback** so you can feel each slide change.

**📡 Wi-Fi or Bluetooth**
- **Wi-Fi:** encrypted connection (TLS with a pinned certificate), automatic discovery, QR-code pairing, auto-reconnect
- **Bluetooth:** the phone becomes a standard Bluetooth keyboard + mouse (HID). **No server needed**, so it works with any computer

**🖥️ Ubuntu desktop app:** see which phones are connected, disconnect them, forget paired phones, and pair new ones over Wi-Fi (QR + PIN) or Bluetooth.

## How it works

```
Wi-Fi:      Android app ──WebSocket over TLS──▶ Remote Input server (Python) ──uinput──▶ Ubuntu
Bluetooth:  Android app ──Bluetooth HID──────────────────────────────────────────────────▶ Ubuntu
```

The Wi-Fi server creates a virtual keyboard and mouse through Linux **uinput**, so input works the same on **Wayland and X11**, in every app, including the login and lock screens of the session.

## Requirements

- **Phone:** Android 9 or newer (Bluetooth mode needs the phone maker to allow the Bluetooth HID device profile; most do)
- **Computer:** Ubuntu 22.04 or newer, or another Debian-based distribution with GNOME (the server itself runs on any Linux with Python 3 and uinput)

## FAQ

**Does it work on Wayland?**
Yes. Remote Input uses Linux uinput (a virtual input device), not X11 tricks, so it works on both Wayland and X11.

**Do I need to install anything on the computer?**
For Wi-Fi, yes: the small Remote Input server (the `.deb`). For **Bluetooth, no**: the phone acts as an ordinary Bluetooth keyboard and mouse.

**Is it safe to use on a shared network?**
Pairing needs a one-time PIN or QR code, traffic is encrypted with TLS, the server only accepts connections from your local network, and every input event is validated. See [Security model](#security-model).

**Can I use it to control presentations?**
Yes: the Slides tab is a presentation clicker for LibreOffice Impress, Google Slides, PDF viewers and more, and the phone's volume keys change slides.

**Is it free?**
Yes, free and open source under the GNU GPL v3 or later. No ads, no accounts, no tracking, no cloud: the phone talks directly to your computer.

**Bluetooth feels laggy on my phone.**
Some phones (seen on Samsung) flood the Bluetooth link with power-saving requests. The Ubuntu package fixes this automatically for phones; see [INSTALL.md](INSTALL.md).

## Documentation

- **[INSTALL.md](INSTALL.md):** installation, pairing (Wi-Fi and Bluetooth), firewall, troubleshooting
- **[BUILD.md](BUILD.md):** building the `.deb` and APK from source

---

## For developers

```
android/          Kotlin + Jetpack Compose app (MVVM): touchpad, keyboard, Wi-Fi + Bluetooth HID transports
ubuntu-server/    Python server (uinput), GTK 4 / libadwaita desktop app, systemd units, packaging
```

**Ubuntu server and desktop app.** Python 3, websockets, python-evdev (uinput), zeroconf (mDNS), MPRIS over D-Bus, GTK 4 + libadwaita. Terminal commands: `remote-input pair | status | devices | revoke <id>`; logs: `journalctl --user -u remote-input -f`.

**Android app.** Kotlin 2.4, Jetpack Compose, AGP 9.5, OkHttp 5, CameraX + ZXing (QR), `BluetoothHidDevice` (minSdk 28), targetSdk 37.

| Gesture | Action |
|---|---|
| 1-finger move / tap | Cursor / left click (tap twice for double click) |
| Long press, then move | Drag |
| 2-finger tap / drag / pinch | Right click / scroll / zoom (Ctrl + wheel) |
| 3-finger tap / swipe | Middle click / configurable |

### Security model

- Pairing needs a 6-digit one-time PIN that only exists for 5 minutes after you click **Pair phone** (or run `remote-input pair`). It is locked after 5 wrong guesses, and attempts are rate-limited.
- Pairing issues a random 256-bit token. The server stores only its SHA-256 hash (`~/.config/remote-input/devices.json`, mode 0600). The phone keeps it encrypted with an Android Keystore key.
- Traffic uses TLS with a self-signed certificate. The phone pins its fingerprint: from the QR code, or trust-on-first-use when you type the PIN, after which the app shows the fingerprint for you to compare.
- Connections from non-private IP addresses are refused before the WebSocket handshake.
- Each event is checked against an explicit allowlist (no power or sleep keys) with size, range and rate limits. All keys and buttons a phone held are released when it disconnects.
- The desktop app talks to the server over a Unix socket in `$XDG_RUNTIME_DIR` that only you can open.

### Build and test

```bash
./build.sh                                     # .deb + signed APK into dist/ (see BUILD.md)
cd ubuntu-server && python3 -m pytest tests    # protocol, auth, TLS end-to-end, control socket, seek
cd android && ./gradlew testDebugUnitTest      # gesture engine, HID reports, key tables, settings
```

### Known limits

- Text is typed as US-layout key presses. With another Ubuntu keyboard layout, some symbols come out differently. Other characters use GTK's Ctrl+Shift+U unicode entry, which works in GTK apps.

## Contributing

Issues and pull requests are welcome. Please keep the Android UI clean and minimal, and add tests for protocol or input changes.

## License

Remote Input is free software: you can redistribute it and/or modify it under the terms of the
**GNU General Public License, version 3 or (at your option) any later version**
([GPL-3.0-or-later](LICENSE)). It is distributed in the hope that it will be useful, but
WITHOUT ANY WARRANTY; see the [LICENSE](LICENSE) for details.

Every source file carries an `SPDX-License-Identifier: GPL-3.0-or-later` header.

### Third-party components

| Component | License |
|---|---|
| Ubuntu server: python-websockets, python-evdev, python-qrcode | BSD-3-Clause |
| Ubuntu server: python-zeroconf, PyGObject (GTK 4 / libadwaita bindings) | LGPL-2.1-or-later |
| Android app: Kotlin, AndroidX / Jetpack Compose, CameraX, OkHttp, ZXing | Apache-2.0 |

All are compatible with GPL-3.0-or-later. (Apache-2.0 is compatible with GPL **v3**, which is why
this project is licensed v3-or-later rather than v2.)
