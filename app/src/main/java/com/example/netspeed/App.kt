package com.example.netspeed

import android.app.Application
import com.example.netspeed.core.notify.UpdateChecker
import com.example.netspeed.core.trial.Quota
import com.example.netspeed.core.trial.Trial
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class App : Application() {
    override fun onCreate() {
        super.onCreate()
        MainActivity.wrapLocale(this)   // sets the Persian digits/units flag before anything is drawn
        Quota.init(this)                // 500 MB dual-network trial counter (signed local copy)
        Trial.init(this)                // never "ready" before Bazaar's cloud was read in this run
        UpdateChecker.schedule(this)    // background check for a new version (every 12 h)
    }
}
