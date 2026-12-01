// SPDX-License-Identifier: GPL-3.0-or-later
// Copyright (C) 2026 the Remote Input contributors

package com.onesolution.remoteinput.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.onesolution.remoteinput.model.AppSettings
import com.onesolution.remoteinput.model.ComputerProfile
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Paired computers, including their auth tokens. The whole list is encrypted
 * with AES-256-GCM under a non-exportable Android Keystore key, so tokens never
 * sit in plaintext on disk and cannot be restored onto another device.
 */
class ProfileStore(context: Context) {
    private val prefs = context.getSharedPreferences("profiles", Context.MODE_PRIVATE)
    private val _profiles = MutableStateFlow(load())
    val profiles: StateFlow<List<ComputerProfile>> = _profiles.asStateFlow()

    fun upsert(profile: ComputerProfile) = save(_profiles.value.filterNot { it.id == profile.id } + profile)
    fun remove(id: String) = save(_profiles.value.filterNot { it.id == id })
    fun get(id: String?) = _profiles.value.firstOrNull { it.id == id }

    private fun save(list: List<ComputerProfile>) {
        val sorted = list.sortedByDescending { it.lastUsed }
        val plain = JSONArray(sorted.map { it.toJson() }).toString().toByteArray()
        prefs.edit().putString(KEY_DATA, encrypt(plain)).apply()
        _profiles.value = sorted
    }

    private fun load(): List<ComputerProfile> {
        val blob = prefs.getString(KEY_DATA, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(String(decrypt(blob)))
            List(arr.length()) { ComputerProfile.fromJson(arr.getJSONObject(it)) }
        }.getOrElse { emptyList() }   // key lost (e.g. lock-screen reset): computers must be re-paired
    }

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    }

    private fun encrypt(plain: ByteArray): String {
        val cipher = Cipher.getInstance(TRANSFORM).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val out = cipher.iv + cipher.doFinal(plain)
        return Base64.encodeToString(out, Base64.NO_WRAP)
    }

    private fun decrypt(blob: String): ByteArray {
        val bytes = Base64.decode(blob, Base64.NO_WRAP)
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return cipher.doFinal(bytes, 12, bytes.size - 12)
    }

    private companion object {
        const val KEY_ALIAS = "remote_input_profiles"
        const val KEY_DATA = "data"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}

class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _settings = MutableStateFlow(
        prefs.getString("json", null)
            ?.let { runCatching { AppSettings.fromJson(JSONObject(it)) }.getOrNull() }
            ?: AppSettings()
    )
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(_settings.value)
        _settings.value = next
        prefs.edit().putString("json", next.toJson().toString()).apply()
    }
}
