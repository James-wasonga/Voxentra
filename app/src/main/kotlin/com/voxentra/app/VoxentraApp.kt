package com.voxentra.app

import android.app.Application
import com.voxentra.core.interaction.ForegroundTracker
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class VoxentraApp : Application() {
    override fun onCreate() {
        super.onCreate()
        ForegroundTracker.install(this)
    }
}
