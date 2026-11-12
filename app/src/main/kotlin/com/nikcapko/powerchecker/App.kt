package com.nikcapko.powerchecker

// App.kt
class App : android.app.Application() {
    override fun onCreate() {
        super.onCreate()
        MonitorEngine.attach(this)
    }
}
