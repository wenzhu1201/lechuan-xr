package com.wenzhu.picotransferspatial.platform

import android.app.Application
import com.pico.spatial.ui.foundation.dsl.launch
import com.wenzhu.picotransferspatial.Prefs
import com.wenzhu.picotransferspatial.mainApp

class SpatialApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        // 旧拼音的配置文件名迁到新名字，必须早于任何 getSharedPreferences
        Prefs.migrate(this)
        launch(::mainApp)
    }
}
