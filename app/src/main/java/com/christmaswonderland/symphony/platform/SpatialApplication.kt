package com.christmaswonderland.symphony.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.christmaswonderland.symphony.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
