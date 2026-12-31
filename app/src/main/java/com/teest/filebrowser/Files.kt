package com.teest.filebrowser

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings
import android.os.StatFs
import android.webkit.MimeTypeMap
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Android
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.FolderZip
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.InsertDriveFile
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MenuBook
import androidx.compose.material.icons.filled.Slideshow
import androidx.compose.material.icons.filled.TableChart
import androidx.compose.material.icons.filled.ViewInAr
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.FileProvider
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.math.log10
import kotlin.math.pow

// formats Android / Coil can decode on their own (avif needs Android 12+, heic Android 9+)
val IMAGE_NATIVE_EXT = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "ico", "svg", "wbmp")
// formats decoded by the app itself (ImageDecoders.kt)
val IMAGE_CUSTOM_EXT = setOf("tga", "targa", "tif", "tiff", "psd", "dds", "pbm", "pgm", "ppm", "pcx", "xbm", "ras")
val IMAGE_EXT = IMAGE_NATIVE_EXT + IMAGE_CUSTOM_EXT
val VIDEO_EXT = setOf("mp4", "mkv", "webm", "3gp", "avi", "mov", "m4v", "ts")
val MIDI_EXT = setOf("mid", "midi", "imy", "ota")
val AUDIO_EXT = setOf("mp3", "wav", "ogg", "m4a", "flac", "aac", "opus", "3ga", "amr", "mka") + MIDI_EXT
val MODEL_EXT = setOf("stl")
val WORD_EXT = setOf("doc", "docx", "docm", "dot", "dotm", "dotx")
val PPT_EXT = setOf("ppt", "pptx", "pptm", "pot", "potm", "potx", "pps", "ppsx", "ppsm")
val XLS_EXT = setOf("xls", "xlsx", "xlsm", "xlt", "xltm", "xltx")
val CSV_EXT = setOf("csv", "tsv", "psv", "ssv")
val OFFICE_EXT = WORD_EXT + PPT_EXT + XLS_EXT + CSV_EXT + setOf("rtf", "xps", "oxps")
val MOBI_EXT = setOf("mobi", "azw", "azw3", "pdb")
val EBOOK_EXT = MOBI_EXT + "epub"
val MAIL_EXT = setOf("eml", "emlx", "msg", "oft")
val WEB_EXT = setOf("htm", "html", "xhtml")
val ARCHIVE_EXT = setOf("zip", "jar", "cbz") // plain zip containers
val ARCHIVE_ALL_EXT = ARCHIVE_EXT + setOf("rar", "cbr", "7z", "tar", "gz", "tgz", "bz2", "tbz2", "z")
val TEXT_EXT = setOf(
    "txt", "cfg", "conf", "log", "md", "json", "xml", "plist", "css", "js", "mjs", "ts", "kt", "kts",
    "java", "py", "c", "h", "cpp", "cc", "hpp", "cs", "sh", "bash", "yml", "yaml", "ini", "properties", "gradle",
    "sql", "lua", "mk", "m", "php", "ps1", "r", "swift", "vb", "go", "rs", "rb", "dart", "toml", "bat", "pl", "tsx", "jsx",
)
val DOC_EXT = setOf("pdf", "odt", "ods", "odp") + OFFICE_EXT + EBOOK_EXT + MAIL_EXT + WEB_EXT + TEXT_EXT

enum class Category(val label: String, val icon: ImageVector, val color: Color, val exts: Set<String>) {
    Images("Bilder", Icons.Filled.Image, Color(0xFF26A69A), IMAGE_EXT),
    Videos("Videos", Icons.Filled.Videocam, Color(0xFFEF5350), VIDEO_EXT),
    Audio("Audio", Icons.Filled.MusicNote, Color(0xFFAB47BC), AUDIO_EXT),
    Documents("Dokumente", Icons.Filled.Description, Color(0xFF2F6FED), DOC_EXT),
    Archives("Archive", Icons.Filled.FolderZip, Color(0xFFFFA726), ARCHIVE_ALL_EXT),
    Apps("Apps", Icons.Filled.Android, Color(0xFF66BB6A), setOf("apk")),
}

val File.ext: String get() = extension.lowercase()

fun File.isMail() = ext in MAIL_EXT || name.equals("winmail.dat", ignoreCase = true)

/** MPEG transport streams start with the sync byte 0x47 every 188 bytes; TypeScript files are text. */
fun File.looksLikeMpegTs(): Boolean = runCatching {
    inputStream().use { i ->
        val b = ByteArray(189)
        i.read(b) == 189 && b[0] == 0x47.toByte() && b[188] == 0x47.toByte()
    }
}.getOrDefault(false)

enum class Kind { Image, Pdf, Text, Media, Archive, Stl, Apk, Doc, Epub, Mail, Web, Unknown }

