package com.teest.filebrowser

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Minimal reader for OLE2 / Compound File Binary containers (.doc, .xls, .ppt, .msg …). */
class Cfb(private val data: ByteArray) {
    private val bb = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
    private val sectorSize: Int
    private val miniSectorSize: Int
    private val miniCutoff: Int
    private var fat = IntArray(0)
    private var miniFat = IntArray(0)
    private var miniStream = ByteArray(0)

    private class Entry(val name: String, val type: Int, val left: Int, val right: Int, val child: Int, val start: Int, val size: Long)

    private val entries = ArrayList<Entry>()
    private val paths = LinkedHashMap<String, Int>()

    init {
        val sig = byteArrayOf(0xD0.toByte(), 0xCF.toByte(), 0x11, 0xE0.toByte(), 0xA1.toByte(), 0xB1.toByte(), 0x1A, 0xE1.toByte())
        require(data.size > 512 && data.copyOfRange(0, 8).contentEquals(sig)) { "Keine OLE2-Datei" }
        sectorSize = 1 shl bb.getShort(0x1E).toInt()
        miniSectorSize = 1 shl bb.getShort(0x20).toInt()
        miniCutoff = bb.getInt(0x38)
        val firstDir = bb.getInt(0x30)
        val firstMiniFat = bb.getInt(0x3C)
        val firstDifat = bb.getInt(0x44)
        val numDifat = bb.getInt(0x48)

        // FAT sector list: 109 entries in the header, the rest in DIFAT sectors
        val fatSectors = ArrayList<Int>()
        for (i in 0 until 109) { val s = bb.getInt(0x4C + i * 4); if (s >= 0) fatSectors.add(s) }
        var d = firstDifat
        var guard = 0
        while (d >= 0 && guard++ < numDifat + 1) {
            val off = sectorOffset(d)
            if (off + sectorSize > data.size) break
            for (i in 0 until sectorSize / 4 - 1) { val s = bb.getInt(off + i * 4); if (s >= 0) fatSectors.add(s) }
            d = bb.getInt(off + sectorSize - 4)
        }
        fat = IntArray(fatSectors.size * (sectorSize / 4))
        var fi = 0
        for (s in fatSectors) {
            val off = sectorOffset(s)
            for (i in 0 until sectorSize / 4) { if (off + i * 4 + 4 <= data.size) fat[fi] = bb.getInt(off + i * 4); fi++ }
        }

        // directory
        val dir = readNormal(firstDir, Long.MAX_VALUE)
        val db = ByteBuffer.wrap(dir).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until dir.size / 128) {
            val o = i * 128
            val nameLen = (db.getShort(o + 64).toInt() and 0xFFFF).coerceIn(2, 64)
            val name = String(dir, o, nameLen - 2, Charsets.UTF_16LE)
            entries.add(Entry(name, dir[o + 66].toInt(), db.getInt(o + 68), db.getInt(o + 72), db.getInt(o + 76),
                db.getInt(o + 116), db.getInt(o + 120).toLong() and 0xFFFFFFFFL))
        }
        require(entries.isNotEmpty()) { "Leeres Verzeichnis" }
        miniStream = readNormal(entries[0].start, entries[0].size)

        // mini FAT
        if (firstMiniFat >= 0) {
            val raw = readNormal(firstMiniFat, Long.MAX_VALUE)
            val rb = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
            miniFat = IntArray(raw.size / 4) { rb.getInt(it * 4) }
        }
        walk(entries[0].child, "", 0)
    }

    private fun sectorOffset(sid: Int) = (sid + 1) * sectorSize

    private fun walk(idx: Int, prefix: String, depth: Int) {
        if (idx < 0 || idx >= entries.size || depth > 2000) return
        val e = entries[idx]
        walk(e.left, prefix, depth + 1)
        if (e.type == 1 || e.type == 2) {
            val path = prefix + e.name
            paths[path] = idx
            if (e.type == 1) walk(e.child, "$path/", depth + 1)
        }
        walk(e.right, prefix, depth + 1)
    }

    private fun readNormal(start: Int, size: Long): ByteArray {
        val chain = ArrayList<Int>()
        var s = start
        var guard = 0
        while (s >= 0 && s < fat.size && guard++ < 10_000_000) { chain.add(s); s = fat[s] }
        val len = minOf(size, chain.size.toLong() * sectorSize).toInt()
        val out = ByteArray(len)
        var pos = 0
        for (sid in chain) {
            if (pos >= len) break
            val off = sectorOffset(sid)
            val n = minOf(sectorSize, len - pos, data.size - off)
            if (n <= 0) break
            System.arraycopy(data, off, out, pos, n)
            pos += n
        }
        return out
    }

    private fun readMini(start: Int, size: Long): ByteArray {
        val out = ByteArray(size.toInt())
        var pos = 0
        var s = start
        var guard = 0
        while (s >= 0 && s < miniFat.size && pos < out.size && guard++ < 10_000_000) {
            val off = s * miniSectorSize
            val n = minOf(miniSectorSize, out.size - pos, miniStream.size - off)
            if (n <= 0) break
            System.arraycopy(miniStream, off, out, pos, n)
            pos += n
            s = miniFat[s]
        }
        return out
    }

    fun has(path: String) = paths.containsKey(path)

    fun read(path: String): ByteArray? {
        val e = entries[paths[path] ?: return null]
        if (e.type != 2) return null
        return if (e.size < miniCutoff) readMini(e.start, e.size) else readNormal(e.start, e.size)
    }

    /** Names of the direct children of [prefix] ("" for the root, otherwise "dir/"). */
    fun children(prefix: String): List<String> =
        paths.keys.filter { it.startsWith(prefix) && it.length > prefix.length && !it.substring(prefix.length).contains('/') }
            .map { it.substring(prefix.length) }
}
