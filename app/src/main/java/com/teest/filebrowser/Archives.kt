package com.teest.filebrowser

import android.content.Context
import com.github.junrar.Archive
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import org.apache.commons.compress.compressors.gzip.GzipCompressorInputStream
import org.apache.commons.compress.compressors.z.ZCompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.util.zip.ZipFile

class ArchEntry(val path: String, val size: Long, val isDir: Boolean)

/** Passwords entered for encrypted ZIP files; kept in memory only, never written to disk. */
object ArchiveLock {
    private val pw = HashMap<String, String>()
    private fun z4(f: File, p: CharArray? = null) = net.lingala.zip4j.ZipFile(f, p)
    fun password(f: File): CharArray? = synchronized(pw) { pw[f.path] }?.toCharArray()
    fun isEncryptedZip(f: File): Boolean = archiveType(f) == ArchType.Zip && runCatching { z4(f).isEncrypted }.getOrDefault(false)
    fun needsPassword(f: File): Boolean = isEncryptedZip(f) && synchronized(pw) { pw[f.path] } == null
    /** Checks the password by reading the first encrypted entry (a wrong one fails there) and remembers it if it fits. */
    fun tryPassword(f: File, p: String): Boolean {
        val z = z4(f, p.toCharArray())
        val h = z.fileHeaders.firstOrNull { !it.isDirectory && it.isEncrypted }
        val ok = h == null || try {
            z.getInputStream(h).use { i ->
                if (h.uncompressedSize in 0..(4L shl 20)) { val b = ByteArray(8192); while (i.read(b) >= 0) { } } else i.read()
            }
            true
        } catch (_: Exception) { false }
        if (ok) synchronized(pw) { pw[f.path] = p }
        return ok
    }
    fun open(f: File) = z4(f, password(f))
}

private enum class ArchType { Zip, SevenZ, Rar, Tar, TarGz, TarBz2, Gz, Bz2, Z }

private fun archiveType(f: File): ArchType {
    // file content wins over the extension (a .cbr is often really a zip)
    val head = ByteArray(6)
    val n = runCatching { f.inputStream().use { it.read(head) } }.getOrDefault(0)
    if (n >= 4) {
        if (head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte()) return ArchType.Zip
        if (head[0] == 'R'.code.toByte() && head[1] == 'a'.code.toByte() && head[2] == 'r'.code.toByte()) return ArchType.Rar
        if (head[0] == '7'.code.toByte() && head[1] == 'z'.code.toByte() && head[2] == 0xBC.toByte()) return ArchType.SevenZ
    }
    val name = f.name.lowercase()
    return when {
        name.endsWith(".tar.gz") || name.endsWith(".tgz") -> ArchType.TarGz
        name.endsWith(".tar.bz2") || name.endsWith(".tbz2") -> ArchType.TarBz2
        name.endsWith(".tar") -> ArchType.Tar
        name.endsWith(".gz") -> ArchType.Gz
        name.endsWith(".bz2") -> ArchType.Bz2
        name.endsWith(".z") -> ArchType.Z
        name.endsWith(".7z") -> ArchType.SevenZ
        name.endsWith(".rar") || name.endsWith(".cbr") -> ArchType.Rar
        else -> ArchType.Zip
    }
}

private fun decompressed(f: File, t: ArchType): InputStream {
    val raw = BufferedInputStream(FileInputStream(f), 1 shl 16)
    return when (t) {
        ArchType.TarGz, ArchType.Gz -> GzipCompressorInputStream(raw)
        ArchType.TarBz2, ArchType.Bz2 -> BZip2CompressorInputStream(raw)
        ArchType.Z -> ZCompressorInputStream(raw)
        else -> raw
    }
}

/** .gz / .bz2 / .Z can hold a tar archive or a single file – look at the tar magic to tell. */
private fun holdsTar(f: File, t: ArchType): Boolean {
    if (t == ArchType.Tar || t == ArchType.TarGz || t == ArchType.TarBz2) return true
    return runCatching {
        decompressed(f, t).use { s ->
            val b = ByteArray(512)
            var read = 0
            while (read < 512) { val r = s.read(b, read, 512 - read); if (r < 0) break; read += r }
            read == 512 && String(b, 257, 5, Charsets.ISO_8859_1) == "ustar"
        }
    }.getOrDefault(false)
}

private fun rarName(h: com.github.junrar.rarfile.FileHeader) = h.fileName.replace('\\', '/')

private fun singleName(f: File): String = f.name.substringBeforeLast('.')

