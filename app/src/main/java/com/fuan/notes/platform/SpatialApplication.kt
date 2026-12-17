package com.fuan.notes.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.fuan.notes.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
