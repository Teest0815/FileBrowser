package com.teest.filebrowser.cleaner

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.teest.filebrowser.kit.Kit
import com.teest.filebrowser.kit.KitBackHandler
import com.teest.filebrowser.kit.KitScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

private val EXT = setOf("jpg", "jpeg", "png", "webp", "bmp", "heic", "heif", "avif")

internal class DupGroup(val files: List<File>, val exact: Boolean, val best: File)

/** Finds identical and similar photos (a small fingerprint of every picture, compared by how many bits differ). */
internal object Dup {
    var active by mutableStateOf(false)
    var scanning by mutableStateOf(false)
    var scanned by mutableStateOf(false)
    var done by mutableIntStateOf(0)
    var total by mutableIntStateOf(0)
    /** how many of the 64 fingerprint bits may differ: 0 = identical, 5 = very similar, 10 = similar */
    var threshold by mutableIntStateOf(5)
    var groups by mutableStateOf<List<DupGroup>>(emptyList())
    var source by mutableStateOf("")
    val marked = mutableStateListOf<File>()

    private var hashes: Map<File, Long> = emptyMap()
    private var pixels: Map<File, Long> = emptyMap()
    @Volatile private var stop = false

    fun stopScan() { stop = true }

    fun scanFolder(path: String) {
        MainScope().launch {
            val l = withContext(Dispatchers.IO) { File(path).listFiles()?.filter { it.isFile && it.extension.lowercase() in EXT }.orEmpty() }
            scan(l, File(path).name)
        }
    }

    fun scanAll() {
        MainScope().launch {
            val root = android.os.Environment.getExternalStorageDirectory()
            val l = withContext(Dispatchers.IO) {
                root.walkTopDown()
                    .onEnter { !(it.name.startsWith(".") || (it.parentFile == root && it.name == "Android")) }
                    .filter { it.isFile && it.extension.lowercase() in EXT && it.length() > 10_000 }
                    .sortedByDescending { it.lastModified() }.take(20_000).toList()
            }
            scan(l, "Alle Fotos")
        }
    }

    private suspend fun scan(files: List<File>, label: String) {
        if (scanning) return
        active = true; scanning = true; scanned = false; stop = false
        done = 0; total = files.size; marked.clear(); groups = emptyList(); source = label
        val (h, p) = withContext(Dispatchers.Default) {
            val hs = HashMap<File, Long>(); val ps = HashMap<File, Long>()
            for (f in files) {
                if (stop) break
                runCatching { fingerprint(f) }.getOrNull()?.let { (hash, px) -> hs[f] = hash; ps[f] = px }
                done++
            }
            hs to ps
        }
        hashes = h; pixels = p
        withContext(Dispatchers.Default) { regroup() }
        scanning = false; scanned = true
    }

    private fun lum(c: Int) = (((c shr 16) and 255) * 299 + ((c shr 8) and 255) * 587 + (c and 255) * 114) / 1000

