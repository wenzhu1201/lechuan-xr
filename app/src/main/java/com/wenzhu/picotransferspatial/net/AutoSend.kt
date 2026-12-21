package com.wenzhu.picotransferspatial.net

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import java.io.File
import kotlin.concurrent.thread

/**
 * 自动上传：头显里一截图 / 一录屏保存完成，就自动推到已选的目标
 * （局域网里的电脑，或者 NAS / WebDAV / FTP / SFTP 这类网络存储）。
 *
 * 做法：应用持有「所有文件访问」权限，直接盯 DCIM/Screenshots、Pictures/Screenshots、
 * DCIM/ScreenRecording、Movies/ScreenRecording 这几个目录（3 秒轮询，很轻），
 * 发现新文件且保存稳定（大小两轮不变）就推到目标。目标持久化到 SharedPreferences。
 */
object AutoSend {

    val enabled = mutableStateOf(false)
    val targetName = mutableStateOf("")
    val lastResult = mutableStateOf("")
    /** 目标电脑当前的保存目录（从电脑上读回来，只做显示） */
    val remoteDir = mutableStateOf("")
    /** 每台电脑各自的保存目录（按电脑名缓存，切换电脑时显示对应的那个） */
    val dirs = androidx.compose.runtime.mutableStateMapOf<String, String>()
    /** 待上传队列长度（离开局域网拍的文件会排在这里） */
    val queueSize = mutableStateOf(0)
    /** 当前选中的网络存储（null = 目标是电脑） */
    val storage = mutableStateOf<RemoteTarget?>(null)

    private const val PREF = "lezhuang_auto"
    private var app: Context? = null
    private var target: Peer? = null
    private var thread: Thread? = null
    private val known = HashMap<String, Long>()   // path -> size（已入队，防重复）
    private val pending = HashMap<String, Long>() // path -> 上轮大小（等写盘稳定）
    private val queue = LinkedHashMap<String, Long>()  // 待上传（按发现顺序），落盘保存
    private var ticks = 0
    private var nextTryAt = 0L
    private var peerSig = ""
    private const val MAX_QUEUE = 500

    // 网络存储上传用的长连接（按 target id 缓存，失败就丢）
    private var uploader: RemoteFs? = null
    private var uploaderId = ""

    private val WATCH_DIRS = listOf(
        "/storage/emulated/0/DCIM/Screenshots",
        "/storage/emulated/0/Pictures/Screenshots",
        "/storage/emulated/0/DCIM/ScreenRecording",
        "/storage/emulated/0/Movies/ScreenRecording",
        "/storage/emulated/0/DCIM/Camera"
    )

    private val WATCH_EXT = setOf("png", "jpg", "jpeg", "webp", "mp4", "mov")

    fun init(ctx: Context) {
        if (app != null) return
        app = ctx.applicationContext
        RemoteStore.init(ctx)
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        enabled.value = sp.getBoolean("enabled", false)
        targetName.value = sp.getString("name", "") ?: ""
        val ip = sp.getString("ip", "") ?: ""
        val port = sp.getInt("port", Hub.HTTP_PORT)
        if (ip.isNotEmpty() && targetName.value.isNotEmpty()) {
            target = Peer(id = "auto", name = targetName.value, ip = ip, port = port, kind = "pc")
        }
        val sid = sp.getString("storage_id", "") ?: ""
        if (sid.isNotEmpty()) {
            val s = RemoteStore.get(sid)
            if (s != null) {
                storage.value = s
                target = null
                targetName.value = ""
                remoteDir.value = s.dir
            }
        }
        // 首次启动把现有文件记为已知，避免把历史截图全推一遍；
        // 但刚刚才产生（10 分钟内）的算新文件，照常上传
        val now = System.currentTimeMillis()
        var skipped = 0
        var sampleMt = 0L
        for (d in WATCH_DIRS) {
            File(d).listFiles()?.forEach { f ->
                if (f.isFile && f.extension.lowercase() in WATCH_EXT) {
                    val mt = f.lastModified()
                    if (sampleMt == 0L) sampleMt = mt
                    if (mt != 0L && now - mt < 10 * 60 * 1000L) {
                        skipped++
                        return@forEach
                    }
                    known[f.absolutePath] = f.length()
                }
            }
        }
        android.util.Log.i(
            "AutoSend",
            "init known=${known.size} skip_recent=$skipped sample_mt=$sampleMt now=$now storage=${storage.value?.name}"
        )
        startLoop()
        loadDirs()
        loadQueue()
        if (target != null) refreshRemoteDir()
    }

