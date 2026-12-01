# Building Remote Input

## Rebuild everything

```bash
cd ~/personal-project
./build.sh
```

This runs the tests, then writes:

- `dist/remote-input_<version>_all.deb`: the Ubuntu package
- `dist/remote-input.apk`: the signed Android release
- `dist/INSTALL.md`: the installation guide

## Rebuild only one

```bash
./build.sh deb      # Ubuntu package only (a few seconds)
./build.sh apk      # Android APK only (1–3 minutes)
```

## New version

Bump the number in `VERSION` (or pass it inline). apt only upgrades to a higher version number.

```bash
echo 1.0.4 > VERSION && ./build.sh
# or
VERSION=1.0.4 ./build.sh
```

## Install what you built

```bash
sudo apt install ./dist/remote-input_$(cat VERSION)_all.deb
systemctl --user restart remote-input           # pick up the new server
pkill -f desktop_app.py                         # close the old window, then reopen "Remote Input"

~/Android/Sdk/platform-tools/adb install -r dist/remote-input.apk    # phone on USB, or copy the APK over
```

## Requirements (already on this machine)

| For | Needs |
|---|---|
| `.deb` | `python3`, `dpkg-deb`. Tests also need `python3-pytest` (skipped if missing) |
| APK | JDK 21 at `~/Android/jdk`, Android SDK at `~/Android/Sdk` (Gradle downloads the rest) |

If they live elsewhere, set `JAVA_HOME` / `ANDROID_HOME` first.

## Signing key

The APK is signed with `android/keystore/release.jks` (password in `android/keystore/keystore.properties`). **Back up that folder.** Android only installs updates signed with the same key; without it, phones must uninstall the app before installing a new build.

## Without the build script

```bash
(cd ubuntu-server && python3 -m pytest -q tests && VERSION=1.0.3 packaging/build-deb.sh)
(cd android && JAVA_HOME=~/Android/jdk ./gradlew assembleRelease)   # -> android/app/build/outputs/apk/release/app-release.apk
```
