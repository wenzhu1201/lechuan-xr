package com.wenzhu.picotransferspatial.net

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.mutableStateOf
import java.io.File

/**
 * 头显本地文件操作：删除 / 重命名 / 新建文件夹 / 移动 / 复制。
 * 全部在后台线程跑，做完自动刷新文件列表。
 * 依赖「所有文件访问」（MANAGE_EXTERNAL_STORAGE）。
 */
object FileOps {

    private val main = Handler(Looper.getMainLooper())

    val busy = mutableStateOf(false)
    val lastMsg = mutableStateOf("")

    fun clearMsg() {
        lastMsg.value = ""
    }

    /** 删除（文件夹会连内部一起删） */
    fun delete(paths: List<String>, onDone: (Int, Int) -> Unit = { _, _ -> }) {
        if (paths.isEmpty()) return
        start("delete") {
            var ok = 0
            var fail = 0
            for (p in paths) {
                val f = File(p)
                if (delRec(f)) ok++ else fail++
            }
            val text = if (fail == 0) "已删除 $ok 项" else "删除完成：成功 $ok 项，失败 $fail 项"
            finish(text, onDone, ok, fail)
        }
    }

    /** 重命名（只改名字，不移动位置） */
    fun rename(path: String, newName: String, onDone: (Boolean) -> Unit = {}) {
        val clean = newName.trim().replace("/", "_").replace("\\", "_")
        if (clean.isEmpty()) {
            lastMsg.value = "名字不能为空"
            onDone(false)
            return
        }
        start("rename") {
            val src = File(path)
            val parent = src.parentFile
            if (parent == null || !src.exists()) {
                finish("找不到原文件", { _, _ -> onDone(false) }, 0, 1)
                return@start
            }
            var dst = File(parent, clean)
            if (dst.exists() && dst.absolutePath != src.absolutePath) {
                dst = uniqueFile(parent, clean)
            }
            val ok = src.renameTo(dst)
            finish(
                if (ok) "已重命名为 ${dst.name}" else "重命名失败（可能没有权限）",
                { _, _ -> onDone(ok) }, if (ok) 1 else 0, if (ok) 0 else 1
            )
        }
    }

    /** 新建文件夹，同名时自动加 (1)(2) */
    fun mkdir(parent: String, name: String, onDone: (Boolean) -> Unit = {}) {
        val clean = name.trim().replace("/", "_").replace("\\", "_")
        if (clean.isEmpty()) {
            lastMsg.value = "名字不能为空"
            onDone(false)
            return
        }
        start("mkdir") {
            val dir = File(parent)
            if (!dir.isDirectory) {
                finish("当前目录不可用", { _, _ -> onDone(false) }, 0, 1)
                return@start
            }
            val target = if (File(dir, clean).exists()) uniqueDir(dir, clean) else File(dir, clean)
            val ok = target.mkdirs()
            finish(
                if (ok) "已新建文件夹 ${target.name}" else "新建失败（可能没有权限）",
                { _, _ -> onDone(ok) }, if (ok) 1 else 0, if (ok) 0 else 1
            )
        }
    }

    /** 移动 / 复制到目标文件夹 */
    fun transfer(paths: List<String>, destDir: String, move: Boolean, onDone: (Int, Int) -> Unit = { _, _ -> }) {
        if (paths.isEmpty()) return
        val dest = File(destDir)
        start(if (move) "move" else "copy") {
            var ok = 0
            var fail = 0
            for (p in paths) {
                val src = File(p)
                if (!src.exists()) {
                    fail++
                    continue
                }
                if (dest.absolutePath != src.absolutePath &&
                    dest.absolutePath.startsWith(src.absolutePath + File.separator)
                ) {
                    fail++
                    continue
                }
                if (src.absolutePath == dest.absolutePath) {
                    fail++
                    continue
                }
                val target = if (File(dest, src.name).exists()) uniqueFile(dest, src.name) else File(dest, src.name)
                val done = if (move) {
                    src.renameTo(target) || (copyRec(src, target) && delRec(src))
                } else {
                    copyRec(src, target)
                }
                if (done) ok++ else fail++
            }
            val verb = if (move) "移动" else "复制"
            val text = if (fail == 0) "已$verb $ok 项" else "$verb 完成：成功 $ok 项，失败 $fail 项"
            finish(text, onDone, ok, fail)
        }
    }

    // ------------------------------------------------------------ 内部

    private fun start(tag: String, body: () -> Unit) {
        if (busy.value) {
            lastMsg.value = "上一个操作还在进行，稍等…"
            return
        }
        busy.value = true
        lastMsg.value = "正在处理…"
        Thread(body, "fileops-$tag").start()
    }

    private fun finish(text: String, onDone: (Int, Int) -> Unit, ok: Int, fail: Int) {
        main.post {
            busy.value = false
            lastMsg.value = text
            onDone(ok, fail)
            FileBrowser.refresh()
        }
    }

    private fun delRec(f: File): Boolean {
        try {
            if (f.isDirectory) {
                val kids = f.listFiles()
                if (kids != null) for (k in kids) delRec(k)
            }
            return f.delete()
        } catch (_: Exception) {
            return false
        }
    }

    private fun copyRec(src: File, dst: File): Boolean {
        return try {
            if (src.isDirectory) {
                if (!dst.exists() && !dst.mkdirs()) return false
                val kids = src.listFiles()
                if (kids != null) {
                    for (k in kids) {
                        if (!copyRec(k, File(dst, k.name))) return false
                    }
                }
                true
            } else {
                src.inputStream().use { ins ->
                    dst.outputStream().use { os -> ins.copyTo(os, 256 * 1024) }
                }
                true
            }
        } catch (_: Exception) {
            try {
                if (!src.isDirectory) dst.delete()
            } catch (_: Exception) {
            }
            false
        }
    }

    private fun uniqueFile(dir: File, name: String): File {
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (i in 1 until 1000) {
            val f = File(dir, "$base($i)$ext")
            if (!f.exists()) return f
        }
        return File(dir, "${base}_${System.currentTimeMillis()}$ext")
    }

    private fun uniqueDir(dir: File, name: String): File {
        for (i in 1 until 1000) {
            val f = File(dir, "$name($i)")
            if (!f.exists()) return f
        }
        return File(dir, "${name}_${System.currentTimeMillis()}")
    }
}
