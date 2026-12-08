package com.teest.filebrowser.network

import android.net.Uri
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedReader
import java.io.Closeable
import java.io.IOException
import java.io.InputStreamReader
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager
import javax.xml.parsers.DocumentBuilderFactory
import com.jcraft.jsch.ChannelSftp
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import com.hierynomus.msdtyp.AccessMask
import com.hierynomus.msfscc.FileAttributes
import com.hierynomus.mssmb2.SMB2CreateDisposition
import com.hierynomus.mssmb2.SMB2ShareAccess
import com.hierynomus.smbj.SMBClient
import com.hierynomus.smbj.auth.AuthenticationContext
import com.hierynomus.smbj.connection.Connection
import com.hierynomus.smbj.session.Session as SmbSession
import com.hierynomus.smbj.share.DiskShare

class RemoteFile(val name: String, val path: String, val dir: Boolean, val size: Long)

class Conn(
    val id: String, val name: String, val type: String /* ftp, ftps, sftp, smb, webdav */, val host: String, val port: Int,
    val user: String, val pass: String, val path: String, val trustAll: Boolean = false,
)

interface Remote : Closeable {
    fun list(path: String): List<RemoteFile>
    fun download(path: String, out: OutputStream)
}

fun openRemote(c: Conn): Remote = when (c.type) {
    "ftp", "ftps" -> Ftp(c).also { it.connect() }
    "sftp" -> Sftp(c)
    "smb" -> Smb(c)
    else -> Dav(c)
}

/** Accepts every certificate (for servers with a self-signed one). Only used when the user ticked the box. */
private fun trustAllContext(): SSLContext = SSLContext.getInstance("TLS").apply {
    init(null, arrayOf<TrustManager>(object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>?, authType: String?) {}
        override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>?, authType: String?) {}
        override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
    }), null)
}

/** Start folder of a connection. */
fun startPath(c: Conn): String = when (c.type) {
    "ftp", "ftps" -> c.path.ifEmpty { "/" }
    "sftp" -> c.path.ifEmpty { "." }
    "smb" -> c.path.trim('/', '\\')
    else -> runCatching { java.net.URI(davUrl(c)).rawPath.ifEmpty { "/" } }.getOrDefault("/")
}

fun davUrl(c: Conn): String = c.host.trim().let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }

private fun sorted(l: List<RemoteFile>) = l.sortedWith(compareByDescending<RemoteFile> { it.dir }.thenBy { it.name.lowercase() })

/** Minimal FTP client (passive mode). Type "ftps" = encrypted: explicit (AUTH TLS), or implicit when the port is 990. */
class Ftp(private val c: Conn) : Remote {
    private var sock = Socket()
    private lateinit var rd: BufferedReader
    private lateinit var wr: OutputStream
    private val secure = c.type == "ftps"
    private val factory: SSLSocketFactory by lazy { if (c.trustAll) trustAllContext().socketFactory else SSLSocketFactory.getDefault() as SSLSocketFactory }

    private fun tls(plain: Socket): SSLSocket =
        (factory.createSocket(plain, c.host.trim(), plain.port, true) as SSLSocket).also { it.useClientMode = true; it.startHandshake() }

    private fun streams() {
        rd = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
        wr = sock.getOutputStream()
    }

    private fun reply(): Pair<Int, String> {
        var line = rd.readLine() ?: throw IOException("Verbindung getrennt")
        val code = line.take(3).toIntOrNull() ?: throw IOException(line)
        if (line.length > 3 && line[3] == '-') {
            while (true) {
                val l = rd.readLine() ?: break
                if (l.startsWith("$code ")) { line = l; break }
            }
        }
        return code to line
    }

    private fun cmd(s: String): Pair<Int, String> {
        wr.write((s + "\r\n").toByteArray(Charsets.UTF_8)); wr.flush()
        return reply()
    }

    fun connect() {
        val port = if (c.port > 0) c.port else if (secure) 990 else 21
        sock.connect(InetSocketAddress(c.host.trim(), port), 10000)
        sock.soTimeout = 20000
        if (secure && port == 990) { sock = tls(sock); streams(); reply() }   // implicit TLS
        else {
            streams()
            reply()
            if (secure) {
                if (cmd("AUTH TLS").first != 234) throw IOException("Der Server unterstützt kein FTPS")
                sock = tls(sock); streams()
            }
        }
        var r = cmd("USER " + c.user.ifEmpty { "anonymous" })
        if (r.first == 331) r = cmd("PASS " + c.pass)
        if (r.first != 230) throw IOException("Anmeldung fehlgeschlagen")
        if (secure) { cmd("PBSZ 0"); cmd("PROT P") }
        cmd("OPTS UTF8 ON")
        cmd("TYPE I")
    }

