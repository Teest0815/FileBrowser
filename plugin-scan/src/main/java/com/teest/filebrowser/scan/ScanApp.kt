package com.teest.filebrowser.scan

import android.graphics.Bitmap
import android.graphics.Color as AColor
import android.graphics.pdf.PdfRenderer
import android.os.Environment
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import com.teest.filebrowser.kit.Kit
import com.teest.filebrowser.kit.KitScreen
import com.teest.filebrowser.pluginapi.PathCallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private object Prefs {
    private val p get() = Kit.app.getSharedPreferences("scan", 0)
    var folder: String
        get() = p.getString("folder", null) ?: File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS), "Scans").path
        set(v) { p.edit().putString("folder", v).apply() }
    var images: Boolean
        get() = p.getBoolean("images", false)
        set(v) { p.edit().putBoolean("images", v).apply() }
    var pages: Int
        get() = p.getInt("pages", 20)
        set(v) { p.edit().putInt("pages", v).apply() }
}

private fun fmtSize(b: Long): String = if (b < 1048576L) "%.0f KB".format(b / 1024f) else "%.1f MB".format(b / 1048576f)

private fun listScans(dir: File): List<File> =
    dir.listFiles()?.filter { it.isFile && it.extension.equals("pdf", true) }?.sortedByDescending { it.lastModified() }.orEmpty()

/** First page of a PDF as a small picture. */
private fun thumb(f: File): Bitmap? = runCatching {
    ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
        PdfRenderer(fd).use { r ->
            if (r.pageCount == 0) return null
            r.openPage(0).use { pg ->
                val w = 200; val h = (w * pg.height / pg.width.toFloat()).toInt().coerceIn(60, 400)
                val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                b.eraseColor(AColor.WHITE)
                pg.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                b
            }
        }
    }
}.getOrNull()

private fun pageCount(f: File): Int = runCatching {
    ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use { it.pageCount } }
}.getOrDefault(0)

private fun cleanName(s: String): String = s.trim().replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "Scan" }

private fun uniqueBase(dir: File, base: String): String {
    var n = base; var i = 2
    while (File(dir, "$n.pdf").exists() || File(dir, "${n}_1.jpg").exists()) n = "${base}_${i++}"
    return n
}