fun kindOf(f: File): Kind {
    val e = f.ext
    return when {
        e == "ts" -> if (f.looksLikeMpegTs()) Kind.Media else Kind.Text
        e in IMAGE_EXT -> Kind.Image
        e == "pdf" -> Kind.Pdf
        e == "apk" -> Kind.Apk
        e in MODEL_EXT -> Kind.Stl
        e in VIDEO_EXT || e in AUDIO_EXT -> Kind.Media
        e in ARCHIVE_ALL_EXT -> Kind.Archive
        e == "epub" -> Kind.Epub
        e in OFFICE_EXT || e in MOBI_EXT -> Kind.Doc
        f.isMail() -> Kind.Mail
        e in WEB_EXT -> Kind.Web
        e in TEXT_EXT -> Kind.Text
        else -> Kind.Unknown
    }
}

fun File.iconFor(): ImageVector = when {
    ext in IMAGE_EXT -> Icons.Filled.Image
    ext in VIDEO_EXT -> Icons.Filled.Videocam
    ext in AUDIO_EXT -> Icons.Filled.MusicNote
    ext == "pdf" -> Icons.Filled.PictureAsPdf
    ext in ARCHIVE_ALL_EXT -> Icons.Filled.FolderZip
    ext in MODEL_EXT -> Icons.Filled.ViewInAr
    ext in PPT_EXT -> Icons.Filled.Slideshow
    ext in XLS_EXT || ext in CSV_EXT -> Icons.Filled.TableChart
    ext in EBOOK_EXT -> Icons.Filled.MenuBook
    isMail() -> Icons.Filled.Email
    ext in WEB_EXT -> Icons.Filled.Language
    ext == "apk" -> Icons.Filled.Android
    ext in TEXT_EXT -> Icons.Filled.Code
    ext in DOC_EXT -> Icons.Filled.Description
    else -> Icons.Filled.InsertDriveFile
}

fun File.colorFor(): Color = when {
    ext in IMAGE_EXT -> Category.Images.color
    ext in VIDEO_EXT -> Category.Videos.color
    ext in AUDIO_EXT -> Category.Audio.color
    ext == "pdf" -> Color(0xFFE53935)
    ext in ARCHIVE_ALL_EXT -> Category.Archives.color
    ext in MODEL_EXT -> Color(0xFF5C6BC0)
    ext == "apk" -> Category.Apps.color
    ext in DOC_EXT -> Category.Documents.color
    else -> Color(0xFF78909C)
}

enum class SortMode(val label: String) { Name("Name"), Date("Datum"), Size("Größe") }

val storageRoot: File get() = Environment.getExternalStorageDirectory()

