package com.wenzhu.picotransferspatial.net

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import androidx.compose.runtime.mutableStateOf
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/**
 * 自动上传：在同一个局域网里，截图 / 录屏一保存就立刻推到勾选的那台电脑或网络存储。
 *
 * 三条明确的规矩（5.3 起）：
 *  1. **只传「当场那一下」**。文件拍完 2 分钟内传不出去就放弃，不再排队等回到局域网补传。
 *     所以离线期间拍的东西不会被自动传，也不会把很久以前的积压翻出来重推。
 *  2. **传过的绝不重传**。每个文件按「大小|修改时间」记进持久化台账 [sent]，传成功就记账，
 *     重启、断电都不丢；文件被新内容覆盖（大小/时间变了）才会重传。
 *  3. **按类型分**。截图 / 录屏 / 相机照片 / 相机录像各自独立，[uploadAll] 按类型单独触发。
 *     打开「按日期分文件夹」时，落到目标上的结构是 `2026-12-21/截图/xxx.jpeg`。
 *
 * 想补传就手动点「一键上传」：把某一类里所有没记过账的文件一起传上去，按拍摄时间排序。
 */
object AutoSend {

    /** 四个来源。label 直接当子文件夹名用。 */
    enum class Cat(val label: String) {
        SHOT("截图"),
        REC("录屏"),
        CAM_PHOTO("相机照片"),
        CAM_VIDEO("相机录像");
    }

    val enabled = mutableStateOf(false)
    val targetName = mutableStateOf("")
    val lastResult = mutableStateOf("")
    /** 目标电脑当前的保存目录（从电脑上读回来，只做显示） */
    val remoteDir = mutableStateOf("")
    /** 每台电脑各自的保存目录（按电脑名缓存，切换电脑时显示对应的那个） */
    val dirs = androidx.compose.runtime.mutableStateMapOf<String, String>()
    /** 待上传队列长度 */
    val queueSize = mutableStateOf(0)
    /** 当前选中的网络存储（null = 目标是电脑） */
    val storage = mutableStateOf<RemoteTarget?>(null)
    /** 按日期分子文件夹（2026-12-21），默认关 */
    val dateFolders = mutableStateOf(false)
    /** 已确认传过的文件数（只做显示） */
    val sentCount = mutableStateOf(0)

    /** 一键上传是否在跑 */
    val bulkRunning = mutableStateOf(false)
    val bulkDone = mutableStateOf(0)
    val bulkTotal = mutableStateOf(0)
    /** 一键上传要传哪几类（勾选状态，落盘，默认全勾） */
    val bulkCats = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()
    /** 每一类里还没传过的文件数（行上显示） */
    val unsentByCat = androidx.compose.runtime.mutableStateMapOf<String, Int>()

    private class Item(val size: Long, val manual: Boolean, val deadline: Long)

    private const val PREF = com.wenzhu.picotransferspatial.Prefs.AUTO
    private var app: Context? = null
    private var target: Peer? = null
    private var thread: Thread? = null
    private val pending = HashMap<String, Long>()       // path -> 上轮大小（等写盘稳定）
    private val queue = LinkedHashMap<String, Item>()   // 待上传（只在内存里，不落盘）
    private val sent = LinkedHashMap<String, String>()  // path -> "size|mtime"，落盘（台账）
    private val gaveUp = HashSet<String>()              // 本次运行放弃的（自动上传传不出去）
    private val aged = HashSet<String>()                // 确认过「不是刚拍的」，不做自动上传
    private var ledgerInited = false
    private var ticks = 0
    private var nextTryAt = 0L
    private var peerSig = ""
    private const val MAX_QUEUE = 500
    private const val MAX_SENT = 20000
    /** 只把「拍完 5 分钟内」的文件当新拍的，更早的一律不自动传 */
    private const val FRESH_MS = 5 * 60 * 1000L
    /** 自动上传最多等 2 分钟，传不出去就放弃 */
    private const val AUTO_WAIT_MS = 2 * 60 * 1000L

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