    fun setEnabled(ctx: Context, on: Boolean) {
        enabled.value = on
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean("enabled", on).apply()
        if (on && target == null && storage.value == null) {
            lastResult.value = "还没有选目标，先勾一台电脑或者一个网络存储"
        }
    }

    /** 选中一台电脑作为自动上传目标；传 null 表示「不自动上传」 */
    fun setTarget(ctx: Context, peer: Peer?) {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
        if (peer == null) {
            target = null
            storage.value = null
            targetName.value = ""
            enabled.value = false
            sp.putBoolean("enabled", false).putString("name", "").putString("ip", "")
                .putString("storage_id", "").apply()
            lastResult.value = ""
            remoteDir.value = ""
            closeUploader()
            return
        }
        target = peer
        storage.value = null
        targetName.value = peer.name
        // 先用上次记住的目录顶着显示，电脑不在线也能看到上次设的地址
        remoteDir.value = dirs[peer.name] ?: ""
        enabled.value = true
        sp.putBoolean("enabled", true)
            .putString("name", peer.name)
            .putString("ip", peer.ip)
            .putInt("port", peer.port)
            .putString("storage_id", "")
            .apply()
        closeUploader()
        refreshRemoteDir()
    }

    /** 选中一个网络存储作为自动上传目标 */
    fun setStorage(ctx: Context, t: RemoteTarget?) {
        val sp = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
        if (t == null) {
            setTarget(ctx, null)
            return
        }
        storage.value = t
        target = null
        targetName.value = ""
        remoteDir.value = t.dir
        enabled.value = true
        sp.putBoolean("enabled", true)
            .putString("name", "")
            .putString("ip", "")
            .putString("storage_id", t.id)
            .apply()
        closeUploader()
        lastResult.value = "自动上传到「${t.name}」"
    }

    /** 网络存储被编辑 / 删除后，刷新内存里的那一份 */
    fun onStorageChanged() {
        val cur = storage.value ?: return
        val now = RemoteStore.get(cur.id)
        if (now == null) {
            setTarget(app ?: return, null)
            return
        }
        storage.value = now
        remoteDir.value = now.dir
        if (uploaderId == now.id) closeUploader()
    }

    /** 从目标电脑读一次「它保存到哪个文件夹」，失败就保留上次记住的那个 */
    fun refreshRemoteDir() {
        storage.value?.let {
            remoteDir.value = it.dir
            return
        }
        val t = target ?: run { remoteDir.value = ""; return }
        // 先用缓存顶住，读到新的再覆盖；这样电脑没开也照样显示上次设的位置
        val cached = dirs[t.name]
        if (!cached.isNullOrEmpty()) remoteDir.value = cached
        kotlin.concurrent.thread(name = "auto-dir") {
            val d = PcFolder.getSaveDir(t)
            if (d != null) {
                dirs[t.name] = d
                remoteDir.value = d
                saveDirs()
            }
        }
    }

    /** 每台电脑各自问一遍它的保存目录（切换电脑时不用等） */
    fun refreshAllDirs() {
        for (p in Hub.peers.filter { it.kind == "pc" }) {
            thread(name = "dir-" + p.name) {
                val d = PcFolder.getSaveDir(p) ?: return@thread
                dirs[p.name] = d
                if (p.name == target?.name) remoteDir.value = d
                saveDirs()
            }
        }
    }

    /** 某台电脑的保存目录（没有就返回空串） */
    fun dirOf(pcName: String): String = dirs[pcName] ?: ""

