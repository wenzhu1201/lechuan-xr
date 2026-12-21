package com.wenzhu.picotransferspatial.net

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * 自动上传：头显里一截图 / 一录屏保存完成，就自动推到已选的目标
 * （局域网里的电脑，或者 NAS / WebDAV / FTP / SFTP 这类网络存储）。
 *
 * 「哪些传过、哪些没传过」靠一份持久化台账 [sent]：文件路径 -> "大小|修改时间"。
 * 台账存在 SharedPreferences 里，重启、断电都还在，所以：
 *  - 传成功立刻记台账，不会重复传；
 *  - 离家期间拍的、没传成功的，台账里没有记录，就一直排队等，回到局域网立刻补传；
 *  - 同名文件被新内容覆盖（大小或时间变了）会自动重新传；
 *  - 首次升级（台账还没建）时，把 3 天前就已存在的文件记为已传，避免一开机把相册几千张
 *    全推一遍；3 天内的会重试一次，电脑端按「同名同大小」判重直接跳过，不会留副本。
 *
 * 落盘位置：电脑上存进它自己的保存目录；打开「按日期分文件夹」后再套一层以拍摄日期命名的
 * 子目录（2026-12-21）。网络存储（SMB / WebDAV / FTP / SFTP）走同一套规则。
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
    /** 按日期分子文件夹（2026-12-21），默认关 */
    val dateFolders = mutableStateOf(false)
    /** 已确认传过的文件数（只做显示） */
    val sentCount = mutableStateOf(0)

    private const val PREF = "lezhuang_auto"
    private var app: Context? = null
    private var target: Peer? = null
    private var thread: Thread? = null
    private val pending = HashMap<String, Long>()      // path -> 上轮大小（等写盘稳定）
    private val queue = LinkedHashMap<String, Long>()  // 待上传（按发现顺序），落盘保存
    private val sent = LinkedHashMap<String, String>() // path -> "size|mtime"，落盘保存（台账）
    private var ledgerInited = false
    private var ticks = 0
    private var nextTryAt = 0L
    private var peerSig = ""
    private const val MAX_QUEUE = 500
    private const val MAX_SENT = 20000

    // 网络存储上传用的长连接（按 target id 缓存，失败就丢）
    private var uploader: RemoteFs? = null
    private var uploaderId = ""

    private val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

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
        dateFolders.value = sp.getBoolean("date_folders", false)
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
        loadDirs()
        loadQueue()
        loadLedger()
        buildLedger()
        startLoop()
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

    /** 打开 / 关掉「按日期分文件夹」 */
    fun setDateFolders(ctx: Context, on: Boolean) {
        dateFolders.value = on
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putBoolean("date_folders", on).apply()
        lastResult.value = if (on) {
            "之后按拍摄日期分文件夹，比如 ${today()} /"
        } else {
            "之后直接放到保存目录里，不再分日期文件夹"
        }
    }

    /** 今天（或者某个文件拍摄那天）该用的文件夹名 */
    fun dayOf(f: File): String = synchronized(dayFmt) { dayFmt.format(Date(f.lastModified())) }

    /** 给界面显示用的「今天会是哪个文件夹」 */
    fun today(): String = synchronized(dayFmt) { dayFmt.format(Date()) }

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
        if (++ticks % 10 == 0) refreshAllDirs()
        scanNew()
        if (queue.isNotEmpty()) {
            if (st != null) flushQueueStorage(st)
            else if (peer != null) flushQueue(peer)
        }
        if (++ticks % 40 == 0) {
            android.util.Log.i(
                "AutoSend",
                "tick target=${peer?.name}@${peer?.ip} storage=${st?.name} queue=${queue.size} sent=${sent.size} dateFolders=${dateFolders.value}"
            )
        }
    }

    /** 文件的「大小|修改时间」签名，变了就说明是另一个文件 */
    private fun sigOf(f: File): String = "${f.length()}|${f.lastModified()}"

    /** 扫目录，把「台账里没有」且「写盘已稳定」的新文件放进待传队列 */
    private fun scanNew() {
        for (d in WATCH_DIRS) {
            val files = File(d).listFiles() ?: continue
            for (f in files) {
                if (!f.isFile) continue
                if (f.extension.lowercase() !in WATCH_EXT) continue
                val path = f.absolutePath
                val size = f.length()
                if (size <= 0L) continue
                if (sent[path] == sigOf(f)) continue      // 传真过了，而且没变
                if (queue.containsKey(path)) continue     // 已经排在队里
                val prev = pending[path]
                if (prev == null || prev != size) {       // 可能还在写盘，下一轮再看
                    pending[path] = size
                    continue
                }
                pending.remove(path)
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

    /** 目标电脑上这个文件该放的相对路径（打开日期分夹时才带子目录） */
    private fun relFor(f: File): String =
        if (dateFolders.value) "${dayOf(f)}/${f.name}" else ""

    /** 网络存储上这个文件该放进的目录 */
    private fun dirFor(st: RemoteTarget, f: File): String =
        if (dateFolders.value) st.dir.trimEnd('/') + "/" + dayOf(f) else st.dir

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
            val (ok, err) = Hub.sendPathBlocking(path, peer, relFor(f))
            if (ok) {
                queue.remove(path)
                markSent(path, f)
                sent++
                lastResult.value = "已上传 ${f.name} → ${peer.name}"
                android.util.Log.i("AutoSend", "sent $path rel=${relFor(f)}")
            } else {
                nextTryAt = now + 15_000
                lastResult.value = "暂时传不过去（${peer.name} 可能不在同一网络），连上会自动补传"
                android.util.Log.i("AutoSend", "send failed $path err=$err")
                break
            }
        }
        if (sent > 0) {
            saveQueue()
            saveLedger()
        }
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
            val dir = dirFor(st, f)
            val (ok, err) = fs.upload(f, dir)
            if (ok) {
                queue.remove(path)
                markSent(path, f)
                sent++
                lastResult.value = "已上传 ${f.name} → ${st.name}$dir"
                android.util.Log.i("AutoSend", "sent-storage $path -> ${st.name}$dir")
            } else {
                closeUploader()
                nextTryAt = now + 15_000
                lastResult.value = "传「${st.name}」失败：${err.take(60)}，会自动重试"
                android.util.Log.i("AutoSend", "send-storage failed $path err=$err")
                break
            }
        }
        if (sent > 0) {
            saveQueue()
            saveLedger()
        }
        queueSize.value = queue.size
    }

    /** 记进台账：以后不再重复传这个文件（除非它被新内容覆盖） */
    private fun markSent(path: String, f: File) {
        sent[path] = sigOf(f)
        while (sent.size > MAX_SENT) {
            val it = sent.keys.iterator()
            if (it.hasNext()) {
                it.next()
                it.remove()
            } else break
        }
        sentCount.value = sent.size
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

    private fun saveLedger() {
        val sp = app?.getSharedPreferences(PREF, Context.MODE_PRIVATE) ?: return
        val sb = StringBuilder()
        for ((p, sig) in sent) sb.append(sig).append('\t').append(p).append('\n')
        sp.edit()
            .putString("ledger", sb.toString())
            .putBoolean("ledger_inited", ledgerInited)
            .apply()
        sentCount.value = sent.size
    }

    private fun loadLedger() {
        val sp = app?.getSharedPreferences(PREF, Context.MODE_PRIVATE) ?: return
        sent.clear()
        val txt = sp.getString("ledger", "") ?: ""
        for (line in txt.split("\n")) {
            if (line.isBlank()) continue
            val i = line.indexOf('\t')
            if (i <= 0) continue
            sent[line.substring(i + 1)] = line.substring(0, i)
        }
        ledgerInited = sp.getBoolean("ledger_inited", false) && txt.isNotEmpty()
    }

    /**
     * 把台账和磁盘对齐：删掉已经不存在的文件；首次启用台账（老版本升级）时，
     * 把 3 天前就存在的文件记为已传，避免第一次开机把历史几千张全推一遍。
     */
    private fun buildLedger() {
        val alive = HashMap<String, String>()
        for (d in WATCH_DIRS) {
            val files = File(d).listFiles() ?: continue
            for (f in files) {
                if (!f.isFile) continue
                if (f.extension.lowercase() !in WATCH_EXT) continue
                alive[f.absolutePath] = sigOf(f)
            }
        }
        val deadOrChanged = sent.keys.filter { p -> alive[p] == null }
        for (p in deadOrChanged) sent.remove(p)
        if (!ledgerInited) {
            val keepFrom = System.currentTimeMillis() - 3L * 24 * 3600 * 1000
            var marked = 0
            for ((p, sig) in alive) {
                if (queue.containsKey(p)) continue
                val mt = File(p).lastModified()
                if (mt > 0 && mt < keepFrom) {
                    sent[p] = sig
                    marked++
                }
            }
            ledgerInited = true
            android.util.Log.i("AutoSend", "ledger migrated: marked=$marked alive=${alive.size}")
            lastResult.value = "已记账 $marked 个历史文件，之后只传新的"
        }
        saveLedger()
        android.util.Log.i(
            "AutoSend",
            "ledger ready: sent=${sent.size} alive=${alive.size} queue=${queue.size} dateFolders=${dateFolders.value}"
        )
    }
}
