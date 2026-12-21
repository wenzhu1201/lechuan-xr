package com.wenzhu.picotransferspatial.net

import android.Manifest
import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf

/** Pico 本机相册 / 录屏 / 截图里的一个文件 */
data class LocalItem(
    val name: String,
    val size: Long,
    val time: Long,
    val uri: String,
    val folder: String
)

/**
 * 通过 MediaStore 读本机媒体（录屏在 DCIM/ScreenRecording，截图在 DCIM/Screenshots）。
 * Android 13+ 需要 READ_MEDIA_VIDEO / READ_MEDIA_IMAGES 授权。
 */
object LocalFiles {

    const val REQ_CODE = 4211

    val videos = mutableStateListOf<LocalItem>()
    val images = mutableStateListOf<LocalItem>()
    val granted = mutableStateOf(false)
    val scanned = mutableStateOf(false)
    val scanning = mutableStateOf(false)

    fun requiredPermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= 33) arrayOf(
            Manifest.permission.READ_MEDIA_VIDEO,
            Manifest.permission.READ_MEDIA_IMAGES
        ) else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)

    fun checkGranted(ctx: Context): Boolean {
        val perms = requiredPermissions()
        val ok = perms.all { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
        granted.value = ok
        return ok
    }

    fun requestPermission(activity: Activity?) {
        if (activity == null) return
        try {
            activity.requestPermissions(requiredPermissions(), REQ_CODE)
        } catch (_: Exception) {
        }
    }

    /** 扫描本机视频与图片（后台线程，结果回主线程） */
    fun scan(ctx: Context, force: Boolean = false) {
        if (scanning.value) return
        if (!checkGranted(ctx)) return
        if (scanned.value && !force) return
        scanning.value = true
        val app = ctx.applicationContext
        Thread {
            val vs = try {
                query(app, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, 80)
            } catch (_: Exception) {
                emptyList()
            }
            val is_ = try {
                query(app, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, 120)
            } catch (_: Exception) {
                emptyList()
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                videos.clear(); videos.addAll(vs)
                images.clear(); images.addAll(is_)
                scanned.value = true
                scanning.value = false
            }
        }.start()
    }

    private fun query(ctx: Context, base: Uri, limit: Int): List<LocalItem> {
        val out = ArrayList<LocalItem>()
        val proj = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.RELATIVE_PATH
        )
        val cur = ctx.contentResolver.query(
            base, proj, null, null,
            MediaStore.MediaColumns.DATE_ADDED + " DESC"
        )
        cur?.use { c ->
            val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
            val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
            val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
            val iDate = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
            val iRel = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
            while (c.moveToNext() && out.size < limit) {
                val id = c.getLong(iId)
                val name = c.getString(iName) ?: continue
                val size = if (c.isNull(iSize)) 0L else c.getLong(iSize)
                val date = if (c.isNull(iDate)) 0L else c.getLong(iDate) * 1000L
                val rel = c.getString(iRel) ?: ""
                val uri = ContentUris.withAppendedId(base, id).toString()
                out.add(LocalItem(name, size, date, uri, rel.trimEnd('/')))
            }
        }
        return out
    }
}
