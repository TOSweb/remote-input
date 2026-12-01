# Remote Input

Turn an Android phone into a wireless touchpad and keyboard for Ubuntu.

- **Wi-Fi**: phone → WebSocket (TLS, pinned certificate) → Python server → Linux `uinput`
- **Bluetooth**: the phone becomes a standard Bluetooth HID keyboard + mouse; no server needed

```
android/          Kotlin + Jetpack Compose app (MVVM)
ubuntu-server/    Python server, desktop app, systemd unit, installer
```

## Install

Download `dist/remote-input_1.5.1_all.deb` and `dist/remote-input.apk`, then follow **[INSTALL.md](INSTALL.md)**. In short:

```bash
sudo apt install ./remote-input_1.5.1_all.deb     # Ubuntu
adb install -r remote-input.apk                   # or open the APK on the phone
```

Then open **Remote Input** on Ubuntu, click **Pair phone**, and scan the QR code with the app.

| | |
|---|---|
| **Remote Input** (app grid) | See connected phones, **Disconnect** them, **Forget** paired phones, **Pair phone** (PIN + QR) |
| `remote-input pair` / `status` / `devices` / `revoke <id>` (Wi-Fi) | The same from a terminal |
| `journalctl --user -u remote-input -f` | Logs |

A phone disconnected from the desktop app stays disconnected; it does not auto-reconnect. Forgetting a phone revokes its token, so it has to pair again.

## Build from source

```bash
ubuntu-server/packaging/build-deb.sh        # -> dist/remote-input_<version>_all.deb
cd android && ./gradlew assembleRelease     # -> app/build/outputs/apk/release/app-release.apk
```

For development without packaging, `ubuntu-server/install.sh` installs into a per-user virtualenv instead.

## Security model

- Pairing needs a 6-digit one-time PIN that only exists for 5 minutes after you click **Pair phone** (or run `remote-input pair`). It is locked after 5 wrong guesses, and attempts are rate-limited.
- Pairing issues a random 256-bit token. The server stores only its SHA-256 hash (`~/.config/remote-input/devices.json`, mode 0600). The phone keeps it encrypted with an Android Keystore key.
- Traffic uses TLS with a self-signed certificate. The phone pins its fingerprint: from the QR code, or trust-on-first-use when you type the PIN, after which the app shows the fingerprint for you to compare.
- Connections from non-private IP addresses are refused before the WebSocket handshake. `install.sh` limits the port to private ranges in ufw when ufw is active.
- Each event is checked against an explicit allowlist (no power or sleep keys) with size, range and rate limits. All keys and buttons a phone held are released when it disconnects.
- The desktop app talks to the server over a Unix socket in `$XDG_RUNTIME_DIR` that only you can open.

## Android

Kotlin 2.4, Jetpack Compose (BOM 2026.11), AGP 9.5, Gradle 9.9, OkHttp 5. minSdk 28 (needed for `BluetoothHidDevice`), targetSdk 37.
The release signing key is in `android/keystore/` (gitignored). **Back it up**: Android only installs updates signed with the same key.

**Wi-Fi:** scan the pairing QR with the phone camera or with Connect → Scan QR (or tap a computer found nearby and type the PIN).
**Bluetooth:** Connect → Pair a new computer, then on Ubuntu open Settings → Bluetooth and select the phone; the phone connects itself once paired. Some phone makers disable the HID device profile; the app says so if yours does.

| Gesture | Action |
|---|---|
| 1-finger move / tap | Cursor / left click (tap twice for double click) |
| Long press, then move | Drag |
| 2-finger tap / drag / pinch | Right click / scroll / zoom (Ctrl + wheel) |
| 3-finger tap / swipe | Middle click / configurable (default: workspaces, overview, desktop) |

Keyboard tab: type with the phone keyboard, sticky Ctrl/Alt/Shift/Super (tap twice to lock), navigation and F-keys, shortcuts (add your own in Settings). A physical keyboard attached to the phone is forwarded too. On the Slides tab the volume keys change slides (LibreOffice Impress keys: →/← next/previous, F5 start, Esc exit, B black screen).

## Notes and limits

- Text is typed as US-layout key presses. If Ubuntu uses another keyboard layout, some symbols come out differently. Other characters use GTK's Ctrl+Shift+U unicode entry, which works in GTK apps.
- Battery status isn't implemented.

## Tests

```bash
cd ubuntu-server && python -m pytest tests     # protocol, auth, TLS end-to-end, control socket
cd android && ./gradlew testDebugUnitTest      # gesture engine, HID reports, key tables
```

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

