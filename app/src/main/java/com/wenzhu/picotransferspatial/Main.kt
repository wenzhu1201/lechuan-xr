package com.wenzhu.picotransferspatial

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.pico.spatial.ui.design.PicoTheme
import com.pico.spatial.ui.foundation.dsl.DefaultWindowContainer
import com.pico.spatial.ui.foundation.dsl.SpatialAppScope
import com.wenzhu.picotransferspatial.content.HomePage

fun mainApp(scope: SpatialAppScope) =
    with(scope) {
        // 容器参数（含 worldscaletype = Fixed）统一在 AndroidManifest 里配置，
        // 这里只负责把界面按用户选的档位等比放大字号。
        DefaultWindowContainer {
            val ctx = LocalContext.current
            remember { UiScale.init(ctx) }

            val base = LocalDensity.current
            val s = UiScale.value
            CompositionLocalProvider(
                LocalDensity provides Density(base.density * s, base.fontScale * s)
            ) {
                PicoTheme {
                    HomePage()
                }
            }
        }
    }
