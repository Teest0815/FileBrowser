package com.teest.filebrowser.pdfmaker

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.teest.filebrowser.kit.Kit
import com.teest.filebrowser.kit.KitScreen
import com.teest.filebrowser.pluginapi.PathCallback
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max
import kotlin.math.min

private val EXT = setOf("jpg", "jpeg", "png", "webp", "bmp", "gif")

/** Survives leaving the screen (e.g. to pick a folder). */
private object Pd {
    var folder by mutableStateOf<File?>(null)
    var images by mutableStateOf<List<File>>(emptyList())
    val picked = mutableStateListOf<File>()   // in the order they were tapped = page order
    var a4 by mutableStateOf(false)
    var busy by mutableStateOf(false)

    fun load(path: String) {
        val f = File(path)
        folder = f; picked.clear()
        images = f.listFiles()?.filter { it.isFile && it.extension.lowercase() in EXT }?.sortedBy { it.name.lowercase() }.orEmpty()
    }
}

private fun pickFolder() {
    Kit.host.pickFolder(Pd.folder?.path, object : PathCallback {
        override fun onPath(path: String) { Pd.load(path) }
    })
}

private fun loadBitmap(f: File): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, o)
    if (o.outWidth <= 0) return null
    var s = 1
    while (max(o.outWidth, o.outHeight) / s > 2400) s *= 2
    val bmp = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s }) ?: return null
    val rot = try {
        when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
    } catch (_: Throwable) { 0f }
    if (rot == 0f) return bmp
    return Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, Matrix().apply { postRotate(rot) }, true)
}

/** One image per page. Returns the written file. */
private fun makePdf(images: List<File>, out: File, a4: Boolean): File {
    val doc = PdfDocument()
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    try {
        images.forEachIndexed { i, f ->
            val bmp = loadBitmap(f) ?: return@forEachIndexed
            val bw = bmp.width.toFloat(); val bh = bmp.height.toFloat()
            val land = bw > bh
            val pw: Int; val ph: Int
            if (a4) { pw = if (land) 842 else 595; ph = if (land) 595 else 842 }
            else { val k = 842f / max(bw, bh); pw = max(1, (bw * k).toInt()); ph = max(1, (bh * k).toInt()) }
            val page = doc.startPage(PdfDocument.PageInfo.Builder(pw, ph, i + 1).create())
            val k = min(pw / bw, ph / bh)
            val w = bw * k; val h = bh * k
            val l = (pw - w) / 2f; val t = (ph - h) / 2f
            page.canvas.drawBitmap(bmp, null, RectF(l, t, l + w, t + h), paint)
            doc.finishPage(page)
            bmp.recycle()
        }
        out.outputStream().use { doc.writeTo(it) }
    } finally { doc.close() }
    return out
}

private fun freeName(dir: File, base: String): File {
    val b = base.trim().removeSuffix(".pdf").ifBlank { "Fotos" }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
    var f = File(dir, "$b.pdf"); var n = 2
    while (f.exists()) { f = File(dir, "$b ($n).pdf"); n++ }
    return f
}

@Composable
fun PdfApp() {
    val scope = rememberCoroutineScope()
    var askName by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }

    KitScreen("PDF-Ersteller", actions = {
        if (Pd.folder != null) IconButton({ pickFolder() }) { Icon(Icons.Filled.FolderOpen, "Ordner wählen") }
    }) {
        val folder = Pd.folder
        when {
            folder == null -> Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.size(96.dp)) {
                    Box(contentAlignment = Alignment.Center) { Icon(Icons.Filled.PictureAsPdf, null, Modifier.size(48.dp), tint = MaterialTheme.colorScheme.onPrimaryContainer) }
                }
                Text("Bilder zu PDF", Modifier.padding(top = 20.dp), style = MaterialTheme.typography.headlineSmall)
                Text("Wähle einen Ordner, tippe die Bilder in der gewünschten Reihenfolge an und erstelle daraus ein PDF. Jedes Bild wird eine Seite.",
                    Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center)
                Button({ pickFolder() }) { Icon(Icons.Filled.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text("Ordner wählen") }
            }
            Pd.images.isEmpty() -> Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) { Text("In diesem Ordner sind keine Bilder.") }
            else -> Column(Modifier.fillMaxSize()) {
                Text(folder.name, Modifier.padding(horizontal = 16.dp, vertical = 4.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                LazyVerticalGrid(GridCells.Adaptive(104.dp), Modifier.weight(1f), contentPadding = PaddingValues(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(Pd.images, key = { it.path }) { f ->
                        val idx = Pd.picked.indexOf(f)
                        Box(Modifier.aspectRatio(1f).clip(MaterialTheme.shapes.medium).clickable { if (idx >= 0) Pd.picked.remove(f) else Pd.picked.add(f) }) {
                            AsyncImage(f, f.name, Kit.imageLoader, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            if (idx >= 0) {
                                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)))
                                Surface(shape = CircleShape, color = MaterialTheme.colorScheme.primary, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp).size(26.dp)) {
                                    Box(contentAlignment = Alignment.Center) { Text("${idx + 1}", color = MaterialTheme.colorScheme.onPrimary, style = MaterialTheme.typography.labelLarge) }
                                }
                            }
                        }
                    }
                }
                Surface(tonalElevation = 3.dp) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            FilterChip(!Pd.a4, { Pd.a4 = false }, { Text("Bildgröße") })
                            FilterChip(Pd.a4, { Pd.a4 = true }, { Text("A4") })
                            Spacer(Modifier.weight(1f))
                            TextButton({ if (Pd.picked.size == Pd.images.size) Pd.picked.clear() else { Pd.picked.clear(); Pd.picked.addAll(Pd.images) } }) {
                                Text(if (Pd.picked.size == Pd.images.size) "Keine" else "Alle")
                            }
                        }
                        Button({ name = folder.name; askName = true }, Modifier.fillMaxWidth(), enabled = Pd.picked.isNotEmpty() && !Pd.busy) {
                            if (Pd.busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                            else Text(if (Pd.picked.isEmpty()) "Bilder antippen" else "PDF aus ${Pd.picked.size} Bildern erstellen")
                        }
                    }
                }
            }
        }
    }

    if (askName) AlertDialog(
        onDismissRequest = { askName = false },
        title = { Text("Name des PDFs") },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, suffix = { Text(".pdf") }) },
        confirmButton = {
            TextButton({
                askName = false
                val dir = Pd.folder ?: return@TextButton
                val list = Pd.picked.toList(); val a4 = Pd.a4; val nm = name
                Pd.busy = true
                scope.launch {
                    val res = withContext(Dispatchers.IO) { runCatching { makePdf(list, freeName(dir, nm), a4) } }
                    Pd.busy = false
                    res.onSuccess { Kit.host.toast("Gespeichert: ${it.name}"); Pd.load(dir.path); Kit.host.openFile(it.path) }
                        .onFailure { Kit.host.toast("Fehler: ${it.message}") }
                }
            }) { Text("Erstellen") }
        },
        dismissButton = { TextButton({ askName = false }) { Text("Abbrechen") } },
    )
}
