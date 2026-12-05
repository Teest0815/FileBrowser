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
    private val pool = Executors.newFixedThreadPool(16)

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
        val head = "HTTP/1.1 $code ${if (code == 200) "OK" else "Error"}\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\nX-Content-Type-Options: nosniff\r\nReferrer-Policy: no-referrer\r\nCache-Control: no-store\r\nContent-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; connect-src 'self'; img-src data:\r\nConnection: close\r\n\r\n"
        out.write(head.toByteArray()); out.write(body); out.flush()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    private fun handle(c: Socket) {
        c.soTimeout = 30000
        c.use { handleSocket(it) }
    }

    private fun handleSocket(c: Socket) {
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
            method == "GET" && sub == "/all" -> {
                val list = entries.filter { it.exists() }
                if (list.isEmpty()) { respond(out, 404, "text/plain", "Not found".toByteArray()); return }
                out.write("HTTP/1.1 200 OK\r\nContent-Type: application/zip\r\nContent-Disposition: attachment; filename*=UTF-8''Dateien.zip\r\nConnection: close\r\n\r\n".toByteArray())
                val used = HashSet<String>()
                ZipOutputStream(out).use { z ->
                    fun uniq(n: String): String { var x = n; var i = 1; while (!used.add(x)) { x = "($i) $n"; i++ }; return x }
                    for (f in list) {
                        if (f.isDirectory) {
                            val root = uniq(f.name)
                            f.walkTopDown().filter { it.isFile }.forEach { x ->
                                z.putNextEntry(ZipEntry(root + "/" + x.relativeTo(f).path.replace('\\', '/')))
                                x.inputStream().use { it.copyTo(z, 65536) }
                                z.closeEntry()
                            }
                        } else {
                            z.putNextEntry(ZipEntry(uniq(f.name)))
                            f.inputStream().use { it.copyTo(z, 65536) }
                            z.closeEntry()
                        }
                    }
                }
                out.flush()
                onEvent("Gesendet: alles als ZIP")
            }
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
                val name = safeFileName(java.net.URLDecoder.decode(raw, "UTF-8"))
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

    private fun iconFor(f: File): String {
        if (f.isDirectory) return "&#128193;"
        return when (f.extension.lowercase()) {
            "jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "heic" -> "&#128247;"
            "mp4", "mkv", "avi", "mov", "webm", "3gp" -> "&#127916;"
            "mp3", "wav", "flac", "ogg", "m4a", "aac" -> "&#127925;"
            "pdf" -> "&#128213;"
            "zip", "rar", "7z", "tar", "gz" -> "&#128476;"
            "apk" -> "&#129302;"
            "doc", "docx", "odt", "txt", "md", "rtf" -> "&#128221;"
            "xls", "xlsx", "csv", "ods" -> "&#128202;"
            else -> "&#128196;"
        }
    }

    private fun listHtml(): String {
        val sb = StringBuilder()
        if (entries.isEmpty()) sb.append("<div class='empty'>Noch nichts freigegeben.<br>Der Besitzer kann jederzeit Dateien hinzuf&uuml;gen &ndash; diese Liste aktualisiert sich automatisch.</div>")
        if (entries.size > 1) sb.append("<a class='all' href='/$token/all'><span>&#128230;</span><b>Alles als ZIP laden</b><small>").append(entries.size).append(" Eintr&auml;ge</small></a>")
        entries.forEachIndexed { i, f ->
            val size = if (f.isFile) android.text.format.Formatter.formatShortFileSize(null, f.length()) else "Ordner &middot; wird als ZIP geladen"
            sb.append("<a class='card file' href='/$token/f/$i'><span class='ic'>").append(iconFor(f)).append("</span>")
            sb.append("<span class='nm'><b>").append(esc(f.name)).append("</b><small>").append(size).append("</small></span>")
            sb.append("<span class='dl'>&darr;</span></a>")
        }
        return sb.toString()
    }

    private fun page(): String {
        val device = esc(android.os.Build.MODEL ?: "Android")
        return PAGE.replace("%T%", token).replace("%D%", device).replace("%L%", listHtml())
    }

    companion object {
        private const val PAGE = """<!doctype html><html lang="de"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>Dateien tauschen</title>
<style>
:root{--bg:#eef1f8;--card:#fff;--in:#f4f6fb;--tx:#14181f;--mut:#667085;--ac:#2f6df6;--ac2:#7a4dff;--ln:#e4e7ee}
@media(prefers-color-scheme:dark){:root{--bg:#0b0e13;--card:#151a21;--in:#1c222b;--tx:#eef1f6;--mut:#9aa3b2;--ln:#262c36}}
*{box-sizing:border-box}body{margin:0;font-family:system-ui,-apple-system,Segoe UI,Roboto,sans-serif;background:var(--bg);color:var(--tx)}
header{padding:40px 20px 84px;background:linear-gradient(135deg,var(--ac),var(--ac2));color:#fff;border-radius:0 0 32px 32px}
.hd{max-width:640px;margin:0 auto}
header h1{margin:0;font-size:28px;letter-spacing:-.01em}
.chip{display:inline-flex;align-items:center;gap:8px;margin-top:12px;background:#ffffff26;padding:7px 14px;border-radius:99px;font-size:14px}
.chip i{width:9px;height:9px;border-radius:50%;background:#5dffa0;box-shadow:0 0 0 4px #5dffa033}
main{max-width:640px;margin:-52px auto 40px;padding:0 14px}
.panel{background:var(--card);border-radius:26px;padding:18px 14px 8px;margin-bottom:18px;box-shadow:0 8px 28px #0000001a;border:1px solid var(--ln)}
h2{font-size:13px;letter-spacing:.08em;text-transform:uppercase;color:var(--mut);margin:0 8px 12px}
.card{display:flex;align-items:center;gap:14px;background:var(--in);border-radius:18px;padding:12px 14px;margin-bottom:10px;color:inherit;text-decoration:none}
a.file:active,a.all:active{transform:scale(.985)}
.ic{font-size:26px;width:46px;height:46px;border-radius:14px;background:var(--card);display:flex;align-items:center;justify-content:center;flex:none}
.nm{flex:1;min-width:0;display:flex;flex-direction:column}.nm b{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.nm small{color:var(--mut);margin-top:2px}
.dl{width:38px;height:38px;border-radius:50%;background:var(--ac);color:#fff;display:flex;align-items:center;justify-content:center;font-size:20px;flex:none}
a.all{display:flex;align-items:center;gap:12px;background:linear-gradient(135deg,var(--ac),var(--ac2));color:#fff;border-radius:18px;padding:15px 18px;margin-bottom:12px;text-decoration:none;box-shadow:0 6px 18px #2f6df655}
a.all span{font-size:24px}a.all b{flex:1;font-size:16px}a.all small{opacity:.85}
.empty{text-align:center;color:var(--mut);padding:22px 14px;background:var(--in);border-radius:18px;margin-bottom:10px;line-height:1.5}
#drop{border:2px dashed var(--ac);border-radius:20px;padding:30px 16px;text-align:center;background:var(--in);cursor:pointer;transition:.15s;margin-bottom:10px}
#drop.on{background:color-mix(in srgb,var(--ac) 14%,var(--card))}
#drop big{display:block;font-size:34px}#drop span{color:var(--mut)}
.up{background:var(--in);border-radius:14px;padding:10px 14px;margin-bottom:10px;font-size:14px}
.bar{height:6px;border-radius:3px;background:var(--ln);margin-top:8px;overflow:hidden}.bar i{display:block;height:100%;width:0;background:var(--ac);transition:width .15s}
.ok .bar i{background:#22a559}.err .bar i{background:#d93025}
</style></head><body>
<header><div class="hd"><h1>Dateien tauschen</h1><div class="chip"><i></i>Verbunden mit %D%</div></div></header>
<main>
<section class="panel"><h2>Zum Herunterladen</h2><div id="l">%L%</div></section>
<section class="panel"><h2>An %D% senden</h2>
<div id="drop"><big>&#11014;&#65039;</big><b>Dateien hierher ziehen oder tippen</b><br><span>Sie landen direkt auf dem Ger&auml;t</span></div>
<input type="file" id="f" multiple hidden><div id="ups"></div></section>
</main>
<script>
var drop=document.getElementById('drop'),inp=document.getElementById('f'),ups=document.getElementById('ups');
drop.onclick=function(){inp.click()};
inp.onchange=function(){send(inp.files);inp.value=''};
['dragover','dragenter'].forEach(function(e){drop.addEventListener(e,function(ev){ev.preventDefault();drop.classList.add('on')})});
['dragleave','drop'].forEach(function(e){drop.addEventListener(e,function(ev){ev.preventDefault();drop.classList.remove('on')})});
drop.addEventListener('drop',function(ev){send(ev.dataTransfer.files)});
var queue=[],busy=false;
function send(fs){for(var i=0;i<fs.length;i++){var f=fs[i],d=document.createElement('div');d.className='up';
d.innerHTML='<span></span><div class="bar"><i></i></div>';d.firstChild.textContent=f.name+' \u2013 wartet';ups.prepend(d);queue.push({f:f,d:d})}run()}
function run(){if(busy||!queue.length)return;busy=true;var q=queue.shift(),f=q.f,d=q.d,x=new XMLHttpRequest();
x.open('POST','/%T%/up?name='+encodeURIComponent(f.name));
x.upload.onprogress=function(e){var p=e.total?Math.round(e.loaded*100/e.total):0;d.firstChild.textContent=f.name+' \u2013 '+p+'%';d.querySelector('i').style.width=p+'%'};
x.onload=function(){d.classList.add('ok');d.querySelector('i').style.width='100%';d.firstChild.textContent=f.name+' \u2713 gesendet';busy=false;run()};
x.onerror=function(){d.classList.add('err');d.firstChild.textContent=f.name+' \u2013 Fehler';busy=false;run()};x.send(f)}
setInterval(function(){fetch('/%T%/list').then(function(r){return r.text()}).then(function(h){document.getElementById('l').innerHTML=h}).catch(function(){})},3000);
</script></body></html>"""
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
    val token = remember {
        val rnd = java.security.SecureRandom()
        (1..20).map { "abcdefghjkmnpqrstuvwxyz23456789"[rnd.nextInt(31)] }.joinToString("")
    }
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
    var dir by remember { mutableStateOf(storageRoot) }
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
