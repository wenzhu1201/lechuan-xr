package com.wenzhu.picotransferspatial.net

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.net.URLDecoder
import java.util.UUID
import kotlin.concurrent.thread

/** 一台对端设备 */
data class Peer(
    val id: String,
    val name: String,
    val ip: String,
    val port: Int,
    val kind: String,
    var seen: Long = System.currentTimeMillis()
)

/** 一个文件条目（相对保存目录的路径） */
data class FileItem(val name: String, val size: Long, val time: Long)

/** 传输进度 */
data class Progress(val name: String = "", val done: Long = 0, val total: Long = 0)

object Hub {

    const val HTTP_PORT = 8899
    @Volatile
    var httpPort: Int = HTTP_PORT
        private set
    @Volatile
    var portBound: Boolean = false
        private set
    const val DISCOVERY_PORT = 8898
    const val APP_ID = "picotransfer"

    private val main = Handler(Looper.getMainLooper())

    var ctx: Context? = null
        private set
    var selfName: String = "乐传XR"
        private set
    var selfIp: String = "0.0.0.0"
        private set
    var saveDir: File? = null
        private set
    private var selfId: String = UUID.randomUUID().toString()

    val peers = mutableStateListOf<Peer>()
    val files = mutableStateListOf<FileItem>()
    val progress = mutableStateOf(Progress())
    val running = mutableStateOf(false)
    val message = mutableStateOf("")
    val selectedPeer = mutableStateOf<Peer?>(null)
    /** 是否正打开文件选择器（放这里，窗口重建后不丢） */
    val picking = mutableStateOf(false)
    /** 是否正打开文件管理（同上，窗口重建后不丢） */
    val managing = mutableStateOf(false)
    /** 是否正打开「选电脑上的文件夹」 */
    val dirPicking = mutableStateOf(false)

    private var started = false

    fun init(context: Context) {
        if (started) return
        started = true
        ctx = context.applicationContext
        selfName = "乐传XR"
        try {
            selfId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
                ?: UUID.randomUUID().toString()
        } catch (_: Exception) {
        }
        val dir = File(context.getExternalFilesDir(null), "received")
        dir.mkdirs()
        saveDir = dir
        refreshFiles()
        AutoSend.init(context)
        thread(name = "ip-probe") { selfIp = localIp() }
        thread(name = "http") { runHttpServer() }
        thread(name = "discovery") { runDiscovery() }
        thread(name = "expire") {
            while (true) {
                Thread.sleep(2000)
                val now = System.currentTimeMillis()
                main.post {
                    val it = peers.iterator()
                    while (it.hasNext()) {
                        if (now - it.next().seen > 7000) it.remove()
                    }
                    running.value = true
                }
            }
        }
    }

    // ------------------------------------------------------------ 工具

    private fun localIp(): String {
        try {
            val s = DatagramSocket()
            s.connect(InetAddress.getByName("223.5.5.5"), 80)
            val ip = s.localAddress.hostAddress ?: "0.0.0.0"
            s.close()
            return ip
        } catch (_: Exception) {
            return "0.0.0.0"
        }
    }

    fun human(bytes: Long): String {
        var n = bytes.toDouble()
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        for (u in units) {
            if (n < 1024 || u == "TB") {
                return if (u == "B") "${n.toLong()} $u" else String.format("%.1f %s", n, u)
            }
            n /= 1024.0
        }
        return "$bytes B"
    }

    fun refreshFiles() {
        val dir = saveDir ?: return
        val out = ArrayList<FileItem>()
        fun walk(f: File, rel: String) {
            val list = f.listFiles() ?: return
            for (c in list) {
                if (c.name.endsWith(".part")) continue
                val r = if (rel.isEmpty()) c.name else "$rel/${c.name}"
                if (c.isDirectory) walk(c, r) else out.add(FileItem(r, c.length(), c.lastModified()))
            }
        }
        try {
            walk(dir, "")
        } catch (_: Exception) {
        }
        out.sortByDescending { it.time }
        main.post {
            files.clear()
            files.addAll(out.take(200))
        }
    }

