package com.teest.filebrowser

import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Canvas
import androidx.compose.material.icons.filled.Close
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.concurrent.thread

/** Tiny HTTP server: other devices in the same network open the link in any browser to download / upload. */
class ShareServer(
    private val entries: List<File>,
    private val receiveDir: File,
    private val token: String,
    private val onEvent: (String) -> Unit,
) {
    private var server: ServerSocket? = null
    var port = 0
    private val pool = Executors.newCachedThreadPool()

    fun start(): Boolean {
        for (p in 8080..8099) {
            try { server = ServerSocket(p); port = p; break } catch (_: Exception) {}
        }
        val s = server ?: return false
        thread(isDaemon = true) {
            while (!s.isClosed) {
                try { val c = s.accept(); pool.execute { runCatching { handle(c) }; runCatching { c.close() } } }
                catch (_: Exception) {}
            }
        }
        return true
    }

    fun stop() { runCatching { server?.close() }; pool.shutdownNow() }

    private fun readLine(i: InputStream): String? {
        val sb = StringBuilder()
        while (true) {
            val b = i.read()
            if (b < 0) return if (sb.isEmpty()) null else sb.toString()
            if (b == '\n'.code) return sb.toString()
            if (b != '\r'.code) sb.append(b.toChar())
            if (sb.length > 8192) return null
        }
    }

    private fun respond(out: OutputStream, code: Int, type: String, body: ByteArray) {
        val head = "HTTP/1.1 $code ${if (code == 200) "OK" else "Error"}\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray()); out.write(body); out.flush()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun handle(c: Socket) {
        c.soTimeout = 30000
        val inp = c.getInputStream().buffered(65536)
        val out = c.getOutputStream().buffered(65536)
        val req = readLine(inp) ?: return
        val parts = req.split(" ")
        if (parts.size < 2) return
        val method = parts[0]
        var len = 0L
        while (true) {
            val h = readLine(inp) ?: break
            if (h.isEmpty()) break
            if (h.startsWith("content-length:", true)) len = h.substringAfter(':').trim().toLongOrNull() ?: 0
        }
        val full = parts[1]
        val path = full.substringBefore('?')
        val query = full.substringAfter('?', "")
        val base = "/$token"
        if (!(path == base || path.startsWith("$base/"))) { respond(out, 403, "text/plain", "Forbidden".toByteArray()); return }
        val sub = path.removePrefix(base)
        when {
            method == "GET" && (sub == "" || sub == "/") ->
                respond(out, 200, "text/html; charset=utf-8", page().toByteArray())
            method == "GET" && sub == "/list" ->
                respond(out, 200, "text/html; charset=utf-8", listHtml().toByteArray())
            method == "GET" && sub.startsWith("/f/") -> {
                val f = entries.getOrNull(sub.removePrefix("/f/").toIntOrNull() ?: -1)
                if (f == null || !f.exists()) { respond(out, 404, "text/plain", "Not found".toByteArray()); return }
                if (f.isDirectory) {
                    val name = enc(f.name + ".zip")
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Disposition: attachment; filename*=UTF-8''$name\r\nConnection: close\r\n\r\n".toByteArray())
                    ZipOutputStream(out).use { z ->
                        f.walkTopDown().filter { it.isFile }.forEach { x ->
                            z.putNextEntry(ZipEntry(f.name + "/" + x.relativeTo(f).path.replace('\\', '/')))
                            x.inputStream().use { it.copyTo(z, 65536) }
                            z.closeEntry()
                        }
                    }
                } else {
                    val name = enc(f.name)
                    out.write("HTTP/1.1 200 OK\r\nContent-Type: application/octet-stream\r\nContent-Length: ${f.length()}\r\nContent-Disposition: attachment; filename*=UTF-8''$name\r\nConnection: close\r\n\r\n".toByteArray())
                    f.inputStream().use { it.copyTo(out, 65536) }
                }
                out.flush()
                onEvent("Gesendet: ${f.name}")
            }
            method == "POST" && sub == "/up" -> {
                val raw = query.split("&").firstOrNull { it.startsWith("name=") }?.substringAfter("name=") ?: "datei"
                val name = java.net.URLDecoder.decode(raw, "UTF-8").substringAfterLast('/').substringAfterLast('\\').ifBlank { "datei" }
                receiveDir.mkdirs()
                var target = File(receiveDir, name)
                var n = 1
                while (target.exists()) {
                    target = File(receiveDir, name.substringBeforeLast('.', name) + " ($n)" + (if (name.contains('.')) "." + name.substringAfterLast('.') else ""))
                    n++
                }
                var left = len
                target.outputStream().use { o ->
                    val buf = ByteArray(65536)
                    while (left > 0) {
                        val r = inp.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (r < 0) break
                        o.write(buf, 0, r); left -= r
                    }
                }
                respond(out, 200, "text/plain", "ok".toByteArray())
                onEvent("Empfangen: ${target.name}")
            }
            else -> respond(out, 404, "text/plain", "Not found".toByteArray())
        }
    }

    private fun listHtml(): String {
        val sb = StringBuilder()
        if (entries.isEmpty()) sb.append("<p>Noch keine Dateien freigegeben.</p>")
        entries.forEachIndexed { i, f ->
            val size = if (f.isFile) " &middot; " + android.text.format.Formatter.formatShortFileSize(null, f.length()) else " &middot; Ordner (ZIP)"
            sb.append("<a class='f' href='/$token/f/$i'>").append(esc(f.name)).append("<small>").append(size).append("</small></a>")
        }
        return sb.toString()
    }

    private fun page(): String {
        val sb = StringBuilder()
        sb.append("<!doctype html><html><head><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>")
        sb.append("<title>Dateien</title><style>body{font-family:sans-serif;margin:0;padding:20px;max-width:640px;margin:auto;background:#fafafa;color:#111}")
        sb.append("a.f{display:block;padding:14px 16px;margin:8px 0;background:#fff;border-radius:14px;text-decoration:none;color:#111;box-shadow:0 1px 3px #0002}")
        sb.append("button,input{font-size:16px}button{padding:12px 20px;border:0;border-radius:24px;background:#1a73e8;color:#fff;margin-top:8px}</style></head><body>")
        sb.append("<h2>Zum Herunterladen</h2><div id='l'>").append(listHtml()).append("</div>")
        sb.append("<h2>Auf das Ger&auml;t hochladen</h2><input type='file' id='f' multiple><br><button onclick='up()'>Hochladen</button><p id='st'></p>")
        sb.append("<script>function up(){var fs=document.getElementById('f').files,i=0,st=document.getElementById('st');")
        sb.append("(function next(){if(i>=fs.length){st.textContent='Fertig';return}var f=fs[i++],x=new XMLHttpRequest();")
        sb.append("x.open('POST','/$token/up?name='+encodeURIComponent(f.name));")
        sb.append("x.upload.onprogress=function(e){st.textContent=f.name+' '+Math.round(e.loaded*100/e.total)+'%'};")
        sb.append("x.onload=function(){st.textContent=f.name+' \\u2713';next()};x.onerror=function(){st.textContent='Fehler'};x.send(f)})()}")
        sb.append("setInterval(function(){fetch('/$token/list').then(function(r){return r.text()}).then(function(h){document.getElementById('l').innerHTML=h})},3000);</script>")
        sb.append("</body></html>")
        return sb.toString()
    }
}

