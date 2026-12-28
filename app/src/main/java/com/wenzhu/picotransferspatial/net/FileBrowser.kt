package com.wenzhu.picotransferspatial.net

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import java.io.File

/** 文件浏览器里的一行 */
data class Entry(
    val name: String,
    val path: String,
    val dir: Boolean,
    val size: Long,
    val time: Long,
    val ext: String,
    val thumb: ImageBitmap?
)

/**
 * 全盘文件浏览（需要「所有文件访问」权限 MANAGE_EXTERNAL_STORAGE）。
 * 有权限就能看到文档、apk、vrm/vroid 模型、录屏、截图等所有类型。
 */
object FileBrowser {

    private const val ROOT = "/storage/emulated/0"

    val path = mutableStateOf(ROOT)
    val entries = mutableStateListOf<Entry>()
    val granted = mutableStateOf(false)
    val loading = mutableStateOf(false)
    val error = mutableStateOf("")

    private var cur = ROOT

    /** 常用位置（名称 → 路径），点一下直接跳过去 */
    val shortcuts: List<Pair<String, String>> = listOf(
        "录屏" to "/storage/emulated/0/DCIM/ScreenRecording",
        "截图" to "/storage/emulated/0/DCIM/Screenshots",
        "图片" to "/storage/emulated/0/Pictures",
        "下载" to "/storage/emulated/0/Download",
        "文档" to "/storage/emulated/0/Documents",
        "根目录" to "/storage/emulated/0"
    )

    fun check(ctx: Context): Boolean {
        val ok = if (android.os.Build.VERSION.SDK_INT >= 30)
            Environment.isExternalStorageManager()
        else true
        granted.value = ok
        return ok
    }

    /** 跳到系统设置里打开「所有文件访问」 */
    fun openSettings(ctx: Context) {
        try {
            val i = Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION)
            i.data = Uri.parse("package:" + ctx.packageName)
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            ctx.startActivity(i)
        } catch (_: Exception) {
            try {
                val i = Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
            } catch (_: Exception) {
            }
        }
    }

    fun open(dir: String) {
        if (loading.value) return
        loading.value = true
        error.value = ""
        Thread {
            val d = File(dir)
            if (!d.exists() || !d.isDirectory) {
                error.value = "打不开：$dir"
                loading.value = false
                return@Thread
            }
            val list = try {
                d.listFiles()?.toList() ?: emptyList()
            } catch (e: Exception) {
                error.value = "读取失败：${e.message}"
                emptyList()
            }
            // 目录在前；文件按修改时间倒序（最新的在最上面）
            val sorted = list
                .filter { !it.name.startsWith(".") }
                .sortedWith(
                    compareBy<File> { !it.isDirectory }
                        .thenByDescending { if (it.isDirectory) 0L else it.lastModified() }
                        .thenBy { it.name.lowercase() }
                )
            val out = ArrayList<Entry>()
            var thumbs = 0
            var vthumbs = 0
            for (f in sorted.take(400)) {
                val ext = f.extension.lowercase()
                var thumb: ImageBitmap? = null
                if (!f.isDirectory) {
                    if (ext in IMG_EXTS && thumbs < 24) {
                        thumb = decodeThumb(f)
                        if (thumb != null) thumbs++
                    } else if (ext in VIDEO_EXTS && vthumbs < 8) {
                        thumb = videoThumb(f)
                        if (thumb != null) vthumbs++
                    }
                }
                out.add(
                    Entry(
                        name = f.name,
                        path = f.absolutePath,
                        dir = f.isDirectory,
                        size = if (f.isDirectory) 0L else f.length(),
                        time = f.lastModified(),
                        ext = ext,
                        thumb = thumb
                    )
                )
            }
            cur = dir
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                path.value = dir
                entries.clear()
                entries.addAll(out)
                loading.value = false
            }
        }.start()
    }

    /** 当前所在目录 */
    fun currentPath(): String = cur

    /** 重新读当前目录（文件操作后再刷新） */
    fun refresh() {
        loading.value = false
        open(cur)
    }

    fun up(): Boolean {
        val p = cur
        if (p == ROOT || p.length <= ROOT.length) return false
        val parent = File(p).parent ?: return false
        open(if (parent.length < ROOT.length) ROOT else parent)
        return true
    }

    private val IMG_EXTS = setOf("png", "jpg", "jpeg", "webp", "bmp", "heic", "heif")
    private val VIDEO_EXTS = setOf("mp4", "mov", "mkv", "avi", "webm")

    /** 录屏/视频的缩略图（取第一帧小图） */
    private fun videoThumb(f: File): ImageBitmap? = try {
        val bm = android.media.ThumbnailUtils.createVideoThumbnail(
            f.absolutePath,
            android.provider.MediaStore.Video.Thumbnails.MINI_KIND
        )
        bm?.asImageBitmap()
    } catch (_: Throwable) {
        null
    }

    private fun decodeThumb(f: File): ImageBitmap? = try {
        val opt = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, opt)
        if (opt.outWidth <= 0) null else {
            var scale = 1
            while (opt.outWidth / scale > 160 || opt.outHeight / scale > 160) scale *= 2
            val o2 = BitmapFactory.Options().apply {
                inSampleSize = scale
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val bm: Bitmap? = BitmapFactory.decodeFile(f.absolutePath, o2)
            bm?.asImageBitmap()
        }
    } catch (_: Throwable) {
        null
    }
}