    private fun protect(ds: Socket): Socket = if (secure) tls(ds) else ds

    private fun dataSocket(): Socket {
        val r = cmd("PASV")
        if (r.first != 227) throw IOException("Passiver Modus nicht möglich")
        val m = Regex("(\\d+),(\\d+),(\\d+),(\\d+),(\\d+),(\\d+)").find(r.second) ?: throw IOException(r.second)
        val port = m.groupValues[5].toInt() * 256 + m.groupValues[6].toInt()
        return Socket().also { it.connect(InetSocketAddress(c.host.trim(), port), 10000); it.soTimeout = 20000 }
    }

    private fun listing(path: String, verb: String): String? {
        val ds = dataSocket()
        val r = cmd("$verb $path")
        if (r.first !in 100..199) { ds.close(); return null }
        val pd = protect(ds)
        val text = pd.getInputStream().bufferedReader(Charsets.UTF_8).readText()
        pd.close()
        reply()
        return text
    }

    override fun list(path: String): List<RemoteFile> {
        val base = path.trimEnd('/')
        val out = ArrayList<RemoteFile>()
        val mlsd = listing(path.ifEmpty { "/" }, "MLSD")
        if (mlsd != null) {
            for (line in mlsd.lines()) {
                val sp = line.indexOf(' ')
                if (sp < 0) continue
                val facts = line.substring(0, sp).split(';').filter { it.contains('=') }.associate { it.substringBefore('=').lowercase() to it.substringAfter('=') }
                val name = line.substring(sp + 1).trim()
                val type = facts["type"]?.lowercase()
                if (name.isEmpty() || name == "." || name == ".." || type == "cdir" || type == "pdir") continue
                out.add(RemoteFile(name, "$base/$name", type == "dir", facts["size"]?.toLongOrNull() ?: 0L))
            }
        } else {
            val txt = listing(path.ifEmpty { "/" }, "LIST") ?: throw IOException("Ordner kann nicht gelesen werden")
            val re = Regex("^([\\-dl])\\S*\\s+\\d+\\s+\\S+\\s+\\S+\\s+(\\d+)\\s+\\S+\\s+\\S+\\s+\\S+\\s+(.+)$")
            for (line in txt.lines()) {
                val m = re.find(line.trimEnd()) ?: continue
                val name = m.groupValues[3].substringBefore(" -> ")
                if (name == "." || name == "..") continue
                out.add(RemoteFile(name, "$base/$name", m.groupValues[1] != "-" && m.groupValues[1] != "l" || m.groupValues[1] == "d", m.groupValues[2].toLongOrNull() ?: 0L))
            }
        }
        return sorted(out)
    }

    override fun download(path: String, out: OutputStream) {
        val ds = dataSocket()
        val r = cmd("RETR $path")
        if (r.first !in 100..199) { ds.close(); throw IOException(r.second) }
        val pd = protect(ds)
        pd.getInputStream().use { it.copyTo(out) }
        pd.close()
        reply()
    }

    override fun close() {
        runCatching { cmd("QUIT") }
        runCatching { sock.close() }
    }
}

/** WebDAV (Nextcloud, ownCloud, many NAS) over HTTP(S). */
class Dav(private val c: Conn) : Remote {
    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).apply {
        if (c.trustAll) {
            val ctx = trustAllContext()
            val tm = object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>?, authType: String?) {}
                override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>?, authType: String?) {}
                override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = emptyArray()
            }
            sslSocketFactory(ctx.socketFactory, tm)
            hostnameVerifier { _, _ -> true }
        }
    }.build()
    private val u = java.net.URI(davUrl(c))
    private val base = u.scheme + "://" + u.authority
    private val auth = if (c.user.isNotEmpty()) Credentials.basic(c.user, c.pass) else null

    private fun req(path: String): Request.Builder =
        Request.Builder().url(base + path).apply { auth?.let { header("Authorization", it) } }

    override fun list(path: String): List<RemoteFile> {
        val body = "<?xml version=\"1.0\"?><d:propfind xmlns:d=\"DAV:\"><d:prop><d:resourcetype/><d:getcontentlength/></d:prop></d:propfind>"
        val rq = req(path).method("PROPFIND", body.toRequestBody("application/xml".toMediaType())).header("Depth", "1").build()
        client.newCall(rq).execute().use { resp ->
            if (resp.code == 401) throw IOException("Anmeldung fehlgeschlagen")
            if (resp.code != 200 && resp.code != 207) throw IOException("Serverfehler ${resp.code}")
            val f = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
            val doc = f.newDocumentBuilder().parse(resp.body!!.byteStream())
            val nodes = doc.getElementsByTagNameNS("DAV:", "response")
            val self = Uri.decode(path).trimEnd('/')
            val out = ArrayList<RemoteFile>()
            for (i in 0 until nodes.length) {
                val n = nodes.item(i) as org.w3c.dom.Element
                var href = n.getElementsByTagNameNS("DAV:", "href").item(0)?.textContent?.trim() ?: continue
                if (href.startsWith("http")) href = java.net.URI(href).rawPath
                val decoded = Uri.decode(href)
                if (decoded.trimEnd('/') == self) continue
                val dir = n.getElementsByTagNameNS("DAV:", "collection").length > 0
                val size = n.getElementsByTagNameNS("DAV:", "getcontentlength").item(0)?.textContent?.trim()?.toLongOrNull() ?: 0L
                val name = decoded.trimEnd('/').substringAfterLast('/')
                if (name.isNotEmpty()) out.add(RemoteFile(name, href, dir, size))
            }
            return sorted(out)
        }
    }

    override fun download(path: String, out: OutputStream) {
        client.newCall(req(path).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) throw IOException("Serverfehler ${resp.code}")
            resp.body!!.byteStream().use { it.copyTo(out) }
        }
    }

    override fun close() {}
}

