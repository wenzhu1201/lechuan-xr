package com.wenzhu.picotransferspatial.net

import java.io.File
import java.io.FileInputStream
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.cert.X509Certificate
import java.util.Properties
import java.util.Vector
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody

/** 远程目录里的一个子目录 */
data class RemoteEntry(val name: String, val path: String)

/**
 * 统一的上传目标接口。四种协议各实现一份：
 * WebDAV（HTTP PROPFIND/PUT）、SMB（jcifs-ng）、FTP（commons-net）、SFTP（JSch）。
 */
interface RemoteFs {
    /** 列子目录（path 以 / 开头） */
    fun list(path: String): List<RemoteEntry>

    /** 建目录（已存在不算失败） */
    fun mkdir(path: String): Boolean

    /** 把本地文件传到 remoteDir 下 */
    fun upload(local: File, remoteDir: String): Pair<Boolean, String>

    fun close()
}

fun openRemote(t: RemoteTarget): RemoteFs = when (t.kindEnum) {
    RemoteKind.WEBDAV -> WebDavFs(t)
    RemoteKind.SMB -> SmbFs(t)
    RemoteKind.FTP -> FtpFs(t)
    RemoteKind.SFTP -> SftpFs(t)
}

/** 测试能不能连上、能不能列目录 */
fun remoteTest(t: RemoteTarget): Pair<Boolean, String> {
    return try {
        val fs = openRemote(t)
        try {
            val ls = fs.list("/")
            true to "连接成功，根目录下有 ${ls.size} 个文件夹"
        } finally {
            fs.close()
        }
    } catch (e: Throwable) {
        val m = (e.message ?: e.javaClass.simpleName).take(160)
        false to "连不上：$m"
    }
}

private fun encSeg(s: String): String =
    URLEncoder.encode(s, "UTF-8").replace("+", "%20")

/** 把 /a/b 拼成 /a/b/，便于上传 */
private fun joinDir(d: String): String {
    val x = d.trim()
    if (x.isEmpty()) return "/"
    return x.trimEnd('/') + "/"
}

// ------------------------------------------------------------------ WebDAV

/**
 * WebDAV 客户端。
 * 注意：HttpURLConnection 不允许自定义方法（PROPFIND / MKCOL 会抛 Invalid HTTP method），
 * 所以这里用 OkHttp。https 用宽松证书校验 —— 群晖 / 极空间 / 绿联的内网自签证书很常见。
 */
class WebDavFs(private val t: RemoteTarget) : RemoteFs {

    private val scheme: String
    private val hostPort: String
    private val prefix: String

