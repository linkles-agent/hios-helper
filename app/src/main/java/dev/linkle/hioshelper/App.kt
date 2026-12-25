package dev.linkle.hioshelper

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        History.init(this)
        Shell.init(this)
    }
}