/** SFTP (file transfer over SSH). The server's host key is not checked. */
class Sftp(private val c: Conn) : Remote {
    private val session: Session
    private val ch: ChannelSftp

    init {
        val s = JSch().getSession(c.user, c.host.trim(), if (c.port > 0) c.port else 22)
        s.setPassword(c.pass)
        s.setConfig("StrictHostKeyChecking", "no")
        s.setConfig("PreferredAuthentications", "password,keyboard-interactive")
        s.timeout = 20000
        s.connect(10000)
        session = s
        ch = (s.openChannel("sftp") as ChannelSftp).also { it.connect(10000) }
    }

    override fun list(path: String): List<RemoteFile> {
        val base = path.trimEnd('/')
        val out = ArrayList<RemoteFile>()
        for (e in ch.ls(path.ifEmpty { "/" }) as java.util.Vector<*>) {
            val en = e as ChannelSftp.LsEntry
            if (en.filename == "." || en.filename == "..") continue
            val p = "$base/${en.filename}"
            val dir = if (en.attrs.isLink) runCatching { ch.stat(p).isDir }.getOrDefault(false) else en.attrs.isDir
            out.add(RemoteFile(en.filename, p, dir, en.attrs.size))
        }
        return sorted(out)
    }

    override fun download(path: String, out: OutputStream) { ch.get(path, out) }

    override fun close() {
        runCatching { ch.disconnect() }
        runCatching { session.disconnect() }
    }
}

/** SMB / Windows shares (SMB2 and 3). The path is "share/folder/sub". */
class Smb(private val c: Conn) : Remote {
    private val client = SMBClient()
    private val conn: Connection = client.connect(c.host.trim(), if (c.port > 0) c.port else 445)
    private val session: SmbSession = conn.authenticate(
        AuthenticationContext(c.user.ifEmpty { "Guest" }, c.pass.toCharArray(), ""),
    )
    private var share: DiskShare? = null
    private var shareName = ""

    private fun diskShare(path: String): Pair<DiskShare, String> {
        val name = path.trim('/').substringBefore('/')
        if (name.isEmpty()) throw IOException("Bitte eine Freigabe angeben (z. B. Daten)")
        if (share == null || shareName != name) {
            share?.close()
            share = session.connectShare(name) as DiskShare
            shareName = name
        }
        return share!! to path.trim('/').substringAfter('/', "")
    }

    override fun list(path: String): List<RemoteFile> {
        val (sh, rest) = diskShare(path)
        val base = path.trim('/')
        val out = ArrayList<RemoteFile>()
        for (fi in sh.list(rest)) {
            val n = fi.fileName
            if (n == "." || n == "..") continue
            val dir = (fi.fileAttributes and FileAttributes.FILE_ATTRIBUTE_DIRECTORY.value) != 0L
            out.add(RemoteFile(n, "$base/$n", dir, fi.endOfFile))
        }
        return sorted(out)
    }

    override fun download(path: String, out: OutputStream) {
        val (sh, rest) = diskShare(path)
        sh.openFile(rest, setOf(AccessMask.GENERIC_READ), null, setOf(SMB2ShareAccess.FILE_SHARE_READ), SMB2CreateDisposition.FILE_OPEN, null)
            .use { f -> f.inputStream.use { it.copyTo(out) } }
    }

    override fun close() {
        runCatching { share?.close() }
        runCatching { session.close() }
        runCatching { conn.close() }
        runCatching { client.close() }
    }
}
