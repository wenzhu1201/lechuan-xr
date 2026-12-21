package com.wenzhu.picotransferspatial.net

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/**
 * 和电脑端（乐传PC）对话，用来读 / 改「保存到哪个文件夹」。
 * 电脑端接口：GET /api/config、GET /api/ls?path=...、POST /api/config?dir=...
 */
object PcFolder {

    data class Entry(val name: String, val path: String)

    data class Listing(val path: String, val parent: String, val dirs: List<Entry>)

    private fun call(url: String, post: Boolean = false): String? {
        var conn: HttpURLConnection? = null
        return try {
            conn = URL(url).openConnection() as HttpURLConnection
            conn.connectTimeout = 5000
            conn.readTimeout = 5000
            conn.requestMethod = if (post) "POST" else "GET"
            if (post) {
                conn.doOutput = true
                conn.setRequestProperty("Content-Length", "0")
                conn.outputStream.close()
            }
            if (conn.responseCode !in 200..299) return null
            conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun base(peer: Peer) = "http://${peer.ip}:${peer.port}"

    /** 读电脑当前保存目录（旧版电脑端没有 /api/config，就退回 /api/state 里的 dir） */
    fun getSaveDir(peer: Peer): String? {
        val txt = call("${base(peer)}/api/config")
        if (txt != null) {
            try {
                val o = JSONObject(txt)
                if (o.optBoolean("ok")) return o.optString("dir")
            } catch (_: Exception) {
            }
        }
        val st = call("${base(peer)}/api/state") ?: return null
        return try {
            val o = JSONObject(st)
            val d = o.optString("dir")
            if (d.isNullOrEmpty()) null else d
        } catch (_: Exception) {
            null
        }
    }

    /** 这台电脑的乐传是不是支持在头显里改目录（老版本只读） */
    fun canSetDir(peer: Peer): Boolean {
        val txt = call("${base(peer)}/api/config") ?: return false
        return txt.contains("\"ok\"")
    }

    /** 列电脑上的文件夹；path 为空时返回快捷入口（桌面/下载/各盘） */
    fun list(peer: Peer, path: String): Listing? {
        val q = if (path.isEmpty()) "" else "?path=" + URLEncoder.encode(path, "UTF-8")
        val txt = call("${base(peer)}/api/ls$q") ?: return null
        return try {
            val o = JSONObject(txt)
            if (!o.optBoolean("ok")) return null
            val arr = o.optJSONArray("dirs")
            val dirs = ArrayList<Entry>()
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val e = arr.getJSONObject(i)
                    dirs.add(Entry(e.optString("name"), e.optString("path")))
                }
            }
            Listing(o.optString("path"), o.optString("parent"), dirs)
        } catch (_: Exception) {
            null
        }
    }

    /** 把电脑的保存目录改成 dir（不存在会自动建） */
    fun setSaveDir(peer: Peer, dir: String): Pair<Boolean, String> {
        val url = "${base(peer)}/api/config?dir=" + URLEncoder.encode(dir, "UTF-8")
        val txt = call(url, post = true) ?: return false to "电脑没响应"
        return try {
            val o = JSONObject(txt)
            if (o.optBoolean("ok")) true to o.optString("dir")
            else false to o.optString("error", "设置失败")
        } catch (_: Exception) {
            false to "电脑返回看不懂"
        }
    }

    /**
     * 在电脑的 parent 目录里新建一个文件夹，返回 (成功, 新目录的完整路径 或 错误说明)。
     * 旧版乐传没有 /api/mkdir，会走到「电脑没响应」这一支上。
     */
    fun mkdir(peer: Peer, parent: String, name: String): Pair<Boolean, String> {
        val url = "${base(peer)}/api/mkdir?parent=" + URLEncoder.encode(parent, "UTF-8") +
                "&name=" + URLEncoder.encode(name, "UTF-8")
        val txt = call(url, post = true)
            ?: return false to "电脑没响应。如果这台电脑上的乐传是旧版，它没有「新建文件夹」接口，换成本目录里的新版乐传PC.exe 就行"
        return try {
            val o = JSONObject(txt)
            if (o.optBoolean("ok")) true to o.optString("path")
            else false to o.optString("error", "建不了这个文件夹")
        } catch (_: Exception) {
            false to "电脑返回看不懂"
        }
    }
}
