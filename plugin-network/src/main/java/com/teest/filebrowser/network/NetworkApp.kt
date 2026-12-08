package com.teest.filebrowser.network

import android.content.Context
import android.os.Environment
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.teest.filebrowser.kit.Kit
import com.teest.filebrowser.kit.KitBackHandler
import com.teest.filebrowser.kit.KitScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Survives leaving the screen (e.g. to look at a downloaded file). */
object Net {
    var conns by mutableStateOf<List<Conn>>(emptyList())
    var cur by mutableStateOf<Conn?>(null)
    var path by mutableStateOf("")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("network_plugin", Context.MODE_PRIVATE)

    fun load(ctx: Context) {
        val arr = runCatching { JSONArray(prefs(ctx).getString("conns", "[]")) }.getOrDefault(JSONArray())
        conns = (0 until arr.length()).map { arr.getJSONObject(it) }.map {
            Conn(it.getString("id"), it.getString("name"), it.getString("type"), it.getString("host"), it.optInt("port", 0),
                it.optString("user"), it.optString("pass"), it.optString("path"), it.optBoolean("trust", false))
        }
    }

    fun save(ctx: Context, list: List<Conn>) {
        conns = list
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("type", it.type).put("host", it.host).put("port", it.port)
            .put("user", it.user).put("pass", it.pass).put("path", it.path).put("trust", it.trustAll)) }
        prefs(ctx).edit().putString("conns", arr.toString()).apply()
    }
}

private fun typeName(t: String) = when (t) { "ftp" -> "FTP"; "ftps" -> "FTPS"; "sftp" -> "SFTP"; "smb" -> "SMB"; else -> "WebDAV" }

private fun parentOf(path: String, type: String): String {
    val p = path.trimEnd('/').substringBeforeLast('/', "")
    return when {
        type == "smb" -> p
        type == "sftp" && path.trimEnd('/').contains('/').not() -> "."
        p.isEmpty() -> "/"
        type == "webdav" -> "$p/"
        else -> p
    }
}

private fun fmt(b: Long): String = when {
    b < 1024 -> "$b B"
    b < 1048576L -> "%.0f KB".format(b / 1024f)
    b < 1073741824L -> "%.1f MB".format(b / 1048576f)
    else -> "%.2f GB".format(b / 1073741824f)
}

@Composable
fun NetworkApp() {
    val c = Net.cur
    if (c == null) ConnList() else Browser(c)
}

