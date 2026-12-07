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
import javax.xml.parsers.DocumentBuilderFactory

class RemoteFile(val name: String, val path: String, val dir: Boolean, val size: Long)

class Conn(val id: String, val name: String, val type: String, val host: String, val port: Int, val user: String, val pass: String, val path: String)

interface Remote : Closeable {
    fun list(path: String): List<RemoteFile>
    fun download(path: String, out: OutputStream)
}

fun openRemote(c: Conn): Remote = if (c.type == "ftp") Ftp(c).also { it.connect() } else Dav(c)

/** Start folder of a connection. */
fun startPath(c: Conn): String =
    if (c.type == "ftp") c.path.ifEmpty { "/" }
    else runCatching { java.net.URI(davUrl(c)).rawPath.ifEmpty { "/" } }.getOrDefault("/")

fun davUrl(c: Conn): String = c.host.trim().let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }

private fun sorted(l: List<RemoteFile>) = l.sortedWith(compareByDescending<RemoteFile> { it.dir }.thenBy { it.name.lowercase() })

/** Minimal FTP client (passive mode, no encryption). */
class Ftp(private val c: Conn) : Remote {
    private val sock = Socket()
    private lateinit var rd: BufferedReader
    private lateinit var wr: OutputStream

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
        sock.connect(InetSocketAddress(c.host.trim(), if (c.port > 0) c.port else 21), 10000)
        sock.soTimeout = 20000
        rd = BufferedReader(InputStreamReader(sock.getInputStream(), Charsets.UTF_8))
        wr = sock.getOutputStream()
        reply()
        var r = cmd("USER " + c.user.ifEmpty { "anonymous" })
        if (r.first == 331) r = cmd("PASS " + c.pass)
        if (r.first != 230) throw IOException("Anmeldung fehlgeschlagen")
        cmd("OPTS UTF8 ON")
        cmd("TYPE I")
    }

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
        val text = ds.getInputStream().bufferedReader(Charsets.UTF_8).readText()
        ds.close()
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
        ds.getInputStream().use { it.copyTo(out) }
        ds.close()
        reply()
    }

    override fun close() {
        runCatching { cmd("QUIT") }
        runCatching { sock.close() }
    }
}

/** WebDAV (Nextcloud, ownCloud, many NAS) over HTTP(S). */
class Dav(private val c: Conn) : Remote {
    private val client = OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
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
