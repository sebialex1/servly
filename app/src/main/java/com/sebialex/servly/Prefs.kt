package com.sebialex.servly

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("servly", Context.MODE_PRIVATE)

    var tunnel: Boolean
        get() = sp.getBoolean("tunnel", true)
        set(value) = sp.edit().putBoolean("tunnel", value).apply()

    var configured: Boolean
        get() = sp.getBoolean("configured", false)
        set(value) = sp.edit().putBoolean("configured", value).apply()

    val port: Int get() = 8420
}
