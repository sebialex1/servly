package com.sebialex.servly

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.security.SecureRandom

/** APP_API_KEY, held by the Android Keystore through EncryptedSharedPreferences. */
class SecureSettings(context: Context) {
    private val prefs: SharedPreferences = EncryptedSharedPreferences.create(
        context,
        "servly_secure",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    val apiKey: String
        get() = prefs.getString("apiKey", null) ?: newKey().also { prefs.edit().putString("apiKey", it).apply() }

    private fun newKey(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return buildString { bytes.forEach { append("%02x".format(it)) } }
    }
}