    /** dHash: 9x8 grey picture, one bit per "is this pixel brighter than its right neighbour". */
    private fun fingerprint(f: File): Pair<Long, Long>? {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        if (o.outWidth <= 0 || o.outHeight <= 0) return null
        var sm = 1
        while (o.outWidth / (sm * 2) >= 64 && o.outHeight / (sm * 2) >= 64) sm *= 2
        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sm }) ?: return null
        val s = Bitmap.createScaledBitmap(b, 9, 8, true)
        val g = IntArray(72)
        s.getPixels(g, 0, 9, 0, 0, 9, 8)
        var hash = 0L
        for (y in 0 until 8) for (x in 0 until 8) {
            hash = (hash shl 1) or (if (lum(g[y * 9 + x]) > lum(g[y * 9 + x + 1])) 1L else 0L)
        }
        if (s !== b) s.recycle()
        b.recycle()
        return hash to (o.outWidth.toLong() * o.outHeight)
    }

    private fun sha(f: File): String {
        val md = MessageDigest.getInstance("SHA-1")
        f.inputStream().use { ins ->
            val buf = ByteArray(65536)
            while (true) { val n = ins.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun regroup() {
        val files = hashes.keys.toList()
        val n = files.size
        val hv = LongArray(n) { hashes[files[it]] ?: 0L }
        val parent = IntArray(n) { it }
        fun find(x: Int): Int { var a = x; while (parent[a] != a) { parent[a] = parent[parent[a]]; a = parent[a] }; return a }
        for (i in 0 until n) {
            if (hv[i] == 0L) continue   // an all-flat picture: its fingerprint says nothing
            for (j in i + 1 until n) {
                if (hv[j] == 0L) continue
                if (java.lang.Long.bitCount(hv[i] xor hv[j]) <= threshold) {
                    val a = find(i); val b = find(j)
                    if (a != b) parent[a] = b
                }
            }
        }
        val byRoot = HashMap<Int, MutableList<File>>()
        for (i in 0 until n) byRoot.getOrPut(find(i)) { ArrayList() }.add(files[i])
        val out = byRoot.values.filter { it.size > 1 }.map { list ->
            val sorted = list.sortedWith(compareByDescending<File> { pixels[it] ?: 0L }.thenByDescending { it.length() }.thenBy { it.lastModified() })
            val best = sorted.first()
            val exact = sorted.all { it.length() == best.length() } && runCatching { sorted.map { sha(it) }.distinct().size == 1 }.getOrDefault(false)
            DupGroup(sorted, exact, best)
        }.sortedByDescending { g -> g.files.drop(1).sumOf { it.length() } }
        marked.clear()
        // identical copies: everything except the best one is marked, similar photos are left to the user
        out.filter { it.exact }.forEach { g -> marked.addAll(g.files.filter { it != g.best }) }
        groups = out
    }

    suspend fun deleteMarked(): Int {
        val l = marked.toList()
        val n = withContext(Dispatchers.IO) { l.count { it.delete() } }
        val gone = l.toSet()
        hashes = hashes.filterKeys { it !in gone }
        withContext(Dispatchers.Default) { regroup() }
        return n
    }
}

private fun fmtSize(b: Long): String = if (b < 1048576L) "%.0f KB".format(b / 1024f) else "%.1f MB".format(b / 1048576f)

@Composable
internal fun DupScreen() {
    KitBackHandler { if (Dup.scanning) Dup.stopScan() else Dup.active = false }
    var confirm by remember { mutableStateOf(false) }
    KitScreen("Duplikate & Ähnliche", onBack = { if (Dup.scanning) Dup.stopScan(); Dup.active = false }) {
        Column(Modifier.fillMaxSize()) {
            if (Dup.scanning) {
                Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text("Fotos werden verglichen …", style = MaterialTheme.typography.titleMedium)
                    LinearProgressIndicator(progress = { if (Dup.total == 0) 0f else Dup.done / Dup.total.toFloat() }, Modifier.fillMaxWidth().padding(vertical = 16.dp))
                    Text("${Dup.done} von ${Dup.total}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton({ Dup.stopScan() }, Modifier.padding(top = 16.dp)) { Text("Abbrechen") }
                }
            } else {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "Nur identisch", 5 to "Sehr ähnlich", 10 to "Ähnlich").forEach { (t, label) ->
                        FilterChip(Dup.threshold == t, {
                            Dup.threshold = t
                            MainScope().launch { withContext(Dispatchers.Default) { Dup.regroup() } }
                        }, { Text(label) })
                    }
                }
                val g = Dup.groups
                if (g.isEmpty()) {
                    Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                        Text(if (Dup.scanned) "Keine Duplikate gefunden. Mit „Ähnlich“ werden auch Serienbilder gezeigt." else "", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                } else {
                    val saved = Dup.marked.sumOf { it.length() }
                    Text("${g.size} Gruppen in „${Dup.source}“", Modifier.padding(horizontal = 16.dp, vertical = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp, vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(g, key = { it.best.path }) { grp ->
                            Card(Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp)) {
                                    Text((if (grp.exact) "Identisch" else "Ähnlich") + " · ${grp.files.size} Fotos · bis zu ${fmtSize(grp.files.drop(1).sumOf { it.length() })} sparen",
                                        style = MaterialTheme.typography.labelLarge)
                                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        grp.files.forEach { f ->
                                            val on = f in Dup.marked
                                            Column(Modifier.width120()) {
                                                Box(Modifier.size(120.dp).clip(RoundedCornerShape(12.dp)).background(Color.Black).clickable { if (on) Dup.marked.remove(f) else Dup.marked.add(f) }) {
                                                    AsyncImage(f, f.name, Kit.imageLoader, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                                    if (on) {
                                                        Box(Modifier.fillMaxSize().background(Color(0x99B71C1C)))
                                                        Icon(Icons.Filled.Delete, "Wird gelöscht", Modifier.align(Alignment.Center).size(36.dp), tint = Color.White)
                                                    }
                                                    if (f == grp.best) Text("Beste", Modifier.align(Alignment.TopStart).padding(6.dp).background(Color(0xCC2E7D32), RoundedCornerShape(6.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
                                                        color = Color.White, style = MaterialTheme.typography.labelSmall)
                                                }
                                                Text(fmtSize(f.length()), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${Dup.marked.size} markiert · ${fmtSize(saved)}", Modifier.weight(1f))
                        Button({ confirm = true }, enabled = Dup.marked.isNotEmpty()) { Text("Löschen") }
                    }
                }
            }
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text("${Dup.marked.size} Fotos löschen?") },
        text = { Text("Die markierten Fotos werden endgültig gelöscht. Die Fotos mit „Beste“ und alle nicht markierten bleiben.") },
        confirmButton = {
            TextButton({
                confirm = false
                MainScope().launch { val n = Dup.deleteMarked(); Kit.host.toast("$n Fotos gelöscht") }
            }) { Text("Löschen") }
        },
        dismissButton = { TextButton({ confirm = false }) { Text("Abbrechen") } },
    )
}

private fun Modifier.width120(): Modifier = this.then(Modifier.size(width = 120.dp, height = 156.dp))
