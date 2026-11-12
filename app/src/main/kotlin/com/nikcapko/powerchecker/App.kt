package com.nikcapko.powerchecker

import android.app.Application

class App : Application() {

    override fun onCreate() {
        super.onCreate()
        Journal.init(this)
        MonitorEngine.attach(this)
        Diagnostics.logExitReasons(this)
        Journal.log("process start, roi=${MonitorEngine.settings.value.roi}")
    }
}