    private val plain: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    private val insecure: OkHttpClient by lazy {
        val tm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {}
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val sc = SSLContext.getInstance("TLS")
        sc.init(null, arrayOf<TrustManager>(tm), java.security.SecureRandom())
        OkHttpClient.Builder()
            .sslSocketFactory(sc.socketFactory, tm)
            .hostnameVerifier { _, _ -> true }
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    init {
        var s = t.host.trim()
        if (!s.startsWith("http://") && !s.startsWith("https://")) s = "http://$s"
        val u = URL(s)
        scheme = u.protocol
        prefix = u.path.trimEnd('/')
        val p = if (u.port > 0) u.port else t.port
        val isDef = (scheme == "https" && (p == 443 || p == 0)) || (scheme == "http" && (p == 80 || p == 0))
        hostPort = u.host + if (isDef) "" else ":$p"
    }

    private fun urlFor(path: String): String {
        val p = if (path.startsWith("/")) path else "/$path"
        val enc = p.split('/').joinToString("/") { if (it.isEmpty()) "" else encSeg(it) }
        return "$scheme://$hostPort$prefix$enc"
    }

    private fun client(): OkHttpClient = if (scheme == "https") insecure else plain

    private fun build(method: String, path: String, body: RequestBody?): Request {
        val b = Request.Builder().url(urlFor(path)).method(method, body)
        if (t.user.isNotEmpty()) {
            b.header("Authorization", Credentials.basic(t.user, t.pass, Charsets.UTF_8))
        }
        b.header("User-Agent", "LezhuanXR")
        return b.build()
    }

    override fun list(path: String): List<RemoteEntry> {
        val body = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/><d:displayname/></d:prop></d:propfind>"""
        val req = build("PROPFIND", path, body.toRequestBody("application/xml; charset=utf-8".toMediaType()))
            .newBuilder().header("Depth", "1").build()
        val text = client().newCall(req).execute().use { resp ->
            val s = resp.body?.string() ?: ""
            if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code} ${s.take(80)}")
            s
        }
        val self = path.trimEnd('/').ifEmpty { "/" }
        val out = ArrayList<RemoteEntry>()
        val re = Regex("(?is)<(?:[\\w-]+:)?response\\b[^>]*>(.*?)</(?:[\\w-]+:)?response>")
        val reHref = Regex("(?is)<(?:[\\w-]+:)?href\\b[^>]*>(.*?)</(?:[\\w-]+:)?href>")
        for (rm in re.findAll(text)) {
            val block = rm.groupValues[1]
            val href = reHref.find(block)?.groupValues?.get(1)?.trim() ?: continue
            val isDir = Regex("(?is)<(?:[\\w-]+:)?collection\\b").containsMatchIn(block)
            if (!isDir) continue
            val p = relOf(href).trimEnd('/').ifEmpty { "/" }
            if (p == self) continue
            val name = p.substringAfterLast('/')
            if (name.isEmpty()) continue
            out.add(RemoteEntry(name, p))
        }
        out.sortBy { it.name.lowercase() }
        return out
    }

    private fun relOf(hrefRaw: String): String {
        var h = hrefRaw
        if (h.startsWith("http://") || h.startsWith("https://")) h = URL(h).path
        h = try {
            URLDecoder.decode(h, "UTF-8")
        } catch (e: Throwable) {
            h
        }
        if (prefix.isNotEmpty() && h.startsWith(prefix)) h = h.substring(prefix.length)
        if (!h.startsWith("/")) h = "/$h"
        return h
    }

    override fun mkdir(path: String): Boolean {
        return try {
            client().newCall(build("MKCOL", path, null)).execute().use { r ->
                r.isSuccessful || r.code == 405
            }
        } catch (e: Throwable) {
            false
        }
    }

    override fun upload(local: File, remoteDir: String): Pair<Boolean, String> {
        val dir = remoteDir.trimEnd('/').ifEmpty { "" }
        if (dir.isNotEmpty()) ensureDirs(dir)
        val dest = "$dir/${local.name}"
        return try {
            val body = local.asRequestBody("application/octet-stream".toMediaType())
            client().newCall(build("PUT", dest, body)).execute().use { r ->
                if (r.isSuccessful) true to "ok" else false to "HTTP ${r.code}"
            }
        } catch (e: Throwable) {
            false to (e.message ?: "上传失败")
        }
    }

    /** 逐级建目录，已存在会返回 405，忽略 */
    private fun ensureDirs(dir: String) {
        val parts = dir.trim('/').split('/').filter { it.isNotEmpty() }
        var cur = ""
        for (p in parts) {
            cur = "$cur/$p"
            try {
                mkdir(cur)
            } catch (_: Throwable) {
            }
        }
    }

    override fun close() {}
}

// ------------------------------------------------------------------ SMB

class SmbFs(private val t: RemoteTarget) : RemoteFs {

    private val share = t.share.trim().trim('/')

    private val ctx: jcifs.CIFSContext by lazy {
        try {
            java.security.Security.addProvider(org.bouncycastle.jce.provider.BouncyCastleProvider())
        } catch (_: Throwable) {
        }
        val props = Properties(System.getProperties())
        props.setProperty("jcifs.smb.client.minVersion", "SMB1")
        props.setProperty("jcifs.smb.client.maxVersion", "SMB311")
        props.setProperty("jcifs.smb.client.responseTimeout", "20000")
        props.setProperty("jcifs.smb.client.connTimeout", "8000")
        props.setProperty("jcifs.smb.client.soTimeout", "20000")
        props.setProperty("jcifs.netbios.cachePolicy", "120")
        val cfg = jcifs.config.PropertyConfiguration(props)
        var domain: String? = null
        var user = t.user
        val i = user.indexOf('\\')
        if (i > 0) {
            domain = user.substring(0, i)
            user = user.substring(i + 1)
        }
        val auth = if (user.isEmpty()) {
            jcifs.smb.NtlmPasswordAuthenticator(domain, "guest", t.pass)
        } else {
            jcifs.smb.NtlmPasswordAuthenticator(domain, user, t.pass)
        }
        jcifs.context.BaseContext(cfg).withCredentials(auth)
    }

    private fun smbPath(path: String): String {
        val p = if (path.startsWith("/")) path else "/$path"
        return "smb://${t.host}/$share" + joinDir(p)
    }

    override fun list(path: String): List<RemoteEntry> {
        if (share.isEmpty()) throw RuntimeException("没填共享名，例如 photos")
        val f = jcifs.smb.SmbFile(smbPath(path), ctx)
        val arr = f.listFiles() ?: return emptyList()
        val out = ArrayList<RemoteEntry>()
        for (x in arr) {
            if (!x.isDirectory) continue
            val n = x.name.trimEnd('/')
            if (n.isEmpty() || n == "." || n == "..") continue
            out.add(RemoteEntry(n, joinDir(path).trimEnd('/') + "/" + n))
        }
        out.sortBy { it.name.lowercase() }
        return out
    }

    override fun mkdir(path: String): Boolean {
        return try {
            jcifs.smb.SmbFile(smbPath(path), ctx).mkdirs()
            true
        } catch (e: Throwable) {
            false
        }
    }

    override fun upload(local: File, remoteDir: String): Pair<Boolean, String> {
        return try {
            val dir = smbPath(remoteDir)
            val df = jcifs.smb.SmbFile(if (dir.endsWith("/")) dir else "$dir/", ctx)
            if (!df.exists()) df.mkdirs()
            val dst = jcifs.smb.SmbFile(dir.trimEnd('/') + "/" + local.name, ctx)
            jcifs.smb.SmbFileOutputStream(dst).use { out ->
                FileInputStream(local).use { inp -> inp.copyTo(out, 256 * 1024) }
            }
            true to "ok"
        } catch (e: Throwable) {
            false to (e.message ?: "上传失败")
        }
    }

    override fun close() {
        try {
            ctx.close()
        } catch (_: Throwable) {
        }
    }
}

// ------------------------------------------------------------------ FTP

class FtpFs(private val t: RemoteTarget) : RemoteFs {

    private var client: org.apache.commons.net.ftp.FTPClient? = null

    private fun c(): org.apache.commons.net.ftp.FTPClient {
        client?.let { return it }
        val f = org.apache.commons.net.ftp.FTPClient()
        f.connectTimeout = 8000
        f.defaultTimeout = 20000
        try {
            f.setDataTimeout(java.time.Duration.ofSeconds(30))
        } catch (_: Throwable) {
        }
        f.connect(t.host, if (t.port > 0) t.port else 21)
        f.setControlEncoding("UTF-8")
        if (!f.login(t.user.ifEmpty { "anonymous" }, t.pass)) {
            val r = f.replyString ?: "登录失败"
            try {
                f.disconnect()
            } catch (_: Throwable) {
            }
            throw RuntimeException("登录失败：$r")
        }
        f.enterLocalPassiveMode()
        f.setFileType(org.apache.commons.net.ftp.FTP.BINARY_FILE_TYPE)
        client = f
        return f
    }

    private fun ensureDirs(f: org.apache.commons.net.ftp.FTPClient, dir: String) {
        val parts = dir.trim('/').split('/').filter { it.isNotEmpty() }
        var cur = ""
        for (p in parts) {
            cur = "$cur/$p"
            try {
                f.makeDirectory(cur)
            } catch (_: Throwable) {
            }
        }
    }

    override fun list(path: String): List<RemoteEntry> {
        val f = c()
        val arr = f.listFiles(path.ifEmpty { "/" }) ?: return emptyList()
        val out = ArrayList<RemoteEntry>()
        for (x in arr) {
            if (!x.isDirectory) continue
            val n = x.name
            if (n == "." || n == "..") continue
            out.add(RemoteEntry(n, joinDir(path).trimEnd('/') + "/" + n))
        }
        out.sortBy { it.name.lowercase() }
        return out
    }

    override fun mkdir(path: String): Boolean {
        return try {
            val f = c()
            if (f.makeDirectory(path)) {
                true
            } else {
                // 目录已存在时 makeDirectory 返回 550，切进去看得到就算成功
                val pwd = try {
                    f.printWorkingDirectory()
                } catch (e: Throwable) {
                    null
                }
                val ok = f.changeWorkingDirectory(path)
                if (ok && pwd != null) {
                    try {
                        f.changeWorkingDirectory(pwd)
                    } catch (_: Throwable) {
                    }
                }
                ok
            }
        } catch (e: Throwable) {
            false
        }
    }

    override fun upload(local: File, remoteDir: String): Pair<Boolean, String> {
        return try {
            val f = c()
            ensureDirs(f, remoteDir)
            val dir = joinDir(remoteDir)
            FileInputStream(local).use { inp ->
                // storeFile 自己会读完成响应（226），不要再调 completePendingCommand，否则会卡到超时
                val ok = f.storeFile("$dir${local.name}", inp)
                if (ok) true to "ok" else false to (f.replyString ?: "上传失败")
            }
        } catch (e: Throwable) {
            false to (e.message ?: "上传失败")
        }
    }

    override fun close() {
        try {
            client?.logout()
            client?.disconnect()
        } catch (_: Throwable) {
        }
        client = null
    }
}

// ------------------------------------------------------------------ SFTP

class SftpFs(private val t: RemoteTarget) : RemoteFs {

    private var session: com.jcraft.jsch.Session? = null
    private var ch: com.jcraft.jsch.ChannelSftp? = null

    private fun c(): com.jcraft.jsch.ChannelSftp {
        ch?.let { if (it.isConnected) return it }
        val jsch = com.jcraft.jsch.JSch()
        val s = jsch.getSession(t.user, t.host, if (t.port > 0) t.port else 22)
        s.setPassword(t.pass)
        val cfg = Properties()
        cfg["StrictHostKeyChecking"] = "no"
        cfg["PreferredAuthentications"] = "password,keyboard-interactive"
        s.setConfig(cfg)
        s.timeout = 20000
        s.connect(8000)
        val channel = s.openChannel("sftp") as com.jcraft.jsch.ChannelSftp
        channel.connect(8000)
        session = s
        ch = channel
        return channel
    }

    override fun list(path: String): List<RemoteEntry> {
        val channel = c()
        @Suppress("UNCHECKED_CAST")
        val v = channel.ls(path.ifEmpty { "/" }) as Vector<com.jcraft.jsch.ChannelSftp.LsEntry>
        val out = ArrayList<RemoteEntry>()
        for (e in v) {
            if (!e.attrs.isDir) continue
            val n = e.filename
            if (n == "." || n == "..") continue
            out.add(RemoteEntry(n, joinDir(path).trimEnd('/') + "/" + n))
        }
        out.sortBy { it.name.lowercase() }
        return out
    }

    override fun mkdir(path: String): Boolean {
        return try {
            c().mkdir(path)
            true
        } catch (e: Throwable) {
            false
        }
    }

    override fun upload(local: File, remoteDir: String): Pair<Boolean, String> {
        return try {
            val channel = c()
            val parts = remoteDir.trim('/').split('/').filter { it.isNotEmpty() }
            var cur = ""
            for (p in parts) {
                cur = "$cur/$p"
                try {
                    channel.mkdir(cur)
                } catch (_: Throwable) {
                }
            }
            FileInputStream(local).use { inp ->
                channel.put(inp, joinDir(remoteDir) + local.name)
            }
            true to "ok"
        } catch (e: Throwable) {
            false to (e.message ?: "上传失败")
        }
    }

    override fun close() {
        try {
            ch?.disconnect()
            session?.disconnect()
        } catch (_: Throwable) {
        }
        ch = null
        session = null
    }
}