@Composable
fun ScanApp() {
    var folder by remember { mutableStateOf(Prefs.folder) }
    var saveImages by remember { mutableStateOf(Prefs.images) }
    var limit by remember { mutableIntStateOf(Prefs.pages) }
    var scans by remember { mutableStateOf<List<File>>(emptyList()) }
    var tick by remember { mutableIntStateOf(0) }
    var pending by remember { mutableStateOf<String?>(null) }      // temp folder of a fresh scan, waiting for a name
    var rename by remember { mutableStateOf<File?>(null) }
    var delete by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(folder, tick) { scans = withContext(Dispatchers.IO) { listScans(File(folder)) } }

    KitScreen("Dokumente scannen") {
        LazyColumn(Modifier.fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            item {
                Button({
                    Kit.host.scanDocument(limit, object : PathCallback { override fun onPath(path: String) { if (path.isNotEmpty()) pending = path } })
                }, Modifier.fillMaxWidth()) {
                    Icon(Icons.Filled.DocumentScanner, null); Spacer(Modifier.width(10.dp)); Text("Neu scannen")
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Einstellungen", style = MaterialTheme.typography.titleSmall)
                        Row(Modifier.fillMaxWidth().clickable {
                            Kit.host.pickFolder(folder, object : PathCallback { override fun onPath(path: String) { Prefs.folder = path; folder = path } })
                        }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.FolderOpen, null, tint = MaterialTheme.colorScheme.primary)
                            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                                Text("Speicherort"); Text(folder, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                        Text("Seiten pro Scan (höchstens)", Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
                        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1, 5, 20, 50).forEach { n -> FilterChip(limit == n, { limit = n; Prefs.pages = n }, { Text("$n") }) }
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text("Seiten auch als Bilder speichern")
                                Text("Zusätzlich zur PDF liegt jede Seite als JPG im Ordner.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Switch(saveImages, { saveImages = it; Prefs.images = it })
                        }
                    }
                }
            }
            item {
                Text(if (scans.isEmpty()) "Noch keine Scans in diesem Ordner" else "Deine Scans (${scans.size})",
                    Modifier.padding(top = 6.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
            }
            items(scans, key = { it.path + it.lastModified() }) { f ->
                val bmp by produceThumb(f)
                Card(Modifier.fillMaxWidth().clickable { Kit.host.openFile(f.path) }) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(width = 56.dp, height = 72.dp).clip(RoundedCornerShape(8.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                            bmp?.let { Image(it.asImageBitmap(), null, Modifier.size(width = 56.dp, height = 72.dp), contentScale = ContentScale.Crop) }
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(f.nameWithoutExtension, maxLines = 2)
                            Text(SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.GERMANY).format(Date(f.lastModified())) + " · " + fmtSize(f.length()),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton({ rename = f }) { Icon(Icons.Filled.Edit, "Umbenennen") }
                        IconButton({ delete = f }) { Icon(Icons.Filled.Delete, "Löschen") }
                    }
                }
            }
        }
    }

    pending?.let { tmp ->
        var name by remember(tmp) { mutableStateOf("Scan " + SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.GERMANY).format(Date())) }
        val pages = remember(tmp) { File(tmp).listFiles()?.count { it.name.startsWith("page_") } ?: 0 }
        AlertDialog(
            onDismissRequest = { },
            title = { Text("Scan speichern") },
            text = {
                Column {
                    Text(if (pages == 1) "1 Seite" else "$pages Seiten", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, label = { Text("Name") })
                }
            },
            confirmButton = {
                TextButton({
                    val n = name; val withImages = saveImages
                    pending = null
                    val dir = File(folder)
                    Thread {
                        val msg = runCatching {
                            dir.mkdirs()
                            val base = uniqueBase(dir, cleanName(n))
                            val src = File(tmp)
                            val pdf = File(src, "scan.pdf")
                            if (pdf.exists()) pdf.copyTo(File(dir, "$base.pdf"), true)
                            if (withImages) src.listFiles()?.filter { it.name.startsWith("page_") }?.sortedBy { it.name }?.forEachIndexed { i, p ->
                                p.copyTo(File(dir, "${base}_${i + 1}.jpg"), true)
                            }
                            src.deleteRecursively()
                            "Gespeichert: $base"
                        }.getOrElse { "Speichern fehlgeschlagen" }
                        Kit.app.mainExecutor.execute { Kit.host.toast(msg); tick++ }
                    }.start()
                }) { Text("Speichern") }
            },
            dismissButton = { TextButton({ File(tmp).deleteRecursively(); pending = null }) { Text("Verwerfen") } },
        )
    }

    rename?.let { f ->
        var name by remember(f) { mutableStateOf(f.nameWithoutExtension) }
        AlertDialog(
            onDismissRequest = { rename = null },
            title = { Text("Umbenennen") },
            text = { OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Name") }) },
            confirmButton = {
                TextButton({
                    val old = f.nameWithoutExtension; val dir = f.parentFile!!
                    val nn = cleanName(name)
                    rename = null
                    if (nn != old) {
                        val target = File(dir, "$nn.pdf")
                        if (target.exists()) Kit.host.toast("Der Name ist schon vergeben")
                        else {
                            f.renameTo(target)
                            // the page pictures of this scan follow
                            dir.listFiles()?.filter { it.name.startsWith(old + "_") && it.extension.equals("jpg", true) && it.nameWithoutExtension.removePrefix(old + "_").toIntOrNull() != null }
                                ?.forEach { it.renameTo(File(dir, nn + "_" + it.nameWithoutExtension.removePrefix(old + "_") + ".jpg")) }
                            tick++
                        }
                    }
                }) { Text("OK") }
            },
            dismissButton = { TextButton({ rename = null }) { Text("Abbrechen") } },
        )
    }

    delete?.let { f ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text("Scan löschen?") },
            text = { Text("„${f.nameWithoutExtension}“ wird endgültig gelöscht, auch die zugehörigen Seitenbilder.") },
            confirmButton = {
                TextButton({
                    val old = f.nameWithoutExtension; val dir = f.parentFile!!
                    delete = null
                    f.delete()
                    dir.listFiles()?.filter { it.name.startsWith(old + "_") && it.extension.equals("jpg", true) && it.nameWithoutExtension.removePrefix(old + "_").toIntOrNull() != null }?.forEach { it.delete() }
                    tick++
                }) { Text("Löschen") }
            },
            dismissButton = { TextButton({ delete = null }) { Text("Abbrechen") } },
        )
    }
}

@Composable
private fun produceThumb(f: File): androidx.compose.runtime.State<Bitmap?> =
    androidx.compose.runtime.produceState<Bitmap?>(null, f.path, f.lastModified()) { value = withContext(Dispatchers.IO) { thumb(f) } }