    // heic/heif：空间相机（3DImage_*.heic）拍的照片，不加进来会被直接跳过
    private val WATCH_EXT = setOf("png", "jpg", "jpeg", "webp", "heic", "heif", "mp4", "mov")
    private val VIDEO_EXT = setOf("mp4", "mov")

    /** 这个文件属于哪一类（按所在目录 + 扩展名判断） */
    fun catOf(path: String): Cat {
        val p = path.lowercase()
        if (p.contains("/screenshots/")) return Cat.SHOT
        if (p.contains("/screenrecord")) return Cat.REC
        if (p.contains("/camera/")) {
            val ext = path.substringAfterLast('.', "").lowercase()
            return if (ext in VIDEO_EXT) Cat.CAM_VIDEO else Cat.CAM_PHOTO
        }
        val ext = path.substringAfterLast('.', "").lowercase()
        return if (ext in VIDEO_EXT) Cat.REC else Cat.SHOT
    }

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
        // 5.3 起队列不再跨启动保留：清掉老版本留下的待传积压，避免一开机就把历史文件翻出来重推
        sp.edit().remove("queue").apply()
        for (c in Cat.values()) bulkCats[c.name] = sp.getBoolean("cat_" + c.name, true)
        loadDirs()
        loadLedger()
        buildLedger()
        startLoop()
        refreshUnsent()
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
            "之后按「日期/类型」分，比如 ${today()} / 截图 /"
        } else {
            "之后直接放到保存目录里，不再分文件夹"
        }
    }

    /** 今天（或者某个文件拍摄那天）该用的文件夹名 */
    fun dayOf(f: File): String = synchronized(dayFmt) { dayFmt.format(Date(f.lastModified())) }

    /** 给界面显示用的「今天会是哪个文件夹」 */
    fun today(): String = synchronized(dayFmt) { dayFmt.format(Date()) }

    /** 某一类是否被勾上（一键上传时传它），默认全勾 */
    fun isBulkOn(c: Cat): Boolean = bulkCats[c.name] ?: true

    /** 勾 / 取消勾某一类，落在本地配置里，下次打开还是这个勾选 */
    fun setBulkCat(ctx: Context, c: Cat, on: Boolean) {
        bulkCats[c.name] = on
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putBoolean("cat_" + c.name, on).apply()
        lastResult.value = if (on) "一键上传会带上${c.label}" else "一键上传不带${c.label}"
    }

    /**
     * 一键上传：把勾上的那几类里所有「还没传过」的文件一次排进队列，按拍摄时间从早到晚传。
     * 没勾的类型一个都不动。不受「只传当场那一下」和 5 分钟新鲜度限制。
     */
    fun uploadAll(ctx: Context) {
        if (bulkRunning.value) {
            lastResult.value = "正在传，等这批传完再来"
            return
        }
        if (target == null && storage.value == null) {
            lastResult.value = "先勾一台电脑或者一个网络存储，才知道传到哪"
            return
        }
        val cats = Cat.values().filter { isBulkOn(it) }
        if (cats.isEmpty()) {
            lastResult.value = "先勾上要传的类型（截图 / 录屏 / 相机照片 / 相机录像）"
            return
        }
        thread(name = "bulk-scan") {
            val list = ArrayList<File>()
            var already = 0
            for (d in WATCH_DIRS) {
                val files = File(d).listFiles() ?: continue
                for (f in files) {
                    if (!f.isFile) continue
                    if (f.extension.lowercase() !in WATCH_EXT) continue
                    if (f.length() <= 0L) continue
                    if (catOf(f.absolutePath) !in cats) continue
                    if (sent[f.absolutePath] == sigOf(f)) {   // 传过了
                        already++
                        continue
                    }
                    list.add(f)
                }
            }
            list.sortBy { it.lastModified() }
            gaveUp.clear()
            bulkDone.value = 0
            bulkTotal.value = list.size
            if (list.isEmpty()) {
                bulkRunning.value = false
                lastResult.value = "勾上的 ${cats.size} 类都传过了，没有要补的"
                return@thread
            }
            for (f in list) queue[f.absolutePath] = Item(f.length(), true, Long.MAX_VALUE)
            queueSize.value = queue.size
            bulkRunning.value = true
            lastResult.value = "开始传 ${list.size} 个（勾了 ${cats.joinToString("、") { it.label }}，传过的 $already 个跳过）"
            android.util.Log.i("AutoSend", "bulk cats=${cats.joinToString(",") { it.name }} queued=${list.size} already=$already")
        }
    }

    /** 重新数一遍每一类还有多少没传（给按钮显示用） */
    fun refreshUnsent() {
        thread(name = "unsent") {
            val n = HashMap<String, Int>()
            for (c in Cat.values()) n[c.name] = 0
            for (d in WATCH_DIRS) {
                val files = File(d).listFiles() ?: continue
                for (f in files) {
                    if (!f.isFile) continue
                    if (f.extension.lowercase() !in WATCH_EXT) continue
                    if (f.length() <= 0L) continue
                    if (sent[f.absolutePath] == sigOf(f)) continue
                    val k = catOf(f.absolutePath).name
                    n[k] = (n[k] ?: 0) + 1
                }
            }
            for ((k, v) in n) unsentByCat[k] = v
        }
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
        val peer = target
        val st = storage.value
        if (enabled.value) syncTarget(Hub.peers)
        // 自动上传只保证「当场那一下」：过了 2 分钟还没发出去就放弃，不再等回到局域网补传
        val now0 = System.currentTimeMillis()
        for ((p, item) in queue.entries.toList()) {
            if (!item.manual && now0 > item.deadline) {
                queue.remove(p)
                gaveUp.add(p)
                lastResult.value = "「${File(p).name}」当时没传出去，已跳过（需要时用一键上传）"
                android.util.Log.i("AutoSend", "auto give up $p")
            }
        }
        queueSize.value = queue.size
        if (enabled.value) scanNew()
        if (queue.isNotEmpty()) {
            if (st != null) flushQueueStorage(st)
            else if (peer != null) flushQueue(peer)
        }
        if (bulkRunning.value && queue.none { it.value.manual }) {
            bulkRunning.value = false
            if (bulkDone.value > 0) lastResult.value = "一键上传完成：${bulkDone.value} 个"
            refreshUnsent()
            refreshRemoteDir()
        }
        // 每 20 个 tick（约 60 秒）重算一次「各类还没传几个」。
        // 应用启动 init 里已经刷过一次、一键上传完成时也会刷，所以打开界面看到的就是准的，
        // 不需要为了「数字快一点」把轮询调密（那是白扫目录）
        if (++ticks % 20 == 0) refreshUnsent()
        if (ticks % 40 == 0) {
            android.util.Log.i(
                "AutoSend",
                "tick enabled=${enabled.value} target=${peer?.name} queue=${queue.size} sent=${sent.size} unsent=${unsentByCat}"
            )
        }
    }

    /** 文件的「大小|修改时间」签名，变了就说明是另一个文件 */
    private fun sigOf(f: File): String = "${f.length()}|${f.lastModified()}"

    /** 扫目录，把「刚拍完、台账里没有」的文件放进队列 */
    private fun scanNew() {
        val now = System.currentTimeMillis()
        for (d in WATCH_DIRS) {
            val files = File(d).listFiles() ?: continue
            for (f in files) {
                if (!f.isFile) continue
                if (f.extension.lowercase() !in WATCH_EXT) continue
                val path = f.absolutePath
                val size = f.length()
                if (size <= 0L) continue
                if (sent[path] == sigOf(f)) continue      // 传过了，而且没变
                if (queue.containsKey(path)) continue     // 已经排在队里
                if (gaveUp.contains(path)) continue       // 这次运行里已经放弃过
                if (aged.contains(path)) continue         // 早就不是刚拍的，自动上传不管它
                val age = now - f.lastModified()
                if (age > FRESH_MS) {                     // 不是刚拍的：不自动传（台账不记，留着一键上传）
                    aged.add(path)
                    continue
                }
                val prev = pending[path]
                if (prev == null || prev != size) {       // 可能还在写盘，下一轮再看
                    pending[path] = size
                    continue
                }
                pending.remove(path)
                queue[path] = Item(size, false, now + AUTO_WAIT_MS)
                if (queue.size > MAX_QUEUE) {
                    val oldest = queue.keys.first()
                    queue.remove(oldest)
                    lastResult.value = "排队文件太多，最早的一个被放弃"
                }
                android.util.Log.i("AutoSend", "queued $path size=$size")
            }
        }
        queueSize.value = queue.size
    }

    /** 目标电脑上这个文件该放的相对路径（日期 + 类型两级，只在打开日期分夹时带） */
    private fun relFor(f: File, nameOverride: String? = null): String =
        if (dateFolders.value) "${dayOf(f)}/${catOf(f.absolutePath).label}/${nameOverride ?: f.name}" else ""

    /**
     * 5.8：空间相机拍出来的是 PICO 私有 HEIC（带 essential 私有属性），
     * 电脑端标准解码器一律打不开，所以上传前现在头显里转成 jpg。
     * 返回 null 表示「不需要转」或「转不了」，调用方按原文件兜底上传。
     */
    private fun heicToJpg(f: File): File? {
        val ext = f.extension.lowercase()
        if (ext != "heic" && ext != "heif") return null
        val ctx = app ?: return null
        val dir = File(ctx.cacheDir, "heic2jpg")
        if (!dir.isDirectory) dir.mkdirs()
        val out = File(dir, f.name.substringBeforeLast('.') + ".jpg")
        if (out.isFile && out.length() > 0L) return out
        return try {
            val bmp = decodeHeic(f) ?: return null
            // 空间照片可能是左右眼并排的双目图，取左半边当单张，别整张送给电脑/建模
            val single =
                if (bmp.height > 0 && bmp.width.toFloat() / bmp.height.toFloat() > 1.8f)
                    Bitmap.createBitmap(bmp, 0, 0, bmp.width / 2, bmp.height)
                else bmp
            FileOutputStream(out).use { fos ->
                single.compress(Bitmap.CompressFormat.JPEG, 92, fos)
            }
            android.util.Log.i(
                "AutoSend",
                "heic2jpg ok ${f.name} ${bmp.width}x${bmp.height} -> ${single.width}x${single.height} ${out.length() / 1024}KB"
            )
            if (single !== bmp) single.recycle()
            bmp.recycle()
            out
        } catch (e: Throwable) {
            android.util.Log.w("AutoSend", "heic2jpg fail ${f.name}: ${e.javaClass.simpleName} ${e.message}")
            null
        }
    }

    private fun decodeHeic(f: File): Bitmap? {
        // 系统级 HEIF 解码优先走 ImageDecoder（API 28+）
        try {
            val src = ImageDecoder.createSource(f)
            return ImageDecoder.decodeBitmap(src) { decoder, _, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = false
            }
        } catch (e: Throwable) {
            android.util.Log.w("AutoSend", "ImageDecoder fail: ${e.javaClass.simpleName} ${e.message}")
        }
        // 退回 BitmapFactory 再试一次
        try {
            return BitmapFactory.decodeFile(f.absolutePath)
        } catch (e: Throwable) {
            android.util.Log.w("AutoSend", "BitmapFactory fail: ${e.javaClass.simpleName} ${e.message}")
        }
        return null
    }

    /** 网络存储上这个文件该放进的目录 */
    private fun dirFor(st: RemoteTarget, f: File): String =
        if (dateFolders.value) {
            st.dir.trimEnd('/') + "/" + dayOf(f) + "/" + catOf(f.absolutePath).label
        } else {
            st.dir
        }

    /** 把队列里的文件依次推给目标电脑；失败就等下一轮 */
    private fun flushQueue(peer: Peer) {
        val now = System.currentTimeMillis()
        if (now < nextTryAt) return
        var ok0 = 0
        for ((path, item) in queue.entries.toList()) {
            val f = File(path)
            if (!f.isFile) {           // 已被删/移走
                queue.remove(path)
                continue
            }
            // 5.9：空间相机 HEIC 传两份 —— 原图（私有深度数据完整保留，空间信息不丢）
            //       在前，头显内转出的 jpg 预览在后（电脑端没有能解开原图的解码器）
            val jpg = heicToJpg(f)
            var ok: Boolean
            var err: String
            if (jpg != null) {
                val (okRaw, errRaw) = Hub.sendPathBlocking(path, peer, relFor(f))
                if (okRaw) {
                    android.util.Log.i("AutoSend", "原图已送达，接着传预览 ${jpg.name}")
                    val (okPv, errPv) = Hub.sendPathBlocking(jpg.absolutePath, peer, relFor(f, jpg.name))
                    ok = okPv
                    err = errPv
                    if (okPv) android.util.Log.i("AutoSend", "sent-preview ${jpg.name} rel=${relFor(f, jpg.name)}")
                } else {
                    ok = false
                    err = errRaw
                }
            } else {
                val (okRaw, errRaw) = Hub.sendPathBlocking(path, peer, relFor(f))
                ok = okRaw
                err = errRaw
            }
            if (ok) {
                queue.remove(path)
                markSent(path, f)
                if (item.manual) bulkDone.value = bulkDone.value + 1
                ok0++
                lastResult.value = "已上传 ${f.name} → ${peer.name}"
                android.util.Log.i("AutoSend", "sent $path rel=${relFor(f)} manual=${item.manual}")
            } else {
                nextTryAt = now + 15_000
                lastResult.value = "传不过去（${peer.name} 可能不在同一网络）"
                android.util.Log.i("AutoSend", "send failed $path err=$err")
                break
            }
        }
        if (ok0 > 0) saveLedger()
        queueSize.value = queue.size
    }

    /** 把队列里的文件依次传到网络存储 */
    private fun flushQueueStorage(st: RemoteTarget) {
        val now = System.currentTimeMillis()
        if (now < nextTryAt) return
        var ok0 = 0
        for ((path, item) in queue.entries.toList()) {
            val f = File(path)
            if (!f.isFile) {
                queue.remove(path)
                continue
            }
            val fs = uploaderFor(st)
            if (fs == null) {
                nextTryAt = now + 15_000
                lastResult.value = "连不上「${st.name}」"
                break
            }
            val dir = dirFor(st, f)                    // 目录按原始文件的日期/类型算
            val jpg = heicToJpg(f)                     // 空间相机 HEIC → jpg 预览
            var ok: Boolean
            var err: String
            if (jpg != null) {
                val (okRaw, errRaw) = fs.upload(f, dir)          // 原图先传，保空间数据
                if (okRaw) {
                    val (okPv, errPv) = fs.upload(jpg, dir)      // 再传 jpg 预览
                    ok = okPv
                    err = errPv
                    if (okPv) android.util.Log.i("AutoSend", "sent-storage-preview ${jpg.name} -> ${st.name}$dir")
                } else {
                    ok = false
                    err = errRaw
                }
            } else {
                val (okRaw, errRaw) = fs.upload(f, dir)
                ok = okRaw
                err = errRaw
            }
            if (ok) {
                queue.remove(path)
                markSent(path, f)
                if (item.manual) bulkDone.value = bulkDone.value + 1
                ok0++
                lastResult.value = "已上传 ${f.name} → ${st.name}$dir"
                android.util.Log.i("AutoSend", "sent-storage $path -> ${st.name}$dir")
            } else {
                closeUploader()
                nextTryAt = now + 15_000
                lastResult.value = "传「${st.name}」失败：${err.take(60)}"
                android.util.Log.i("AutoSend", "send-storage failed $path err=$err")
                break
            }
        }
        if (ok0 > 0) saveLedger()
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
     * 把 3 天前就存在的文件标成「不做自动上传」（但不写台账，一键上传仍然能传）。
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
            for ((p, _) in alive) {
                val mt = File(p).lastModified()
                if (mt > 0 && mt < keepFrom) {
                    aged.add(p)
                    marked++
                }
            }
            ledgerInited = true
            android.util.Log.i("AutoSend", "ledger migrated: aged=$marked alive=${alive.size}")
        }
        saveLedger()
        android.util.Log.i(
            "AutoSend",
            "ledger ready: sent=${sent.size} alive=${alive.size} dateFolders=${dateFolders.value}"
        )
    }
}
