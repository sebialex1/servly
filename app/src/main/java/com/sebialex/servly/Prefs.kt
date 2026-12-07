package com.sebialex.servly

import android.content.Context
import java.security.SecureRandom

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("servly", Context.MODE_PRIVATE)

    var apiKey: String
        get() = sp.getString("apiKey", null) ?: newKey().also { sp.edit().putString("apiKey", it).apply() }
        set(value) = sp.edit().putString("apiKey", value).apply()

    var tunnel: Boolean
        get() = sp.getBoolean("tunnel", true)
        set(value) = sp.edit().putBoolean("tunnel", value).apply()

    var configured: Boolean
        get() = sp.getBoolean("configured", false)
        set(value) = sp.edit().putBoolean("configured", value).apply()

    val port: Int get() = 8420

    private fun newKey(): String {
        val bytes = ByteArray(24)
        SecureRandom().nextBytes(bytes)
        return buildString { bytes.forEach { append("%02x".format(it)) } }
    }
}
