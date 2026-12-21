package com.wenzhu.picotransferspatial.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.wenzhu.picotransferspatial.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        launch(::mainApp)
    }
}
