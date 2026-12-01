#!/usr/bin/env bash
# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 the Remote Input contributors
# Rebuilds both deliverables into dist/:
#   dist/remote-input_<VERSION>_all.deb   (Ubuntu)
#   dist/remote-input.apk                 (Android, signed release)
# Usage: ./build.sh [deb|apk|all]   (default: all)   VERSION=1.0.4 ./build.sh
set -euo pipefail
cd "$(dirname "$0")"
WHAT="${1:-all}"
VERSION="${VERSION:-$(cat VERSION)}"
export JAVA_HOME="${JAVA_HOME:-$HOME/Android/jdk}"
export ANDROID_HOME="${ANDROID_HOME:-$HOME/Android/Sdk}"
mkdir -p dist

if [[ "$WHAT" == all || "$WHAT" == deb ]]; then
  if python3 -c "import pytest, websockets, zeroconf" 2>/dev/null; then
    echo "==> Server tests"
    (cd ubuntu-server && python3 -m pytest -q tests)
  else
    echo "==> Skipping server tests (to enable: sudo apt install python3-pytest)"
  fi
  echo "==> .deb $VERSION"
  rm -f dist/remote-input_*_all.deb
  sed -i -E "s/remote-input_[0-9.]+_all\.deb/remote-input_${VERSION}_all.deb/g" INSTALL.md README.md
  VERSION="$VERSION" ubuntu-server/packaging/build-deb.sh
  # Stable name for "latest release" download links (README): .../releases/latest/download/remote-input.deb
  cp "dist/remote-input_${VERSION}_all.deb" dist/remote-input.deb
  cp INSTALL.md dist/
fi

if [[ "$WHAT" == all || "$WHAT" == apk ]]; then
  echo "==> Android tests + signed release APK"
  sed -i -E "s/versionName = \"[^\"]+\"/versionName = \"$VERSION\"/" android/app/build.gradle.kts
  (cd android && ./gradlew --no-daemon -q testDebugUnitTest assembleRelease)
  cp android/app/build/outputs/apk/release/app-release.apk dist/remote-input.apk
fi

echo; ls -la dist
