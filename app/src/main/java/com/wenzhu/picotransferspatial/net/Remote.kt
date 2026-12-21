package com.wenzhu.picotransferspatial.net

import android.content.Context
import android.util.Base64
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** 网络存储类型 */
enum class RemoteKind(val key: String, val label: String, val short: String, val defPort: Int) {
    WEBDAV("WEBDAV", "网盘 / WebDAV", "WebDAV", 5005),
    SMB("SMB", "局域网 NAS（SMB 共享）", "NAS·SMB", 445),
    FTP("FTP", "NAS / 服务器（FTP）", "FTP", 21),
    SFTP("SFTP", "NAS / 服务器（SFTP）", "SFTP", 22);

    companion object {
        fun of(key: String?): RemoteKind = entries.firstOrNull { it.key == key } ?: WEBDAV
    }
}

/**
 * 一个网络存储目标。
 * dir 是「存到哪个目录」，由用户在目录浏览器里点出来，例如 /照片/乐传。
 */
data class RemoteTarget(
    val id: String = UUID.randomUUID().toString().substring(0, 8),
    val kind: String = RemoteKind.WEBDAV.key,
    val name: String = "",
    val host: String = "",
    val port: Int = 0,
    val user: String = "",
    val pass: String = "",
    val share: String = "",
    val dir: String = "/"
) {
    val kindEnum: RemoteKind get() = RemoteKind.of(kind)

    /** 一行说明，例如「NAS·SMB · 192.168.31.5 · /照片」 */
    fun detail(): String {
        val addr = if (kindEnum == RemoteKind.WEBDAV) host else "$host${if (port > 0) ":$port" else ""}"
        val s = if (kindEnum == RemoteKind.SMB && share.isNotEmpty()) "$addr/$share" else addr
        return "${kindEnum.short} · $s · ${if (dir.isEmpty()) "/" else dir}"
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("kind", kind)
        put("name", name)
        put("host", host)
        put("port", port)
        put("user", user)
        put("pass", RemoteStore.enc(pass))
        put("share", share)
        put("dir", dir)
    }

    companion object {
        fun from(j: JSONObject): RemoteTarget = RemoteTarget(
            id = j.optString("id", UUID.randomUUID().toString().substring(0, 8)),
            kind = j.optString("kind", RemoteKind.WEBDAV.key),
            name = j.optString("name", ""),
            host = j.optString("host", ""),
            port = j.optInt("port", 0),
            user = j.optString("user", ""),
            pass = RemoteStore.dec(j.optString("pass", "")),
            share = j.optString("share", ""),
            dir = j.optString("dir", "/")
        )
    }
}

/** 网络存储列表 + 界面状态（增删改、正在编辑哪条、正在给哪条选目录） */
object RemoteStore {

    private const val PREF = com.wenzhu.picotransferspatial.Prefs.AUTO
    private const val KEY = "storages"
    private const val MASK = 0x6B

    val items = mutableStateListOf<RemoteTarget>()

    /** 是否打开「添加 / 编辑网络存储」表单 */
    val formOpen = mutableStateOf(false)
    /** 正在编辑的那条（null = 新增） */
    val editing = mutableStateOf<RemoteTarget?>(null)
    /** 正在给哪条选目录（空 = 没在选） */
    val dirPickingId = mutableStateOf("")
    /** 是否打开「NAS / 网盘」管理页 */
    val listOpen = mutableStateOf(false)
    /** 正在往哪个存储发文件（空 = 没在发） */
    val sendTargetId = mutableStateOf("")

    private var app: Context? = null

    fun init(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        load()
    }

    fun load() {
        val sp = app?.getSharedPreferences(PREF, Context.MODE_PRIVATE) ?: return
        val txt = sp.getString(KEY, "") ?: ""
        items.clear()
        if (txt.isNotBlank()) {
            try {
                val arr = JSONArray(txt)
                for (i in 0 until arr.length()) items.add(RemoteTarget.from(arr.getJSONObject(i)))
            } catch (e: Throwable) {
                android.util.Log.w("RemoteStore", "load failed", e)
            }
        }
    }

    private fun save() {
        val sp = app?.getSharedPreferences(PREF, Context.MODE_PRIVATE) ?: return
        val arr = JSONArray()
        for (t in items) arr.put(t.toJson())
        sp.edit().putString(KEY, arr.toString()).apply()
    }

    fun get(id: String): RemoteTarget? = items.firstOrNull { it.id == id }

    fun upsert(t: RemoteTarget) {
        val i = items.indexOfFirst { it.id == t.id }
        if (i >= 0) items[i] = t else items.add(t)
        save()
        AutoSend.onStorageChanged()
    }

    fun remove(id: String) {
        val i = items.indexOfFirst { it.id == id }
        if (i >= 0) items.removeAt(i)
        save()
        AutoSend.onStorageChanged()
    }

    fun setDir(id: String, dir: String) {
        val t = get(id) ?: return
        upsert(t.copy(dir = dir))
    }

    fun openForm(t: RemoteTarget?) {
        editing.value = t
        formOpen.value = true
    }

    fun closeForm() {
        formOpen.value = false
        editing.value = null
    }

    fun enc(s: String): String {
        if (s.isEmpty()) return ""
        val b = s.toByteArray(Charsets.UTF_8)
        for (i in b.indices) b[i] = (b[i].toInt() xor MASK).toByte()
        return Base64.encodeToString(b, Base64.NO_WRAP)
    }

    fun dec(s: String): String {
        if (s.isEmpty()) return ""
        return try {
            val b = Base64.decode(s, Base64.NO_WRAP)
            for (i in b.indices) b[i] = (b[i].toInt() xor MASK).toByte()
            String(b, Charsets.UTF_8)
        } catch (e: Throwable) {
            ""
        }
    }
}