    /** 用户在某台电脑上换了目录后，更新这台电脑的缓存 */
    fun setDirCached(pcName: String, dir: String) {
        dirs[pcName] = dir
        if (pcName == target?.name) remoteDir.value = dir
        saveDirs()
    }

    private fun saveDirs() {
        val sp = app?.getSharedPreferences(PREF, Context.MODE_PRIVATE) ?: return
        val txt = dirs.entries.joinToString("\n") { "${it.key}\t${it.value}" }
        sp.edit().putString("dirs", txt).apply()
    }

    private fun loadDirs() {
        val sp = app?.getSharedPreferences(PREF, Context.MODE_PRIVATE) ?: return
        val txt = sp.getString("dirs", "") ?: ""
        for (line in txt.split("\n")) {
            if (line.isBlank()) continue
            val i = line.indexOf('\t')
            if (i <= 0) continue
            dirs[line.substring(0, i)] = line.substring(i + 1)
        }
        if (storage.value == null) remoteDir.value = dirs[targetName.value] ?: ""
    }

    /** 某台电脑当前是否是自动上传目标（按名字认，IP 会变） */
    fun isTarget(p: Peer): Boolean {
        if (storage.value != null) return false
        val t = target ?: return false
        return t.name == p.name || (t.name == targetName.value && t.ip == p.ip && targetName.value.isNotEmpty())
    }

    /** 某个网络存储当前是否是自动上传目标 */
    fun isStorageTarget(t: RemoteTarget): Boolean = storage.value?.id == t.id && enabled.value

    /** 当前目标电脑（没选就是 null） */
    fun currentTarget(): Peer? = target

    /** 当前目标网络存储（没选就是 null） */
    fun currentStorage(): RemoteTarget? = storage.value

    /** 目标电脑 IP 可能变（DHCP），用在线列表里的同名设备刷新 */
    fun syncTarget(peers: List<Peer>) {
        val t = target ?: return
        val same = peers.firstOrNull { it.name == t.name || it.id == t.id } ?: return
        if (same.ip != t.ip || same.port != t.port) {
            target = Peer(id = same.id, name = same.name, ip = same.ip, port = same.port, kind = same.kind)
        }
    }

    private fun startLoop() {
        if (thread != null) return
        thread = thread(name = "auto-send") {
            while (true) {
                try {
                    tick()
                } catch (t: Throwable) {
                    android.util.Log.w("AutoSend", "tick failed", t)
                }
                Thread.sleep(3000)
            }
        }
    }

    private fun tick() {
        if (Hub.peers.isNotEmpty() && peerSig != Hub.peers.joinToString("|") { it.name + it.ip }) {
            peerSig = Hub.peers.joinToString("|") { it.name + it.ip }
            refreshAllDirs()
        }
        if (!enabled.value) return
        syncTarget(Hub.peers)
        val peer = target
        val st = storage.value
        logTick(peer, st)
        if (++ticks % 10 == 0) refreshAllDirs()
        scanNew()
        if (queue.isNotEmpty()) {
            if (st != null) flushQueueStorage(st)
            else if (peer != null) flushQueue(peer)
        }
    }

    private fun logTick(peer: Peer?, st: RemoteTarget?) {
        android.util.Log.i(
            "AutoSend",
            "tick enabled=${enabled.value} target=${peer?.name}@${peer?.ip} storage=${st?.name}/${st?.kind} known=${known.size} queue=${queue.size}"
        )
    }

    /** 扫目录，把新出现的（写盘已稳定的）文件放进待传队列 */
    private fun scanNew() {
        for (d in WATCH_DIRS) {
            val files = File(d).listFiles() ?: continue
            for (f in files) {
                if (!f.isFile) continue
                if (f.extension.lowercase() !in WATCH_EXT) continue
                val path = f.absolutePath
                if (known.containsKey(path)) continue
                val size = f.length()
                if (size <= 0L) continue
                val prev = pending[path]
                if (prev == null || prev != size) {   // 可能还在写盘，下一轮再看
                    pending[path] = size
                    continue
                }
                pending.remove(path)
                known[path] = size
                queue[path] = size
                if (queue.size > MAX_QUEUE) {
                    val oldest = queue.keys.first()
                    queue.remove(oldest)
                    lastResult.value = "排队文件太多，最早的一个被放弃"
                }
                saveQueue()
                android.util.Log.i("AutoSend", "queued $path size=$size queue=${queue.size}")
            }
        }
        queueSize.value = queue.size
    }