fun hasAllFilesAccess(): Boolean =
    if (android.os.Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
    else true // below API 30 the classic runtime permission is requested separately

fun listDir(dir: File, showHidden: Boolean, sort: SortMode, desc: Boolean = false): List<File> =
    sortFiles(dir.listFiles()?.toList().orEmpty().filter { showHidden || !it.name.startsWith(".") }, sort, desc)

fun sortFiles(all: List<File>, sort: SortMode, desc: Boolean = false): List<File> {
    // read modified/size once per file instead of on every comparison
    val keyed = when (sort) {
        SortMode.Name -> all.map { it to it.name.lowercase() as Comparable<*> }
        SortMode.Date -> all.map { it to (-it.lastModified()) as Comparable<*> }
        SortMode.Size -> all.map { it to (if (it.isFile) -it.length() else 0L) as Comparable<*> }
    }
    @Suppress("UNCHECKED_CAST")
    val cmp = compareBy<Pair<File, Comparable<*>>>({ !it.first.isDirectory }, { it.second as Comparable<Any> })
    val sorted = keyed.sortedWith(cmp).map { it.first }
    if (!desc) return sorted
    // reversed order, folders stay on top
    val (dirs, files) = sorted.partition { it.isDirectory }
    return dirs.reversed() + files.reversed()
}

data class Volume(val name: String, val root: File)

fun detectVolumes(ctx: Context): List<Volume> {
    val list = mutableListOf(Volume("Interner Speicher", storageRoot))
    var n = 0
    ctx.getExternalFilesDirs(null).drop(1).filterNotNull().forEach { d ->
        val root = File(d.absolutePath.substringBefore("/Android/data"))
        if (root.exists() && root.canRead() && list.none { it.root.path == root.path }) {
            n++
            list += Volume(if (n == 1) "SD-Karte" else "SD-Karte $n", root)
        }
    }
    return list
}

private fun skipDir(d: File, roots: List<File>) =
    d.name.startsWith(".") || (d.name == "Android" && roots.any { it.path == d.parent })

fun scanCategory(cat: Category, roots: List<File>, limit: Int = 4000): List<File> {
    val out = ArrayList<File>()
    for (root in roots) {
        root.walkTopDown().onEnter { d -> !skipDir(d, roots) }.forEach { f ->
            if (out.size < limit && f.isFile && f.ext in cat.exts) out.add(f)
        }
    }
    return out.sortedByDescending { it.lastModified() }
}

class SearchOpts(val query: String, val type: FileFilter, val minSize: Long, val maxAgeDays: Int, val content: Boolean) {
    /** Without a query at least one filter must be set, otherwise "search" would list the whole storage. */
    val active get() = query.isNotBlank() || type != FileFilter.All || minSize > 0 || maxAgeDays > 0
}

/** All words must be found (in any order); "*" and "?" work as wildcards; optionally inside small text files. */
fun searchFiles(root: File, roots: List<File>, o: SearchOpts, cancelled: () -> Boolean, limit: Int = 1000): List<File> {
    val words = o.query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val matchers = words.mapNotNull { nameMatcher(it) }
    val minTime = if (o.maxAgeDays > 0) System.currentTimeMillis() - o.maxAgeDays * 86_400_000L else 0L
    val out = ArrayList<File>()
    for (f in root.walkTopDown().onEnter { d -> !skipDir(d, roots) }) {
        if (out.size >= limit || cancelled()) break
        if (f == root) continue
        if (!o.type.matches(f)) continue
        if (o.minSize > 0 && (f.isDirectory || f.length() < o.minSize)) continue
        if (minTime > 0 && f.lastModified() < minTime) continue
        var ok = matchers.all { it(f.name) }
        if (!ok && o.content && f.isFile && f.ext in TEXT_EXT && f.length() < 2_000_000L) {
            ok = runCatching { val t = f.readText(); words.all { t.contains(it, ignoreCase = true) } }.getOrDefault(false)
        }
        if (ok) out.add(f)
    }
    return out
}

/** Copies or moves [files] into [dir]. Returns the number of successfully handled items. */
fun pasteInto(dir: File, files: List<File>, move: Boolean): Int {
    var ok = 0
    for (f in files) {
        if (!f.exists()) continue
        if (f.isDirectory && (dir.canonicalPath + "/").startsWith(f.canonicalPath + "/")) continue
        if (move && f.parentFile?.canonicalPath == dir.canonicalPath) { ok++; continue }
        val done = runCatching {
            if (move) {
                if (!f.renameTo(uniqueFile(dir, f.name))) {
                    copyRecursively(f, dir)
                    if (f.isDirectory) f.deleteRecursively() else f.delete()
                }
            } else copyRecursively(f, dir)
        }.isSuccess
        if (done) ok++
    }
    return ok
}

fun formatSize(bytes: Long): String {
    if (bytes <= 0) return "0 B"
    val units = arrayOf("B", "KB", "MB", "GB", "TB")
    val i = (log10(bytes.toDouble()) / 3).toInt().coerceIn(0, units.size - 1)
    return if (i == 0) "$bytes B" else "%.1f %s".format(bytes / 1000.0.pow(i), units[i])
}

private val dateFormat: DateFormat by lazy { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

fun formatDate(ms: Long): String = dateFormat.format(Date(ms))

fun storageInfo(root: File): Pair<Long, Long> {
    val st = StatFs(root.path)
    val total = st.blockCountLong * st.blockSizeLong
    val free = st.availableBlocksLong * st.blockSizeLong
    return total to free
}

fun mimeOf(f: File): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.ext) ?: "*/*"

fun uriFor(ctx: Context, f: File): Uri =
    FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)

fun openExternally(ctx: Context, f: File) {
    val i = Intent(Intent.ACTION_VIEW).setDataAndType(uriFor(ctx, f), mimeOf(f))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { ctx.startActivity(chooserFor(ctx, i, f.name), noAnim(ctx)) }
}

fun noAnim(ctx: Context): android.os.Bundle? =
    runCatching { android.app.ActivityOptions.makeCustomAnimation(ctx, android.R.anim.fade_in, 0).toBundle() }.getOrNull()

fun chooserFor(ctx: Context, i: Intent, title: String): Intent =
    Intent.createChooser(i, title).also { if (ctx !is android.app.Activity) it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }

fun shareFile(ctx: Context, f: File) {
    val i = Intent(Intent.ACTION_SEND).setType(mimeOf(f))
        .putExtra(Intent.EXTRA_STREAM, uriFor(ctx, f))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    runCatching { ctx.startActivity(chooserFor(ctx, i, f.name), noAnim(ctx)) }
}

fun uniqueFile(dir: File, name: String): File {
    var f = File(dir, name)
    if (!f.exists()) return f
    val base = name.substringBeforeLast('.', name)
    val ext = name.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
    var n = 1
    while (f.exists()) { f = File(dir, "$base ($n)$ext"); n++ }
    return f
}

