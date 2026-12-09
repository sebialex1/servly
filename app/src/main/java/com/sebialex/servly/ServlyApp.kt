package com.sebialex.servly

import android.app.Application
import com.sebialex.servly.server.ServerController

class ServlyApp : Application() {
    lateinit var prefs: Prefs
    lateinit var secure: SecureSettings
    lateinit var controller: ServerController

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        secure = SecureSettings(this)
        controller = ServerController(this, prefs, secure)
    }
}
