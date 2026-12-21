package com.wenzhu.picotransferspatial

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlin.math.abs

/**
 * 界面整体缩放：同时放缩 dp 与 sp（改 LocalDensity）。
 *
 * 为什么是这个思路：窗口物理分辨率固定，字占多少像素由 density 决定。
 * 提高 density 后，同样 14sp 的字会占更多真实像素——眼镜里更清楚，
 * 投屏/录屏里也更清楚；同时能塞下的内容变少。所以做成用户可选档位。
 */
object UiScale {
    private const val PREF = "lezhuan_ui_scale"
    private const val KEY = "scale"

    /** 档位数值：小 / 标准 / 大 / 特大（数字越大，字占的真实像素越多，也就越清楚） */
    val steps = floatArrayOf(1.00f, 1.30f, 1.70f, 2.10f)
    val labels = arrayOf("小", "标准", "大", "特大")

    var value by mutableStateOf(1.30f)
        private set

    private var app: Context? = null

    fun init(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        val saved = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getFloat(KEY, 1.30f)
        // 老版本存的值可能不在现在的档位里，吸附到最近的档
        value = steps.minByOrNull { abs(it - saved) } ?: 1.30f
    }

    fun set(ctx: Context, v: Float) {
        value = v.coerceIn(steps.first(), steps.last())
        if (app == null) app = ctx.applicationContext
        app?.getSharedPreferences(PREF, Context.MODE_PRIVATE)?.edit()?.putFloat(KEY, value)?.apply()
    }

    fun index(): Int {
        val i = steps.indexOfFirst { abs(it - value) < 0.005f }
        return if (i < 0) 1 else i
    }
}