fun copyRecursively(src: File, dstDir: File): File {
    val dst = uniqueFile(dstDir, src.name)
    if (src.isDirectory) src.copyRecursively(dst) else src.copyTo(dst)
    return dst
}

class RecentStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("recent", Context.MODE_PRIVATE)
    fun get(): List<File> =
        (prefs.getString("paths", "") ?: "").split('\n').filter { it.isNotBlank() }
            .map { File(it) }.filter { it.exists() }
    fun clear() = prefs.edit().remove("paths").apply()
    fun add(f: File) {
        val list = (listOf(f.path) + get().map { it.path }).distinct().take(20)
        prefs.edit().putString("paths", list.joinToString("\n")).apply()
    }
}

class PinStore(ctx: Context) {
    private val prefs = ctx.getSharedPreferences("pins", Context.MODE_PRIVATE)
    fun get(): List<File> =
        (prefs.getString("paths", "") ?: "").split('\n').filter { it.isNotBlank() }.map { File(it) }
    fun set(paths: List<String>) = prefs.edit().putString("paths", paths.joinToString("\n")).apply()
}

/** Starts the system package installer; asks for the "install unknown apps" permission first if needed. */
fun installApk(ctx: Context, f: File) {
    if (android.os.Build.VERSION.SDK_INT >= 26 && !ctx.packageManager.canRequestPackageInstalls()) {
        android.widget.Toast.makeText(ctx, "Bitte erlaube Files, Apps zu installieren – dann APK nochmal öffnen",
            android.widget.Toast.LENGTH_LONG).show()
        runCatching {
            ctx.startActivity(
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
        return
    }
    val i = Intent(Intent.ACTION_VIEW)
        .setDataAndType(uriFor(ctx, f), "application/vnd.android.package-archive")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    runCatching { ctx.startActivity(i) }
}

/** Packs one file into "<name>.zip" next to it. */
fun zipSingle(f: File): File? = runCatching {
    val out = uniqueFile(f.parentFile ?: storageRoot, f.nameWithoutExtension.ifEmpty { f.name } + ".zip")
    java.util.zip.ZipOutputStream(out.outputStream().buffered()).use { z ->
        z.putNextEntry(java.util.zip.ZipEntry(f.name))
        f.inputStream().use { it.copyTo(z) }
        z.closeEntry()
    }
    out
}.getOrNull()

/** Deletes everything the app cached (converted documents, extracted archive entries …). Shortcut data lives elsewhere. */
fun clearAppCache(ctx: Context) {
    runCatching { ctx.cacheDir.listFiles()?.forEach { it.deleteRecursively() } }
    runCatching { ctx.externalCacheDir?.listFiles()?.forEach { it.deleteRecursively() } }
}

fun dirSize(f: File?): Long = if (f == null || !f.exists()) 0L else if (f.isFile) f.length() else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }

/**
 * What the app keeps on the phone: label to bytes (biggest first). Everything in the app's data folder is counted, so the sum matches what
 * Android shows as "Daten"; folders without a friendly name are listed by their real name. The code the system compiled for the app is not in here.
 */
fun appDataSizes(ctx: Context): List<Pair<String, Long>> {
    val out = ArrayList<Pair<String, Long>>()
    val data = ctx.dataDir
    val names = mapOf(
        "cache" to "Zwischenspeicher", "code_cache" to "Plugin-Code (vorübersetzt)", "databases" to "Bildindex und Datenbanken",
        "app_webview" to "Webseiten-Daten", "shared_prefs" to "Einstellungen",
    )
    data.listFiles()?.forEach { top ->
        if (top.name == "files") {
            val plugins = File(top, "plugins")
            out.add("Plugins (APK und Code)" to dirSize(plugins))
            top.listFiles()?.filter { it.name != "plugins" }?.forEach { out.add("Eigene Daten: " + it.name to dirSize(it)) }
        } else if (top.name == "no_backup") {
            // system libraries keep their data here (ML Kit models, ...): show each one, not only the total
            top.listFiles()?.forEach { out.add("no_backup/" + it.name to dirSize(it)) }
        } else out.add((names[top.name] ?: ("Ordner " + top.name)) to dirSize(top))
    }
    // folders on the shared storage that Android counts to the app, too (Android/data/<app>)
    ctx.getExternalFilesDir(null)?.let { out.add("Externer App-Ordner (files)" to dirSize(it)) }
    ctx.externalCacheDir?.let { out.add("Externer Zwischenspeicher" to dirSize(it)) }
    ctx.obbDir?.let { if (it.exists()) out.add("OBB-Daten" to dirSize(it)) }
    return out.filter { it.second > 0 }.sortedByDescending { it.second }
}

fun appCacheSize(ctx: Context): Long =
    (listOfNotNull(ctx.cacheDir, ctx.externalCacheDir)).sumOf { d -> d.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