fun localIpAddress(): String? {
    val ips = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .sortedBy { n -> if (n.name.startsWith("wlan") || n.name.startsWith("ap") || n.name.startsWith("swlan") || n.name.startsWith("eth")) 0 else 1 }
            .flatMap { it.inetAddresses.toList() }.filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }
            .mapNotNull { it.hostAddress }
    }.getOrDefault(emptyList())
    return ips.firstOrNull()
}

@Composable
fun ShareScreen(state: AppState, files: List<File>, receiveDir: File) {
    val ctx = LocalContext.current
    val view = LocalView.current
    val token = remember { (1..8).map { "abcdefghjkmnpqrstuvwxyz23456789".random() }.joinToString("") }
    val events = remember { mutableStateListOf<String>() }
    val shared = remember { java.util.concurrent.CopyOnWriteArrayList(files) }
    var tick by remember { mutableStateOf(0) }
    var picking by remember { mutableStateOf(false) }
    var ip by remember { mutableStateOf<String?>(null) }
    var failed by remember { mutableStateOf(false) }
    var url by remember { mutableStateOf<String?>(null) }
    val main = remember { Handler(Looper.getMainLooper()) }
    val server = remember {
        ShareServer(shared, receiveDir, token) { e ->
            main.post { events.add(0, e); if (e.startsWith("Empfangen")) state.version++ }
        }
    }
    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false; server.stop() }
    }
    LaunchedEffect(Unit) {
        val a = withContext(Dispatchers.IO) { localIpAddress() }
        ip = a
        if (!withContext(Dispatchers.IO) { server.start() }) failed = true
        else if (a != null) url = "http://$a:${server.port}/$token/"
    }
    if (picking) {
        androidx.activity.compose.BackHandler { picking = false }
        SharePicker(state, { picked -> picked.forEach { if (it !in shared) shared.add(it) }; tick++; picking = false }, { picking = false })
        return
    }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { BackTopBar("Per WLAN senden / empfangen", { state.pop() }) },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                failed -> Text("Server konnte nicht gestartet werden.", color = MaterialTheme.colorScheme.error)
                ip == null && url == null && !failed -> Text("Suche Netzwerk …")
                ip == null -> Text("Kein WLAN gefunden. Verbinde das Gerät mit einem WLAN oder aktiviere den Hotspot.", color = MaterialTheme.colorScheme.error)
                else -> {}
            }
            val u = url
            if (u != null) {
                val matrix = remember(u) { QRCodeWriter().encode(u, BarcodeFormat.QR_CODE, 0, 0) }
                Canvas(Modifier.size(240.dp)) {
                    drawRect(Color.White)
                    val cell = size.width / matrix.width
                    for (y in 0 until matrix.height) for (x in 0 until matrix.width)
                        if (matrix.get(x, y)) drawRect(Color.Black, Offset(x * cell, y * cell), Size(cell + 0.5f, cell + 0.5f))
                }
                SelectionContainer { Text(u, style = MaterialTheme.typography.titleMedium) }
                Text(
                    "Auf dem anderen Gerät (im selben WLAN) den QR-Code scannen oder den Link im Browser öffnen. Dort ist keine App nötig.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({
                        ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, u), "Link teilen"))
                    }) { Text("Link teilen") }
                    OutlinedButton({ state.pop() }) { Text("Beenden") }
                }
                OutlinedButton({ picking = true }) { Text("Datei zum Senden hinzufügen") }
                Spacer(Modifier.height(4.dp))
                val cur = remember(tick) { shared.toList() }
                if (cur.isNotEmpty()) {
                    Text("Freigegeben (Tippen auf ✕ entfernt):", style = MaterialTheme.typography.labelLarge, modifier = Modifier.fillMaxWidth())
                    cur.forEach { f ->
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(f.name, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.bodyMedium)
                            androidx.compose.material3.IconButton({ shared.remove(f); tick++ }) {
                                androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Close, "Entfernen")
                            }
                        }
                    }
                }
                Text("Empfangene Dateien landen in: ${receiveDir.path}", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (events.isNotEmpty()) {
                    Column(Modifier.fillMaxWidth()) {
                        events.take(12).forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    }
                }
            }
        }
    }
}