@Composable
private fun ConnList() {
    var edit by remember { mutableStateOf<Conn?>(null) }
    var adding by remember { mutableStateOf(false) }
    KitScreen("Netzwerk-Zugriff", actions = { IconButton({ adding = true }) { Icon(Icons.Filled.Add, "Verbindung hinzufügen") } }) {
        if (Net.conns.isEmpty()) Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Noch keine Verbindung", style = MaterialTheme.typography.titleMedium)
                Text("FTP-Server und WebDAV (Nextcloud, ownCloud, viele NAS) werden unterstützt.", Modifier.padding(vertical = 12.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button({ adding = true }) { Text("Verbindung hinzufügen") }
            }
        } else LazyColumn(Modifier.fillMaxSize()) {
            items(Net.conns, key = { it.id }) { c ->
                Row(
                    Modifier.fillMaxWidth().clickable { Net.cur = c; Net.path = startPath(c) }.padding(start = 20.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Dns, null, tint = MaterialTheme.colorScheme.primary)
                    Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                        Text(c.name, style = MaterialTheme.typography.titleMedium)
                        Text(typeName(c.type) + " · " + c.host, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton({ edit = c }) { Icon(Icons.Filled.Edit, "Bearbeiten") }
                    IconButton({ Net.save(Kit.app, Net.conns - c) }) { Icon(Icons.Filled.Delete, "Löschen") }
                }
            }
        }
    }
    if (adding) ConnDialog(null) { adding = false }
    edit?.let { e -> ConnDialog(e) { edit = null } }
}

@Composable
private fun ConnDialog(old: Conn?, onClose: () -> Unit) {
    var name by remember { mutableStateOf(old?.name ?: "") }
    var type by remember { mutableStateOf(old?.type ?: "ftp") }
    var host by remember { mutableStateOf(old?.host ?: "") }
    var port by remember { mutableStateOf(old?.port?.takeIf { it > 0 }?.toString() ?: "") }
    var user by remember { mutableStateOf(old?.user ?: "") }
    var pass by remember { mutableStateOf(old?.pass ?: "") }
    var path by remember { mutableStateOf(old?.path ?: "") }
    var trust by remember { mutableStateOf(old?.trustAll ?: false) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (old == null) "Neue Verbindung" else "Verbindung bearbeiten") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("ftp", "ftps", "sftp", "smb", "webdav").forEach { t ->
                        FilterChip(type == t, { type = t }, { Text(typeName(t)) })
                    }
                }
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(host, { host = it }, singleLine = true,
                    label = { Text(if (type == "webdav") "Adresse (z. B. https://cloud.de/remote.php/dav/files/ich/)" else "Server (z. B. 192.168.1.5)") })
                if (type != "webdav") OutlinedTextField(port, { port = it.filter { ch -> ch.isDigit() } }, singleLine = true,
                    label = { Text("Port (leer = " + when (type) { "ftp" -> "21"; "ftps" -> "21, implizit 990"; "sftp" -> "22"; else -> "445" } + ")") })
                if (type != "webdav") OutlinedTextField(path, { path = it }, singleLine = true,
                    label = { Text(if (type == "smb") "Freigabe/Ordner (z. B. Daten/Fotos)" else "Startordner (leer = Hauptordner)") })
                if (type == "ftps" || type == "webdav") Row(Modifier.clickable { trust = !trust }, verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(trust, { trust = it })
                    Text("Zertifikat nicht prüfen (selbstsigniert)", style = MaterialTheme.typography.bodyMedium)
                }
                OutlinedTextField(user, { user = it }, label = { Text("Benutzer") }, singleLine = true)
                OutlinedTextField(pass, { pass = it }, label = { Text("Passwort") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
                Text("Das Passwort wird nur auf diesem Gerät gespeichert.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        confirmButton = {
            TextButton({
                if (host.isBlank() || (type == "smb" && path.isBlank())) return@TextButton
                val c = Conn(old?.id ?: java.util.UUID.randomUUID().toString(), name.ifBlank { host }, type, host.trim(), port.toIntOrNull() ?: 0, user, pass, path, trust)
                Net.save(Kit.app, if (old == null) Net.conns + c else Net.conns.map { if (it.id == old.id) c else it })
                onClose()
            }) { Text("Speichern") }
        },
        dismissButton = { TextButton(onClose) { Text("Abbrechen") } },
    )
}

@Composable
private fun Browser(c: Conn) {
    val scope = rememberCoroutineScope()
    var items by remember(c, Net.path) { mutableStateOf<List<RemoteFile>?>(null) }
    var err by remember(c, Net.path) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    val start = remember(c) { startPath(c) }

    fun up() {
        if (Net.path.trimEnd('/') == start.trimEnd('/') || Net.path == "/" || Net.path.isEmpty()) Net.cur = null
        else Net.path = parentOf(Net.path, c.type)
    }
    KitBackHandler { up() }

    LaunchedEffect(c, Net.path) {
        runCatching { withContext(Dispatchers.IO) { openRemote(c).use { it.list(Net.path) } } }
            .onSuccess { items = it }
            .onFailure { err = it.message ?: "Verbindung fehlgeschlagen" }
    }

    fun fetch(f: RemoteFile, to: File, then: () -> Unit) {
        scope.launch {
            busy = f.name
            val r = runCatching {
                withContext(Dispatchers.IO) {
                    to.parentFile?.mkdirs()
                    openRemote(c).use { rem -> to.outputStream().use { rem.download(f.path, it) } }
                }
            }
            busy = null
            r.onSuccess { then() }.onFailure { Kit.host.toast("Fehler: " + (it.message ?: "Download fehlgeschlagen")) }
        }
    }

    KitScreen(c.name, onBack = { up() }) {
        Column(Modifier.fillMaxSize()) {
            Text(Net.path, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (items == null && err == null || busy != null) LinearProgressIndicator(Modifier.fillMaxWidth())
            err?.let {
                Column(Modifier.padding(20.dp)) {
                    Text(it, color = MaterialTheme.colorScheme.error)
                    Button({ Net.cur = null }, Modifier.padding(top = 12.dp)) { Text("Zurück zu den Verbindungen") }
                }
            }
            items?.let { list ->
                if (list.isEmpty()) Text("Leerer Ordner", Modifier.padding(20.dp))
                LazyColumn(Modifier.fillMaxSize()) {
                    items(list, key = { it.path }) { f ->
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = busy == null) {
                                if (f.dir) Net.path = f.path
                                else {
                                    val out = File(Kit.app.cacheDir, "net/" + f.name)
                                    fetch(f, out) { Kit.host.openFile(out.path) }
                                }
                            }.padding(start = 20.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(if (f.dir) Icons.Filled.Folder else Icons.Filled.Description, null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f).padding(horizontal = 16.dp)) {
                                Text(f.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (!f.dir) Text(fmt(f.size), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (!f.dir) IconButton({
                                val out = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), f.name)
                                fetch(f, out) { Kit.host.toast("Gespeichert in Downloads: ${f.name}") }
                            }, enabled = busy == null) { Icon(Icons.Filled.Download, "Herunterladen") }
                        }
                    }
                }
            }
        }
    }
}
