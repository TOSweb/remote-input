// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

plugins {
    id("com.android.application") version "9.5.3" apply false
    // AGP 9 compiles Kotlin itself; this plugin also pins the Kotlin version (2.4.21).
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
}