fun listArchive(f: File): List<ArchEntry> {
    val t = archiveType(f)
    return when (t) {
        ArchType.Zip -> if (ArchiveLock.isEncryptedZip(f)) ArchiveLock.open(f).fileHeaders.map { ArchEntry(it.fileName, it.uncompressedSize, it.isDirectory) }
        else ZipFile(f).use { z -> z.entries().asSequence().map { ArchEntry(it.name, it.size, it.isDirectory) }.toList() }
        ArchType.SevenZ -> @Suppress("DEPRECATION") SevenZFile(f).use { sz ->
            sz.entries.map { ArchEntry(it.name, it.size, it.isDirectory) }.toList()
        }
        ArchType.Rar -> Archive(f).use { a -> a.fileHeaders.map { ArchEntry(rarName(it), it.fullUnpackSize, it.isDirectory) } }
        else -> if (holdsTar(f, t)) {
            val out = ArrayList<ArchEntry>()
            TarArchiveInputStream(decompressed(f, t)).use { tar ->
                var e = tar.nextEntry
                while (e != null) { out.add(ArchEntry(e.name, e.size, e.isDirectory)); e = tar.nextEntry }
            }
            out
        } else listOf(ArchEntry(singleName(f), 0, false))
    }
}

private fun safeTarget(dir: File, path: String): File? {
    val out = File(dir, path)
    return if (out.canonicalPath.startsWith(dir.canonicalPath + File.separator)) out else null
}

/** Extracts one entry into the cache and returns the file. */
fun extractArchiveEntry(ctx: Context, f: File, path: String): File? {
    val dir = File(ctx.cacheDir, "arch/${f.name.hashCode()}_${f.length()}").also { it.mkdirs() }
    val out = safeTarget(dir, path) ?: return null
    if (out.exists() && out.length() > 0) return out
    out.parentFile?.mkdirs()
    val t = archiveType(f)
    when (t) {
        ArchType.Zip -> if (ArchiveLock.isEncryptedZip(f)) {
            val z = ArchiveLock.open(f)
            val h = z.getFileHeader(path) ?: return null
            z.getInputStream(h).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        } else ZipFile(f).use { z ->
            val e = z.getEntry(path) ?: return null
            z.getInputStream(e).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        }
        ArchType.SevenZ -> @Suppress("DEPRECATION") SevenZFile(f).use { sz ->
            val e = sz.entries.firstOrNull { it.name == path } ?: return null
            sz.getInputStream(e).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
        }
        ArchType.Rar -> Archive(f).use { a ->
            val h = a.fileHeaders.firstOrNull { rarName(it) == path } ?: return null
            out.outputStream().use { o -> a.extractFile(h, o) }
        }
        else -> if (holdsTar(f, t)) {
            TarArchiveInputStream(decompressed(f, t)).use { tar ->
                var e = tar.nextEntry
                while (e != null && e.name != path) e = tar.nextEntry
                if (e == null) return null
                out.outputStream().use { o -> tar.copyTo(o) }
            }
        } else decompressed(f, t).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
    }
    return out
}

/** Extracts everything into [dir] (path-traversal safe). */
fun extractArchiveAll(f: File, dir: File) {
    dir.mkdirs()
    val t = archiveType(f)
    when (t) {
        ArchType.Zip -> if (ArchiveLock.isEncryptedZip(f)) ArchiveLock.open(f).extractAll(dir.path) else FileInputStream(f).use { extractZip(it, dir) }
        ArchType.SevenZ -> @Suppress("DEPRECATION") SevenZFile(f).use { sz ->
            for (e in sz.entries) {
                val out = safeTarget(dir, e.name) ?: continue
                if (e.isDirectory) { out.mkdirs(); continue }
                out.parentFile?.mkdirs()
                sz.getInputStream(e).use { i -> out.outputStream().use { o -> i.copyTo(o) } }
            }
        }
        ArchType.Rar -> Archive(f).use { a ->
            for (h in a.fileHeaders) {
                val out = safeTarget(dir, rarName(h)) ?: continue
                if (h.isDirectory) { out.mkdirs(); continue }
                out.parentFile?.mkdirs()
                out.outputStream().use { o -> a.extractFile(h, o) }
            }
        }
        else -> if (holdsTar(f, t)) {
            TarArchiveInputStream(decompressed(f, t)).use { tar ->
                var e = tar.nextEntry
                while (e != null) {
                    val out = safeTarget(dir, e.name)
                    if (out != null) {
                        if (e.isDirectory) out.mkdirs()
                        else { out.parentFile?.mkdirs(); out.outputStream().use { o -> tar.copyTo(o) } }
                    }
                    e = tar.nextEntry
                }
            }
        } else {
            decompressed(f, t).use { i -> File(dir, singleName(f)).outputStream().use { o -> i.copyTo(o) } }
        }
    }
}
