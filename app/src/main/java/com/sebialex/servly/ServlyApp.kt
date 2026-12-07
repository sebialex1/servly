package com.sebialex.servly

import android.app.Application
import com.sebialex.servly.server.ServerController

class ServlyApp : Application() {
    lateinit var prefs: Prefs
    lateinit var controller: ServerController

    override fun onCreate() {
        super.onCreate()
        prefs = Prefs(this)
        controller = ServerController(this, prefs)
    }
}