    /** 清理相对路径：去掉盘符、.. 和控制字符 */
    fun safeRel(rel: String?): String {
        if (rel.isNullOrBlank()) return ""
        val parts = ArrayList<String>()
        for (seg in rel.replace('\\', '/').trim().trim('/').split('/')) {
            val clean = seg.filter { it.code >= 32 }.trim()
            if (clean.isEmpty() || clean == "." || clean == "..") continue
            parts.add(if (clean.length > 100) clean.substring(0, 100) else clean)
        }
        return parts.joinToString("/")
    }

    fun safeName(name: String?): String {
        if (name.isNullOrBlank()) return "file_${System.currentTimeMillis()}.bin"
        val base = name.replace('\\', '/').substringAfterLast('/').filter { it.code >= 32 }.trim()
        return if (base.isEmpty()) "file_${System.currentTimeMillis()}.bin" else base
    }

    private fun uniqueFile(dir: File, name: String): File {
        dir.mkdirs()
        var f = File(dir, name)
        if (!f.exists()) return f
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0) name.substring(0, dot) else name
        val ext = if (dot > 0) name.substring(dot) else ""
        for (i in 1 until 1000) {
            f = File(dir, "$base($i)$ext")
            if (!f.exists()) return f
        }
        return File(dir, "${base}_${System.currentTimeMillis()}$ext")
    }

    fun resolveLocal(name: String?): File? {
        val rel = safeRel(name)
        if (rel.isEmpty()) return null
        val root = saveDir ?: return null
        val f = File(root, rel.replace("/", File.separator))
        val rootPath = root.canonicalPath
        val p = f.canonicalPath
        return if (p == rootPath || p.startsWith(rootPath + File.separator)) f else null
    }

    // ------------------------------------------------------------ UDP 发现
    private fun runDiscovery() {
        var sock: DatagramSocket? = null
        try {
            sock = DatagramSocket(null)
            sock.reuseAddress = true
            sock.broadcast = true
            sock.bind(InetSocketAddress(DISCOVERY_PORT))
            sock.soTimeout = 2000
        } catch (e: Exception) {
            message.value = "发现端口 $DISCOVERY_PORT 绑定失败：${e.message}（可手动加 IP）"
        }
        val recvThread = thread(name = "udp-recv") {
            val buf = ByteArray(4096)
            while (true) {
                try {
                    val s = sock ?: break
                    val p = DatagramPacket(buf, buf.size)
                    s.receive(p)
                    val text = String(p.data, 0, p.length, Charsets.UTF_8)
                    val o = JSONObject(text)
                    if (o.optString("app") != APP_ID) continue
                    val id = o.optString("id")
                    if (id.isEmpty() || id == selfId) continue
                    val peer = Peer(
                        id, o.optString("name", "设备"), p.address.hostAddress ?: "",
                        o.optInt("port", httpPort), o.optString("kind", "pico")
                    )
                    main.post {
                        val old = peers.firstOrNull { it.id == id }
                        if (old != null) {
                            old.seen = System.currentTimeMillis()
                            // 名字/IP 变了就整个替换，触发 UI 刷新
                            if (old.name != peer.name || old.ip != peer.ip || old.port != peer.port) {
                                val i = peers.indexOf(old)
                                peers[i] = peer
                                if (selectedPeer.value?.id == id) selectedPeer.value = peers[i]
                            }
                        } else {
                            peers.add(peer)
                        }
                    }
                } catch (_: Exception) {
                }
            }
        }
        val sendSock = try {
            DatagramSocket().apply { broadcast = true }
        } catch (_: Exception) {
            null
        }
        while (true) {
            try {
                if (!portBound) {
                    Thread.sleep(500)
                    continue
                }
                val payload = JSONObject()
                    .put("app", APP_ID)
                    .put("id", selfId)
                    .put("name", selfName)
                    .put("port", httpPort)
                    .put("kind", "pico")
                    .toString()
                val data = payload.toByteArray(Charsets.UTF_8)
                val targets = mutableSetOf("255.255.255.255")
                // 同时发到本网段广播地址，跨路由器中继时更稳
                val ip = selfIp
                if (ip.count { it == '.' } == 3) {
                    targets.add(ip.substring(0, ip.lastIndexOf('.')) + ".255")
                }
                for (t in targets) {
                    try {
                        sendSock?.send(DatagramPacket(data, data.size, InetAddress.getByName(t), DISCOVERY_PORT))
                    } catch (_: Exception) {
                    }
                }
                Thread.sleep(2000)
            } catch (_: Exception) {
                Thread.sleep(2000)
            }
        }
    }

    // ------------------------------------------------------------ HTTP 服务
    // 8899 被旧 2D 版占用时自动退到 8890/8891…（广播里带真实端口，电脑端照常发现）
    private fun runHttpServer() {
        val candidates = intArrayOf(HTTP_PORT, 8890, 8891, 8892, 8893)
        for (p in candidates) {
            try {
                val ss = ServerSocket(p)
                httpPort = p
                portBound = true
                if (p != HTTP_PORT) message.value = "8899 被占用，已改用端口 $p（功能一样）"
                ss.use {
                    while (true) {
                        val c = ss.accept()
                        thread { handle(c) }
                    }
                }
                return
            } catch (e: Exception) {
                continue
            }
        }
        message.value = "8899～8893 都占用了，接收没启动"
    }

    private class Req(
        val method: String,
        val path: String,
        val query: Map<String, String>,
        val headers: Map<String, String>,
        val input: InputStream,
        val out: OutputStream
    )

    private fun handle(client: Socket) {
        try {
            client.soTimeout = 600000
            val input = BufferedInputStream(client.getInputStream())
            val out = client.getOutputStream()
            val reqLine = readLine(input) ?: return
            val parts = reqLine.split(" ")
            if (parts.size < 2) return
            val method = parts[0].uppercase()
            val target = parts[1]
            val headers = HashMap<String, String>()
            while (true) {
                val line = readLine(input) ?: break
                if (line.isEmpty()) break
                val i = line.indexOf(':')
                if (i > 0) headers[line.substring(0, i).trim().lowercase()] = line.substring(i + 1).trim()
            }
            val qIndex = target.indexOf('?')
            val path = if (qIndex >= 0) target.substring(0, qIndex) else target
            val query = HashMap<String, String>()
            if (qIndex >= 0) {
                for (kv in target.substring(qIndex + 1).split('&')) {
                    if (kv.isEmpty()) continue
                    val i = kv.indexOf('=')
                    val k = if (i >= 0) kv.substring(0, i) else kv
                    val v = if (i >= 0) kv.substring(i + 1) else ""
                    query[dec(k)] = dec(v)
                }
            }
            val req = Req(method, path, query, headers, input, out)
            route(req)
        } catch (_: Exception) {
        } finally {
            try {
                client.close()
            } catch (_: Exception) {
            }
        }
    }

    private fun dec(s: String): String = try {
        URLDecoder.decode(s, "UTF-8")
    } catch (_: Exception) {
        s
    }

    private fun readLine(input: InputStream): String? {
        val sb = StringBuilder()
        var b = input.read()
        if (b == -1) return null
        while (b != -1 && b != '\n'.code) {
            if (b != '\r'.code) sb.append(b.toChar())
            b = input.read()
        }
        return sb.toString()
    }

    private fun route(req: Req) {
        when {
            req.method == "GET" && (req.path == "/" || req.path == "/index.html") ->
                sendText(req, 200, "text/html; charset=utf-8", INDEX_HTML)

            req.method == "GET" && req.path == "/api/ping" ->
                sendText(req, 200, "application/json", "{\"ok\":true,\"app\":\"$APP_ID\"}")

            req.method == "GET" && req.path == "/api/state" -> sendText(req, 200, "application/json", stateJson())

            req.method == "GET" && req.path == "/api/info" -> sendText(
                req, 200, "application/json",
                JSONObject().put("app", APP_ID).put("name", selfName).put("port", httpPort)
                    .put("ip", selfIp).put("files", filesJson()).toString()
            )

            req.method == "GET" && (req.path == "/download" || req.path == "/dl") ->
                serveFile(req, req.query["name"])

            req.method == "GET" && req.path == "/api/peerfiles" -> {
                val ip = req.query["ip"] ?: ""
                val port = req.query["port"]?.toIntOrNull() ?: httpPort
                try {
                    val info = httpGet("http://$ip:$port/api/info")
                    val o = JSONObject(info)
                    sendText(
                        req, 200, "application/json",
                        JSONObject().put("ok", true).put("files", o.optJSONArray("files") ?: JSONArray())
                            .put("name", o.optString("name")).toString()
                    )
                } catch (e: Exception) {
                    sendText(req, 502, "application/json", JSONObject().put("ok", false).put("error", e.message ?: "连接失败").toString())
                }
            }

            req.method == "GET" && req.path == "/api/peerfile" -> pullPeer(req)

            req.method == "GET" && req.path == "/api/delfile" -> {
                val f = resolveLocal(req.query["name"])
                val ok = f != null && f.isFile && f.delete()
                refreshFiles()
                sendText(req, 200, "application/json", JSONObject().put("ok", ok).toString())
            }

            (req.method == "PUT" || req.method == "POST") && (req.path == "/upload" || req.path == "/api/upload") ->
                receive(req)

            req.method == "POST" && req.path == "/api/send" -> relay(req)

            // 无界面调用：推本机任意绝对路径文件（file 用绝对路径）
            req.method == "POST" && req.path == "/api/sendfile" -> {
                val p = dec(req.query["file"] ?: "")
                val ip = req.query["ip"] ?: ""
                val port = req.query["port"]?.toIntOrNull() ?: httpPort
                val f = File(p)
                if (p.isEmpty() || ip.isEmpty() || !f.isFile) {
                    sendText(req, 400, "application/json", "{\"ok\":false,\"error\":\"缺 file/ip 或文件不存在\"}")
                } else {
                    val (ok, err) = pushFileBlocking(f, f.name, ip, port)
                    if (ok) sendText(req, 200, "application/json", JSONObject().put("ok", true).put("name", f.name).toString())
                    else sendText(req, 502, "application/json", JSONObject().put("ok", false).put("error", err).toString())
                }
            }
            // 无界面调用：把扫描到的第 N 个本机媒体推给某台设备
            req.method == "POST" && req.path == "/api/sendmedia" -> {
                val kind = req.query["kind"] ?: "video"
                val idx = req.query["index"]?.toIntOrNull() ?: 0
                val ip = req.query["ip"] ?: ""
                val port = req.query["port"]?.toIntOrNull() ?: httpPort
                val list = if (kind == "image") LocalFiles.images else LocalFiles.videos
                val item = list.getOrNull(idx)
                if (item == null || ip.isEmpty()) {
                    sendText(req, 400, "application/json", "{\"ok\":false,\"error\":\"没有这个文件或没指定 ip\"}")
                } else {
                    val (ok, err) = pushUriBlocking(item, ip, port)
                    if (ok) sendText(req, 200, "application/json", JSONObject().put("ok", true).put("name", item.name).toString())
                    else sendText(req, 502, "application/json", JSONObject().put("ok", false).put("error", err).toString())
                }
            }
            req.method == "POST" && req.path == "/api/sendlocal" -> {
                val name = dec(req.query["file"] ?: "")
                val ip = req.query["ip"] ?: ""
                val port = req.query["port"]?.toIntOrNull() ?: httpPort
                if (name.isEmpty() || ip.isEmpty()) {
                    sendText(req, 400, "application/json", "{\"ok\":false,\"error\":\"缺 file 或 ip\"}")
                } else {
                    val (ok, err) = pushBlocking(FileItem(name, 0L, 0L), ip, port)
                    main.post {
                        progress.value = Progress()
                        message.value = if (ok) "已发送 $name 到 $ip" else "发送失败：$err"
                    }
                    if (ok) sendText(req, 200, "application/json", "{\"ok\":true}")
                    else sendText(req, 502, "application/json", JSONObject().put("ok", false).put("error", err).toString())
                }
            }

            else -> sendText(req, 404, "text/plain; charset=utf-8", "not found")
        }
    }

    private fun filesJson(): JSONArray {
        val arr = JSONArray()
        for (f in files) {
            arr.put(JSONObject().put("name", f.name).put("size", f.size).put("time", f.time))
        }
        return arr
    }

    private fun stateJson(): String {
        val dir = saveDir
        val arr = JSONArray()
        for (p in peers) {
            arr.put(JSONObject().put("id", p.id).put("name", p.name).put("ip", p.ip).put("port", p.port).put("kind", p.kind))
        }
        return JSONObject()
            .put("name", selfName)
            .put("ip", selfIp)
            .put("port", httpPort)
            .put("dir", dir?.absolutePath ?: "")
            .put("free", dir?.usableSpace ?: 0L)
            .put("total", dir?.totalSpace ?: 0L)
            .put("peers", arr)
            .put("files", filesJson())
            .put("xfer", JSONObject().put("name", progress.value.name).put("done", progress.value.done).put("total", progress.value.total))
            .toString()
    }

    private fun sendText(req: Req, code: Int, ctype: String, body: String) {
        val data = body.toByteArray(Charsets.UTF_8)
        val head = "HTTP/1.1 $code OK\r\nContent-Type: $ctype\r\nContent-Length: ${data.size}\r\n" +
            "Access-Control-Allow-Origin: *\r\nCache-Control: no-store\r\nConnection: close\r\n\r\n"
        req.out.write(head.toByteArray(Charsets.UTF_8))
        req.out.write(data)
        req.out.flush()
    }

    private fun serveFile(req: Req, name: String?) {
        val f = resolveLocal(name)
        if (f == null || !f.isFile) {
            sendText(req, 404, "text/plain; charset=utf-8", "nf")
            return
        }
        val head = "HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${f.length()}\r\n" +
            "Content-Disposition: attachment; filename*=UTF-8''${urlEnc(f.name)}\r\nConnection: close\r\n\r\n"
        req.out.write(head.toByteArray(Charsets.UTF_8))
        f.inputStream().use { it.copyTo(req.out, 256 * 1024) }
        req.out.flush()
    }

    private fun urlEnc(s: String): String = try {
        java.net.URLEncoder.encode(s, "UTF-8").replace("+", "%20")
    } catch (_: Exception) {
        s
    }

    /** 接收上传（带 X-Relpath 时保留子目录） */
    private fun receive(req: Req) {
        val length = req.headers["content-length"]?.toLongOrNull() ?: 0L
        val relHeader = dec(req.headers["x-relpath"] ?: req.query["rel"] ?: "")
        val rel = safeRel(relHeader)
        val root = saveDir ?: return
        val target: File = if (rel.isNotEmpty()) {
            val segs = rel.split("/")
            val sub = if (segs.size > 1) File(root, segs.subList(0, segs.size - 1).joinToString(File.separator)) else root
            uniqueFile(sub, safeName(segs.last()))
        } else {
            uniqueFile(root, safeName(dec(req.headers["x-filename"] ?: req.query["name"] ?: "")))
        }
        val relName = target.absolutePath.removePrefix(root.absolutePath).trimStart(File.separatorChar)
        main.post { progress.value = Progress(relName, 0, length) }
        val tmp = File(target.absolutePath + ".part")
        var got = 0L
        try {
            FileOutputStream(tmp).use { fos ->
                val buf = ByteArray(256 * 1024)
                while (got < length) {
                    val n = req.input.read(buf, 0, minOf(buf.size.toLong(), length - got).toInt())
                    if (n <= 0) break
                    fos.write(buf, 0, n)
                    got += n
                    main.post { progress.value = Progress(relName, got, length) }
                }
            }
        } catch (e: Exception) {
            tmp.delete()
            sendText(req, 500, "application/json", JSONObject().put("ok", false).put("error", e.message ?: "写入失败").toString())
            main.post { progress.value = Progress() }
            return
        }
        if (got == 0L) {
            tmp.delete()
            sendText(req, 400, "application/json", JSONObject().put("ok", false).put("error", "空文件").toString())
            main.post { progress.value = Progress() }
            return
        }
        tmp.renameTo(target)
        refreshFiles()
        main.post {
            progress.value = Progress()
            message.value = "收到 $relName（${human(got)}）"
        }
        sendText(
            req, 200, "application/json",
            JSONObject().put("ok", true).put("name", relName).put("size", got).toString()
        )
    }

    /** 把浏览器发来的流转给对端（电脑↔电脑，或本机页面转发） */
    private fun relay(req: Req) {
        val ip = req.query["ip"] ?: ""
        val port = req.query["port"]?.toIntOrNull() ?: httpPort
        val length = req.headers["content-length"]?.toLongOrNull() ?: 0L
        val rel = safeRel(dec(req.headers["x-relpath"] ?: ""))
        var name = dec(headers(req, "x-filename") ?: "file.bin")
        if (rel.isNotEmpty()) name = rel.substringAfterLast('/')
        if (ip.isEmpty()) {
            sendText(req, 400, "application/json", "{\"ok\":false,\"error\":\"没有指定目标设备\"}")
            return
        }
        try {
            val sock = Socket()
            sock.connect(InetSocketAddress(ip, port), 5000)
            sock.soTimeout = 600000
            val os = sock.getOutputStream()
            val target = "/upload?name=${urlEnc(name)}" + if (rel.isNotEmpty()) "&rel=${urlEnc(rel)}" else ""
            val sb = StringBuilder()
            sb.append("PUT $target HTTP/1.1\r\n")
            sb.append("Host: $ip:$port\r\n")
            sb.append("X-Filename: ${urlEnc(name)}\r\n")
            if (rel.isNotEmpty()) sb.append("X-Relpath: ${urlEnc(rel)}\r\n")
            sb.append("Content-Type: application/octet-stream\r\n")
            sb.append("Content-Length: $length\r\nConnection: close\r\n\r\n")
            os.write(sb.toString().toByteArray(Charsets.UTF_8))
            var got = 0L
            val buf = ByteArray(256 * 1024)
            var ok = true
            while (got < length) {
                val n = req.input.read(buf, 0, minOf(buf.size.toLong(), length - got).toInt())
                if (n <= 0) {
                    ok = false
                    break
                }
                os.write(buf, 0, n)
                got += n
            }
            os.flush()
            val respText = try {
                sock.getInputStream().bufferedReader(Charsets.UTF_8).readText()
            } catch (_: Exception) {
                ""
            }
            sock.close()
            if (ok) {
                sendText(req, 200, "application/json", JSONObject().put("ok", true).put("info", respText).toString())
            } else {
                sendText(req, 502, "application/json", "{\"ok\":false,\"error\":\"上传中断\"}")
            }
        } catch (e: Exception) {
            sendText(req, 502, "application/json", JSONObject().put("ok", false).put("error", "连接失败：${e.message}").toString())
        }
    }

    private fun headers(req: Req, key: String) = req.headers[key]

    private fun pullPeer(req: Req) {
        val ip = req.query["ip"] ?: ""
        val port = req.query["port"]?.toIntOrNull() ?: httpPort
        val name = req.query["name"] ?: ""
        if (ip.isEmpty() || name.isEmpty()) {
            sendText(req, 400, "text/plain; charset=utf-8", "bad")
            return
        }
        val root = saveDir ?: return
        val rel = safeRel(name)
        val segs = rel.split("/")
        val sub = if (segs.size > 1) File(root, segs.subList(0, segs.size - 1).joinToString(File.separator)) else root
        val target = uniqueFile(sub, safeName(segs.last()))
        val relName = target.absolutePath.removePrefix(root.absolutePath).trimStart(File.separatorChar)
        try {
            val conn = URL("http://$ip:$port/download?name=${urlEnc(name)}").openConnection() as HttpURLConnection
            conn.connectTimeout = 8000
            conn.readTimeout = 600000
            if (conn.responseCode != 200) {
                sendText(req, 404, "text/plain; charset=utf-8", "对方没有这个文件")
                return
            }
            val total = conn.contentLengthLong
            main.post { progress.value = Progress(relName, 0, if (total > 0) total else 0) }
            var got = 0L
            conn.inputStream.use { ins ->
                FileOutputStream(target).use { fos ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val n = ins.read(buf)
                        if (n <= 0) break
                        fos.write(buf, 0, n)
                        got += n
                        main.post { progress.value = Progress(relName, got, if (total > 0) total else got) }
                    }
                }
            }
            conn.disconnect()
            refreshFiles()
            main.post {
                progress.value = Progress()
                message.value = "已拉取 $relName（${human(got)}）"
            }
            sendText(req, 200, "application/json", JSONObject().put("ok", true).put("name", relName).toString())
        } catch (e: Exception) {
            target.delete()
            main.post { progress.value = Progress() }
            sendText(req, 502, "application/json", JSONObject().put("ok", false).put("error", e.message ?: "拉取失败").toString())
        }
    }

    /** 本机把已有文件推送到对端（后台线程） */
    fun sendFileTo(file: FileItem, peer: Peer, onDone: (Boolean, String) -> Unit) {
        thread(name = "send-${file.name}") {
            val (ok, err) = pushBlocking(file, peer.ip, peer.port)
            if (ok) {
                main.post {
                    progress.value = Progress()
                    message.value = "已发送 ${file.name} 到 ${peer.name}"
                }
                onDone(true, "")
            } else {
                main.post {
                    progress.value = Progress()
                    message.value = "发送失败：$err"
                }
                onDone(false, err)
            }
        }
    }

    /** 同步推送，供接口调用（必须在处理线程内同步返回，不能异步回调） */
    private fun pushBlocking(file: FileItem, ip: String, port: Int): Pair<Boolean, String> {
        val src = resolveLocal(file.name) ?: return false to "文件不存在"
        if (!src.isFile) return false to "文件不存在"
        try {
            val sock = Socket()
            sock.connect(InetSocketAddress(ip, port), 5000)
            sock.soTimeout = 600000
            val os = sock.getOutputStream()
            val length = src.length()
            val rel = safeRel(file.name)
            val baseName = if (rel.isNotEmpty()) rel.substringAfterLast('/') else src.name
            val relQ = if (rel.isNotEmpty() && rel != baseName) "&rel=${urlEnc(rel)}" else ""
            val sb = StringBuilder()
            sb.append("PUT /upload?name=${urlEnc(baseName)}$relQ HTTP/1.1\r\n")
            sb.append("Host: $ip:$port\r\n")
            sb.append("X-Filename: ${urlEnc(baseName)}\r\n")
            if (relQ.isNotEmpty()) sb.append("X-Relpath: ${urlEnc(rel)}\r\n")
            sb.append("Content-Type: application/octet-stream\r\n")
            sb.append("Content-Length: $length\r\nConnection: close\r\n\r\n")
            os.write(sb.toString().toByteArray(Charsets.UTF_8))
            var got = 0L
            src.inputStream().use { ins ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    os.write(buf, 0, n)
                    got += n
                    main.post { progress.value = Progress(file.name, got, length) }
                }
            }
            os.flush()
            sock.getInputStream().bufferedReader(Charsets.UTF_8).readText()
            sock.close()
            return true to ""
        } catch (e: Exception) {
            return false to (e.message ?: "失败")
        }
    }

    /** 从本机相册/录屏里挑的文件，直接推给电脑 */
    fun sendUriTo(item: LocalItem, peer: Peer, onDone: (Boolean, String) -> Unit) {
        thread(name = "send-uri-${item.name}") {
            val (ok, err) = pushUriBlocking(item, peer.ip, peer.port)
            main.post {
                progress.value = Progress()
                message.value = if (ok) "已发送 ${item.name} 到 ${peer.name}" else "发送失败：$err"
            }
            onDone(ok, err)
        }
    }

    private fun pushUriBlocking(item: LocalItem, ip: String, port: Int): Pair<Boolean, String> {
        val c = ctx ?: return false to "未初始化"
        val name = safeName(item.name)
        var length = item.size
        var tmp: File? = null
        // 拿不到大小就先落到缓存文件里，避免对端 Content-Length 不准
        if (length <= 0) {
            try {
                val f = File(c.cacheDir, "pick_${System.currentTimeMillis()}_$name")
                c.contentResolver.openInputStream(Uri.parse(item.uri))?.use { ins ->
                    f.outputStream().use { os -> ins.copyTo(os, 256 * 1024) }
                } ?: return false to "打不开文件"
                tmp = f
                length = f.length()
            } catch (e: Exception) {
                tmp?.delete()
                return false to (e.message ?: "读取失败")
            }
        }
        try {
            val sock = Socket()
            sock.connect(InetSocketAddress(ip, port), 5000)
            sock.soTimeout = 600000
            val os = sock.getOutputStream()
            val sb = StringBuilder()
            sb.append("PUT /upload?name=${urlEnc(name)} HTTP/1.1\r\n")
            sb.append("Host: $ip:$port\r\n")
            sb.append("X-Filename: ${urlEnc(name)}\r\n")
            sb.append("Content-Type: application/octet-stream\r\n")
            sb.append("Content-Length: $length\r\nConnection: close\r\n\r\n")
            os.write(sb.toString().toByteArray(Charsets.UTF_8))
            var got = 0L
            val src = tmp?.inputStream() ?: c.contentResolver.openInputStream(Uri.parse(item.uri))
            src?.use { ins ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    os.write(buf, 0, n)
                    got += n
                    main.post { progress.value = Progress(item.name, got, length) }
                }
            } ?: return false to "打不开文件"
            os.flush()
            sock.getInputStream().bufferedReader(Charsets.UTF_8).readText()
            sock.close()
            tmp?.delete()
            main.post { message.value = "已发送 ${item.name}（${human(got)}）" }
            return true to ""
        } catch (e: Exception) {
            tmp?.delete()
            return false to (e.message ?: "失败")
        }
    }

    /** 同步推一个本地路径（给自动上传用，调用方在自己的线程里等结果） */
    /** rel 非空时按「子目录/文件名」落到电脑保存目录下（如 "2026-12-21/xxx.jpg"） */
    fun sendPathBlocking(
        path: String,
        peer: Peer,
        rel: String = "",
        nameOverride: String? = null
    ): Pair<Boolean, String> {
        val f = File(path)
        return pushFileBlocking(f, nameOverride ?: f.name, peer.ip, peer.port, rel)
    }

    /** 把本机任意路径的文件（文档/Apk/模型/录屏…）推给电脑 */
    fun sendPathTo(path: String, peer: Peer, onDone: (Boolean, String) -> Unit) {
        thread(name = "send-path") {
            val f = File(path)
            val (ok, err) = pushFileBlocking(f, f.name, peer.ip, peer.port)
            main.post {
                progress.value = Progress()
                message.value = if (ok) "已发送 ${f.name} 到 ${peer.name}" else "发送失败：$err"
            }
            onDone(ok, err)
        }
    }

    /** 批量发多个文件给同一台设备 */
    fun sendPathsTo(paths: List<String>, peer: Peer, onDone: (Boolean, String) -> Unit) {
        if (paths.isEmpty()) {
            onDone(false, "没有选中文件")
            return
        }
        thread(name = "send-paths") {
            var okCount = 0
            var firstErr = ""
            for (p in paths) {
                val f = File(p)
                if (!f.isFile) continue
                val (ok, err) = pushFileBlocking(f, f.name, peer.ip, peer.port)
                if (ok) okCount++ else if (firstErr.isEmpty()) firstErr = err
            }
            main.post {
                progress.value = Progress()
                message.value = if (firstErr.isEmpty()) "已发送 $okCount 个文件到 ${peer.name}"
                else "发送中断：$firstErr（成功 $okCount 个）"
            }
            onDone(firstErr.isEmpty(), firstErr)
        }
    }

    private fun pushFileBlocking(
        src: File,
        baseName: String,
        ip: String,
        port: Int,
        rel: String = ""
    ): Pair<Boolean, String> {
        if (!src.isFile) return false to "不是文件"
        try {
            val sock = Socket()
            sock.connect(InetSocketAddress(ip, port), 5000)
            sock.soTimeout = 600000
            val os = sock.getOutputStream()
            val length = src.length()
            val sb = StringBuilder()
            sb.append("PUT /upload?name=${urlEnc(baseName)} HTTP/1.1\r\n")
            sb.append("Host: $ip:$port\r\n")
            sb.append("X-Filename: ${urlEnc(baseName)}\r\n")
            if (rel.isNotEmpty()) sb.append("X-Relpath: ${urlEnc(rel)}\r\n")
            sb.append("Content-Type: application/octet-stream\r\n")
            sb.append("Content-Length: $length\r\nConnection: close\r\n\r\n")
            os.write(sb.toString().toByteArray(Charsets.UTF_8))
            var got = 0L
            src.inputStream().use { ins ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = ins.read(buf)
                    if (n <= 0) break
                    os.write(buf, 0, n)
                    got += n
                    main.post { progress.value = Progress(baseName, got, length) }
                }
            }
            os.flush()
            sock.getInputStream().bufferedReader(Charsets.UTF_8).readText()
            sock.close()
            return true to ""
        } catch (e: Exception) {
            return false to (e.message ?: "失败")
        }
    }

    private fun httpGet(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 6000
        conn.readTimeout = 6000
        return conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
    }

    private const val INDEX_HTML = """<!doctype html><meta charset="utf-8">
<title>乐传XR</title>
<body style="font-family:sans-serif;background:#141519;color:#eee;padding:24px">
<h2>乐传XR · Android Spatial</h2>
<p>这台设备在 http://<span id="ip"></span>:8899 上等你传文件。</p>
<p>在电脑端的「Pico传输助手」页面里直接拖文件过来即可；或在电脑端手动添加本机 IP。</p>
<script>document.getElementById('ip').textContent=location.hostname;</script>
</body>"""
}