    /** 把队列里的文件依次推给目标电脑；一旦失败就等下一轮（多半是不在同一网络） */
    private fun flushQueue(peer: Peer) {
        val now = System.currentTimeMillis()
        if (now < nextTryAt) return
        var sent = 0
        for ((path, _) in queue.entries.toList()) {
            val f = File(path)
            if (!f.isFile) {           // 已被删/移走
                queue.remove(path)
                continue
            }
            val (ok, err) = Hub.sendPathBlocking(path, peer)
            if (ok) {
                queue.remove(path)
                sent++
                lastResult.value = "已上传 ${f.name} → ${peer.name}"
                android.util.Log.i("AutoSend", "sent $path")
            } else {
                nextTryAt = now + 15_000
                lastResult.value = "暂时传不过去（${peer.name} 可能不在同一网络），连上会自动补传"
                android.util.Log.i("AutoSend", "send failed $path err=$err")
                break
            }
        }
        if (sent > 0) saveQueue()
        queueSize.value = queue.size
    }

    /** 把队列里的文件依次传到网络存储 */
    private fun flushQueueStorage(st: RemoteTarget) {
        val now = System.currentTimeMillis()
        if (now < nextTryAt) return
        var sent = 0
        for ((path, _) in queue.entries.toList()) {
            val f = File(path)
            if (!f.isFile) {
                queue.remove(path)
                continue
            }
            val fs = uploaderFor(st)
            if (fs == null) {
                nextTryAt = now + 15_000
                lastResult.value = "连不上「${st.name}」，连上会自动补传"
                break
            }
            val (ok, err) = fs.upload(f, st.dir)
            if (ok) {
                queue.remove(path)
                sent++
                lastResult.value = "已上传 ${f.name} → ${st.name}"
                android.util.Log.i("AutoSend", "sent-storage $path -> ${st.name}${st.dir}")
            } else {
                closeUploader()
                nextTryAt = now + 15_000
                lastResult.value = "传「${st.name}」失败：${err.take(60)}，会自动重试"
                android.util.Log.i("AutoSend", "send-storage failed $path err=$err")
                break
            }
        }
        if (sent > 0) saveQueue()
        queueSize.value = queue.size
    }

    private fun uploaderFor(st: RemoteTarget): RemoteFs? {
        uploader?.let { if (uploaderId == st.id) return it }
        closeUploader()
        return try {
            val fs = openRemote(st)
            uploader = fs
            uploaderId = st.id
            fs
        } catch (e: Throwable) {
            android.util.Log.w("AutoSend", "open remote failed", e)
            null
        }
    }

    private fun closeUploader() {
        try {
            uploader?.close()
        } catch (_: Throwable) {
        }
        uploader = null
        uploaderId = ""
    }

    private fun saveQueue() {
        val sp = app?.getSharedPreferences(PREF, Context.MODE_PRIVATE) ?: return
        val txt = queue.entries.joinToString("\n") { "${it.value}\t${it.key}" }
        sp.edit().putString("queue", txt).apply()
    }

    private fun loadQueue() {
        val sp = app?.getSharedPreferences(PREF, Context.MODE_PRIVATE) ?: return
        val txt = sp.getString("queue", "") ?: ""
        queue.clear()
        for (line in txt.split("\n")) {
            if (line.isBlank()) continue
            val i = line.indexOf('\t')
            if (i <= 0) continue
            val size = line.substring(0, i).toLongOrNull() ?: continue
            queue[line.substring(i + 1)] = size
        }
        queueSize.value = queue.size
    }
}
