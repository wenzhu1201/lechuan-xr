package com.wenzhu.picotransferspatial

import android.content.Context
import java.io.File

/**
 * SharedPreferences 文件名统一用「lechuan」。
 *
 * 「传」读 chuán，不是 zhuàn；早先版本把拼音写成了 lezhuan / lezhuang。
 * 文件名一改，老版本存在里面的东西（发送台账、四类勾选、保存目录、
 * 自动上传目标、字号档位）就都读不到了，所以启动时先把旧 xml
 * 复制一份到新名字下再用。旧文件保留不删，要回滚还找得到。
 */
object Prefs {
    /** 发送台账 / 四类勾选 / 保存目录 / 自动上传目标 */
    const val AUTO = "lechuan_auto"

    /** 界面字号档位 */
    const val SCALE = "lechuan_ui_scale"

    private val RENAMES = arrayOf(
        "lezhuang_auto" to AUTO,
        "lezhuan_ui_scale" to SCALE,
    )

    /**
     * 只在启动最早期调用一次（早于任何 getSharedPreferences）。
     * 新文件已存在说明迁移过了，不再覆盖。
     */
    fun migrate(ctx: Context) {
        val dir = File(ctx.applicationInfo.dataDir, "shared_prefs")
        if (!dir.isDirectory) return
        for ((old, new) in RENAMES) {
            val src = File(dir, "$old.xml")
            val dst = File(dir, "$new.xml")
            if (src.isFile && !dst.exists()) {
                runCatching { src.copyTo(dst, overwrite = true) }
            }
        }
    }
}
