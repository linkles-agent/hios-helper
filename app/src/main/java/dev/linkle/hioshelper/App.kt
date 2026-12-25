package dev.linkle.hioshelper

import android.app.Application

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        History.init(this)
        Shell.init(this)
        Updater.schedule(this)
    }

    companion object {
        /** True while an activity is on screen (set by MainActivity). */
        @Volatile var visible = false
    }
}