/** In-app picker (files and folders) for the share screen. */
@Composable
private fun SharePicker(state: AppState, onDone: (List<File>) -> Unit, onCancel: () -> Unit) {
    val picked = remember { mutableStateListOf<File>() }
    var dir by remember { mutableStateOf(state.storageRoot) }
    val vol = state.volumeOf(dir)
    androidx.activity.compose.BackHandler(enabled = dir.path != vol.root.path && dir.parentFile != null) { dir = dir.parentFile!! }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = { BackTopBar("Dateien auswählen", onCancel) },
        bottomBar = {
            androidx.compose.material3.Surface(tonalElevation = 4.dp) {
                Button({ onDone(picked.toList()) }, Modifier.fillMaxWidth().navigationBarsPadding().padding(16.dp), enabled = picked.isNotEmpty()) {
                    Text(if (picked.isEmpty()) "Nichts ausgewählt" else "${picked.size} hinzufügen")
                }
            }
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            VolumeChips(state, dir) { dir = it.root }
            Breadcrumbs(dir, vol.root) { dir = it }
            val items = remember(dir) { listDir(dir, false, SortMode.Name) }
            androidx.compose.foundation.lazy.LazyColumn(Modifier.fillMaxSize()) {
                items(items.size, key = { items[it].path }) { n ->
                    val f = items[n]
                    Row(
                        Modifier.fillMaxWidth().clickable {
                            if (f.isDirectory) dir = f else if (f in picked) picked.remove(f) else picked.add(f)
                        }.padding(horizontal = 16.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
                    ) {
                        FileIcon(f)
                        Text(f.name, Modifier.weight(1f), maxLines = 1, style = MaterialTheme.typography.bodyLarge)
                        androidx.compose.material3.Checkbox(f in picked, { if (it) picked.add(f) else picked.remove(f) })
                    }
                }
            }
        }
    }
}
