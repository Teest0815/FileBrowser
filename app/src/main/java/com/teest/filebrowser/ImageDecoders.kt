package com.teest.filebrowser

import android.graphics.Bitmap
import java.io.File
import java.util.zip.Inflater

// Small decoders for image formats Android cannot read itself. Each returns an ARGB bitmap or null.

private fun ByteArray.u8(i: Int) = this[i].toInt() and 0xFF
private fun ByteArray.u16le(i: Int) = u8(i) or (u8(i + 1) shl 8)
private fun ByteArray.u16be(i: Int) = (u8(i) shl 8) or u8(i + 1)
private fun ByteArray.u32le(i: Int) = u16le(i) or (u16le(i + 2) shl 16)
private fun ByteArray.u32be(i: Int) = (u16be(i) shl 16) or u16be(i + 2)
private fun argb(a: Int, r: Int, g: Int, b: Int) = (a shl 24) or (r shl 16) or (g shl 8) or b
private fun gray(v: Int) = argb(255, v, v, v)
private fun bmp(px: IntArray, w: Int, h: Int): Bitmap = Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)

fun decodeCustomImage(f: File): Bitmap? {
    if (f.length() > 150L * 1024 * 1024) return null
    return runCatching {
        val b = f.readBytes()
        when (f.ext) {
            "tga", "targa" -> decodeTga(b)
            "pbm", "pgm", "ppm" -> decodePnm(b)
            "pcx" -> decodePcx(b)
            "xbm" -> decodeXbm(String(b, Charsets.ISO_8859_1))
            "ras" -> decodeRas(b)
            "psd" -> decodePsd(b)
            "dds" -> decodeDds(b)
            "tif", "tiff" -> decodeTiff(b)
            else -> null
        }
    }.getOrNull()
}

/** PackBits run-length decoding shared by PSD and TIFF. */
private fun unpackBits(src: ByteArray, start: Int, len: Int, outLen: Int): ByteArray {
    val out = ByteArray(outLen)
    var i = start; val end = minOf(src.size, start + len); var o = 0
    while (i < end && o < outLen) {
        val n = src[i++].toInt()
        if (n >= 0) {
            val c = n + 1
            for (k in 0 until c) { if (i < end && o < outLen) out[o++] = src[i++] }
        } else if (n != -128) {
            val c = 1 - n
            if (i >= end) break
            val v = src[i++]
            for (k in 0 until c) { if (o < outLen) out[o++] = v }
        }
    }
    return out
}

// ───────── TGA ─────────
private fun decodeTga(d: ByteArray): Bitmap? {
    val idLen = d.u8(0); val cmapType = d.u8(1); val type = d.u8(2)
    val cmapStart = d.u16le(3); val cmapLen = d.u16le(5); val cmapBits = d.u8(7)
    val w = d.u16le(12); val h = d.u16le(14); val bpp = d.u8(16); val desc = d.u8(17)
    if (w <= 0 || h <= 0) return null
    var pos = 18 + idLen
    val noAlpha = (desc and 0x0F) == 0

    fun color(p: Int, bits: Int): Int = when (bits) {
        15, 16 -> {
            val v = d.u16le(p)
            val r = ((v shr 10) and 31) * 255 / 31; val g = ((v shr 5) and 31) * 255 / 31; val bl = (v and 31) * 255 / 31
            argb(255, r, g, bl)
        }
        24 -> argb(255, d.u8(p + 2), d.u8(p + 1), d.u8(p))
        32 -> argb(if (noAlpha) 255 else d.u8(p + 3), d.u8(p + 2), d.u8(p + 1), d.u8(p))
        else -> gray(d.u8(p))
    }

    val palette = IntArray(maxOf(cmapLen, 0))
    if (cmapType == 1) {
        val bytes = (cmapBits + 7) / 8
        for (i in 0 until cmapLen) { palette[i] = color(pos, cmapBits); pos += bytes }
    }
    val bytesPP = (bpp + 7) / 8
    val base = type and 7
    fun pixelAt(p: Int): Int = when (base) {
        1 -> palette.getOrElse(d.u8(p) - cmapStart) { 0 }
        3 -> gray(d.u8(p))
        else -> color(p, bpp)
    }
    if (base != 1 && base != 2 && base != 3) return null
    val px = IntArray(w * h)
    var i = 0
    if (type < 8) {
        while (i < px.size && pos + bytesPP <= d.size) { px[i++] = pixelAt(pos); pos += bytesPP }
    } else {
        while (i < px.size && pos < d.size) {
            val hd = d.u8(pos++); val cnt = (hd and 0x7F) + 1
            if (hd and 0x80 != 0) {
                val c = pixelAt(pos); pos += bytesPP
                for (k in 0 until cnt) if (i < px.size) px[i++] = c
            } else {
                for (k in 0 until cnt) { if (i < px.size && pos + bytesPP <= d.size) px[i++] = pixelAt(pos); pos += bytesPP }
            }
        }
    }
    if (desc and 0x20 == 0) { // bottom-left origin -> flip rows
        for (y in 0 until h / 2) for (x in 0 until w) {
            val a = y * w + x; val c = (h - 1 - y) * w + x
            val t = px[a]; px[a] = px[c]; px[c] = t
        }
    }
    return bmp(px, w, h)
}

// ───────── PBM / PGM / PPM ─────────
private fun decodePnm(d: ByteArray): Bitmap? {
    if (d.size < 3 || d[0] != 'P'.code.toByte()) return null
    val kind = d[1].toInt() - '0'.code
    if (kind !in 1..6) return null
    var p = 2
    fun token(): String {
        while (p < d.size) {
            val c = d[p].toInt().toChar()
            if (c == '#') { while (p < d.size && d[p].toInt().toChar() != '\n') p++ }
            else if (c.isWhitespace()) p++ else break
        }
        val s = p
        while (p < d.size && !d[p].toInt().toChar().isWhitespace()) p++
        return String(d, s, p - s)
    }
    val w = token().toInt(); val h = token().toInt()
    val maxv = if (kind == 1 || kind == 4) 1 else token().toInt()
    if (w <= 0 || h <= 0) return null
    val px = IntArray(w * h)
    fun scale(v: Int) = if (maxv == 255) v else v * 255 / maxv
    when (kind) {
        1 -> { // ascii bits, digits may be written without separators
            var i = 0
            while (i < px.size && p < d.size) {
                val c = d[p++].toInt().toChar()
                if (c == '0' || c == '1') px[i++] = if (c == '1') gray(0) else gray(255)
            }
        }
        2 -> for (i in px.indices) px[i] = gray(scale(token().toInt()))
        3 -> for (i in px.indices) { val r = scale(token().toInt()); val g = scale(token().toInt()); val b = scale(token().toInt()); px[i] = argb(255, r, g, b) }
        4 -> {
            p++ // single whitespace after the header
            val rowBytes = (w + 7) / 8
            for (y in 0 until h) for (x in 0 until w) {
                val byte = d.u8(p + y * rowBytes + x / 8)
                px[y * w + x] = if ((byte shr (7 - x % 8)) and 1 == 1) gray(0) else gray(255)
            }
        }
        5 -> {
            p++
            val wide = maxv > 255
            for (i in px.indices) { px[i] = gray(if (wide) d.u8(p + i * 2) else scale(d.u8(p + i))) }
        }
        else -> {
            p++
            val wide = maxv > 255
            val step = if (wide) 2 else 1
            for (i in px.indices) {
                val o = p + i * 3 * step
                px[i] = if (wide) argb(255, d.u8(o), d.u8(o + 2), d.u8(o + 4)) else argb(255, scale(d.u8(o)), scale(d.u8(o + 1)), scale(d.u8(o + 2)))
            }
        }
    }
    return bmp(px, w, h)
}

// ───────── PCX ─────────
private fun decodePcx(d: ByteArray): Bitmap? {
    if (d.u8(0) != 10) return null
    val bpp = d.u8(3)
    val w = d.u16le(8) - d.u16le(4) + 1; val h = d.u16le(10) - d.u16le(6) + 1
    val planes = d.u8(65); val bpl = d.u16le(66)
    if (w <= 0 || h <= 0) return null
    val lineLen = planes * bpl
    var pos = 128
    val px = IntArray(w * h)
    val pal = IntArray(256) { gray(it) }
    if (bpp == 8 && planes == 1 && d.size >= 769 && d.u8(d.size - 769) == 0x0C) {
        for (i in 0 until 256) { val o = d.size - 768 + i * 3; pal[i] = argb(255, d.u8(o), d.u8(o + 1), d.u8(o + 2)) }
    }
    val line = ByteArray(lineLen)
    for (y in 0 until h) {
        var n = 0
        while (n < lineLen && pos < d.size) {
            val b = d.u8(pos++)
            if (b and 0xC0 == 0xC0) {
                val cnt = b and 0x3F; val v = d[pos++]
                for (k in 0 until cnt) if (n < lineLen) line[n++] = v
            } else line[n++] = b.toByte()
        }
        for (x in 0 until w) {
            px[y * w + x] = when {
                bpp == 8 && planes == 1 -> pal[line[x].toInt() and 0xFF]
                bpp == 8 && planes >= 3 -> argb(255, line[x].toInt() and 0xFF, line[bpl + x].toInt() and 0xFF, line[2 * bpl + x].toInt() and 0xFF)
                bpp == 1 && planes == 1 -> if ((line[x / 8].toInt() shr (7 - x % 8)) and 1 == 1) gray(255) else gray(0)
                else -> return null
            }
        }
    }
    return bmp(px, w, h)
}

// ───────── XBM ─────────
private fun decodeXbm(s: String): Bitmap? {
    val w = Regex("_width\\s+(\\d+)").find(s)?.groupValues?.get(1)?.toInt() ?: return null
    val h = Regex("_height\\s+(\\d+)").find(s)?.groupValues?.get(1)?.toInt() ?: return null
    val body = s.substring(s.indexOf('{') + 1)
    val bytes = Regex("0[xX]([0-9a-fA-F]{1,2})").findAll(body).map { it.groupValues[1].toInt(16) }.toList()
    val rowBytes = (w + 7) / 8
    val px = IntArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        val v = bytes.getOrElse(y * rowBytes + x / 8) { 0 }
        px[y * w + x] = if ((v shr (x % 8)) and 1 == 1) gray(0) else gray(255)
    }
    return bmp(px, w, h)
}

// ───────── Sun raster ─────────
private fun decodeRas(d: ByteArray): Bitmap? {
    if (d.u32be(0) != 0x59A66A95) return null
    val w = d.u32be(4); val h = d.u32be(8); val depth = d.u32be(12)
    val type = d.u32be(20); val mapType = d.u32be(24); val mapLen = d.u32be(28)
    if (w <= 0 || h <= 0) return null
    var pos = 32
    val pal = IntArray(256) { gray(it) }
    if (mapType == 1 && mapLen > 0) {
        val n = mapLen / 3
        for (i in 0 until minOf(n, 256)) pal[i] = argb(255, d.u8(pos + i), d.u8(pos + n + i), d.u8(pos + 2 * n + i))
    }
    pos += mapLen
    val rowBytes = ((w * depth + 15) / 16) * 2
    val raw: ByteArray
    if (type == 2) {
        raw = ByteArray(rowBytes * h)
        var o = 0
        while (o < raw.size && pos < d.size) {
            val b = d.u8(pos++)
            if (b == 0x80) {
                val cnt = d.u8(pos++)
                if (cnt == 0) raw[o++] = 0x80.toByte()
                else { val v = d[pos++]; for (k in 0..cnt) if (o < raw.size) raw[o++] = v }
            } else raw[o++] = b.toByte()
        }
    } else raw = d.copyOfRange(pos, minOf(d.size, pos + rowBytes * h)).copyOf(rowBytes * h)
    val px = IntArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        val r = y * rowBytes
        px[y * w + x] = when (depth) {
            8 -> pal[raw.u8(r + x)]
            24 -> if (type == 3) argb(255, raw.u8(r + x * 3), raw.u8(r + x * 3 + 1), raw.u8(r + x * 3 + 2))
                  else argb(255, raw.u8(r + x * 3 + 2), raw.u8(r + x * 3 + 1), raw.u8(r + x * 3))
            32 -> argb(255, raw.u8(r + x * 4 + 3), raw.u8(r + x * 4 + 2), raw.u8(r + x * 4 + 1))
            1 -> if ((raw.u8(r + x / 8) shr (7 - x % 8)) and 1 == 1) gray(0) else gray(255)
            else -> return null
        }
    }
    return bmp(px, w, h)
}

// ───────── Photoshop (flattened composite) ─────────
private fun decodePsd(d: ByteArray): Bitmap? {
    if (String(d, 0, 4, Charsets.ISO_8859_1) != "8BPS") return null
    val channels = d.u16be(12); val h = d.u32be(14); val w = d.u32be(18)
    val depth = d.u16be(22); val mode = d.u16be(24)
    if (depth != 8 && depth != 16) return null
    var pos = 26
    pos += 4 + d.u32be(pos) // colour mode data
    pos += 4 + d.u32be(pos) // image resources
    pos += 4 + d.u32be(pos) // layer and mask info
    val comp = d.u16be(pos); pos += 2
    val bps = depth / 8
    val planes = Array(channels) { ByteArray(w * h) }
    when (comp) {
        0 -> for (c in 0 until channels) for (i in 0 until w * h) planes[c][i] = d[pos + (c * w * h + i) * bps]
        1 -> {
            val counts = IntArray(h * channels) { d.u16be(pos + 2 * it) }
            pos += 2 * h * channels
            for (c in 0 until channels) for (y in 0 until h) {
                val n = counts[c * h + y]
                val row = unpackBits(d, pos, n, w * bps)
                for (x in 0 until w) planes[c][y * w + x] = row[x * bps]
                pos += n
            }
        }
        else -> return null
    }
    fun p(c: Int, i: Int) = planes[c][i].toInt() and 0xFF
    val px = IntArray(w * h)
    for (i in px.indices) {
        px[i] = when {
            mode == 3 && channels >= 3 -> argb(if (channels >= 4) p(3, i) else 255, p(0, i), p(1, i), p(2, i))
            mode == 1 && channels >= 1 -> gray(p(0, i))
            mode == 4 && channels >= 4 -> argb(255, p(0, i) * p(3, i) / 255, p(1, i) * p(3, i) / 255, p(2, i) * p(3, i) / 255)
            else -> return null
        }
    }
    return bmp(px, w, h)
}

// ───────── DirectDraw Surface ─────────
private fun decodeDds(d: ByteArray): Bitmap? {
    if (String(d, 0, 4, Charsets.ISO_8859_1) != "DDS ") return null
    val h = d.u32le(12); val w = d.u32le(16)
    val fourCC = String(d, 84, 4, Charsets.ISO_8859_1)
    val bits = d.u32le(88)
    val masks = intArrayOf(d.u32le(92), d.u32le(96), d.u32le(100), d.u32le(104))
    val px = IntArray(w * h)
    val start = 128

    fun c565(v: Int) = intArrayOf(((v shr 11) and 31) * 255 / 31, ((v shr 5) and 63) * 255 / 63, (v and 31) * 255 / 31)

    if (fourCC == "DXT1" || fourCC == "DXT3" || fourCC == "DXT5") {
        val blockBytes = if (fourCC == "DXT1") 8 else 16
        val bw = (w + 3) / 4; val bh = (h + 3) / 4
        for (by in 0 until bh) for (bx in 0 until bw) {
            val o = start + (by * bw + bx) * blockBytes
            if (o + blockBytes > d.size) return bmp(px, w, h)
            val co = if (blockBytes == 16) o + 8 else o
            val c0 = d.u16le(co); val c1 = d.u16le(co + 2)
            val a = c565(c0); val b = c565(c1)
            val cols = Array(4) { IntArray(4) }
            cols[0] = intArrayOf(a[0], a[1], a[2], 255); cols[1] = intArrayOf(b[0], b[1], b[2], 255)
            if (c0 > c1 || fourCC != "DXT1") {
                cols[2] = intArrayOf((2 * a[0] + b[0]) / 3, (2 * a[1] + b[1]) / 3, (2 * a[2] + b[2]) / 3, 255)
                cols[3] = intArrayOf((a[0] + 2 * b[0]) / 3, (a[1] + 2 * b[1]) / 3, (a[2] + 2 * b[2]) / 3, 255)
            } else {
                cols[2] = intArrayOf((a[0] + b[0]) / 2, (a[1] + b[1]) / 2, (a[2] + b[2]) / 2, 255)
                cols[3] = intArrayOf(0, 0, 0, 0)
            }
            val idx = d.u32le(co + 4)
            val alpha = IntArray(16) { 255 }
            if (fourCC == "DXT3") {
                for (i in 0 until 16) alpha[i] = ((d.u8(o + i / 2) shr (4 * (i % 2))) and 15) * 17
            } else if (fourCC == "DXT5") {
                val a0 = d.u8(o); val a1 = d.u8(o + 1)
                val table = IntArray(8)
                table[0] = a0; table[1] = a1
                if (a0 > a1) for (i in 2..7) table[i] = ((8 - i) * a0 + (i - 1) * a1) / 7
                else { for (i in 2..5) table[i] = ((6 - i) * a0 + (i - 1) * a1) / 5; table[6] = 0; table[7] = 255 }
                var bitsv = 0L
                for (i in 0 until 6) bitsv = bitsv or (d.u8(o + 2 + i).toLong() shl (8 * i))
                for (i in 0 until 16) alpha[i] = table[((bitsv shr (3 * i)) and 7).toInt()]
            }
            for (py in 0 until 4) for (pxl in 0 until 4) {
                val x = bx * 4 + pxl; val y = by * 4 + py
                if (x >= w || y >= h) continue
                val c = cols[(idx shr (2 * (py * 4 + pxl))) and 3]
                px[y * w + x] = argb(if (fourCC == "DXT1") c[3] else alpha[py * 4 + pxl], c[0], c[1], c[2])
            }
        }
        return bmp(px, w, h)
    }
    if (bits == 24 || bits == 32) {
        val bytes = bits / 8
        fun comp(v: Int, mask: Int): Int {
            if (mask == 0) return 255
            val shift = Integer.numberOfTrailingZeros(mask)
            val width = Integer.bitCount(mask)
            return (((v and mask) ushr shift) * 255) / ((1 shl width) - 1)
        }
        for (i in px.indices) {
            val o = start + i * bytes
            if (o + bytes > d.size) break
            val v = if (bytes == 4) d.u32le(o) else d.u16le(o) or (d.u8(o + 2) shl 16)
            px[i] = argb(if (bits == 32 && masks[3] != 0) comp(v, masks[3]) else 255, comp(v, masks[0]), comp(v, masks[1]), comp(v, masks[2]))
        }
        return bmp(px, w, h)
    }
    return null
}

// ───────── TIFF (baseline, strips) ─────────
private fun decodeTiff(d: ByteArray): Bitmap? {
    val le = d[0] == 'I'.code.toByte()
    fun u16(p: Int) = if (le) d.u16le(p) else d.u16be(p)
    fun u32(p: Int) = if (le) d.u32le(p) else d.u32be(p)
    val ifd = u32(4)
    val count = u16(ifd)
    val tags = HashMap<Int, IntArray>()
    for (i in 0 until count) {
        val e = ifd + 2 + i * 12
        val tag = u16(e); val type = u16(e + 2); val n = u32(e + 4)
        val size = when (type) { 1, 2, 6, 7 -> 1; 3, 8 -> 2; 4, 9 -> 4; else -> 0 }
        if (size == 0 || n <= 0 || n > 1_000_000) continue
        val ptr = if (size * n <= 4) e + 8 else u32(e + 8)
        tags[tag] = IntArray(n) { k ->
            when (size) { 1 -> d.u8(ptr + k); 2 -> u16(ptr + k * 2); else -> u32(ptr + k * 4) }
        }
    }
    fun t(tag: Int, def: Int) = tags[tag]?.firstOrNull() ?: def
    val w = t(256, 0); val h = t(257, 0)
    val bits = t(258, 1); val comp = t(259, 1); val photo = t(262, 1)
    val spp = t(277, 1); val rps = t(278, h).coerceAtLeast(1)
    val predictor = t(317, 1); val extra = t(338, 0)
    if (w <= 0 || h <= 0 || tags.containsKey(322) || t(284, 1) != 1) return null
    if (bits != 8 && !(bits == 1 && spp == 1)) return null
    val offsets = tags[273] ?: return null
    val counts = tags[279] ?: IntArray(offsets.size) { Int.MAX_VALUE }
    val rowBytes = (w * spp * bits + 7) / 8
    val raster = ByteArray(rowBytes * h)
    for (s in offsets.indices) {
        val firstRow = s * rps
        if (firstRow >= h) break
        val rows = minOf(rps, h - firstRow)
        val expected = rows * rowBytes
        val len = minOf(counts[s], d.size - offsets[s])
        val strip = when (comp) {
            1 -> d.copyOfRange(offsets[s], offsets[s] + minOf(len, expected)).copyOf(expected)
            32773 -> unpackBits(d, offsets[s], len, expected)
            5 -> tiffLzw(d, offsets[s], len, expected)
            8, 32946 -> {
                val inf = Inflater()
                inf.setInput(d, offsets[s], len)
                val out = ByteArray(expected)
                var o = 0
                while (o < expected && !inf.finished()) { val n = inf.inflate(out, o, expected - o); if (n == 0) break; o += n }
                inf.end()
                out
            }
            else -> return null
        }
        if (predictor == 2 && bits == 8) {
            for (r in 0 until rows) for (x in spp until w * spp) {
                val i = r * rowBytes + x
                strip[i] = (strip[i] + strip[i - spp]).toByte()
            }
        }
        System.arraycopy(strip, 0, raster, firstRow * rowBytes, expected)
    }
    val cmap = tags[320]
    val px = IntArray(w * h)
    for (y in 0 until h) for (x in 0 until w) {
        val r = y * rowBytes
        px[y * w + x] = when {
            photo == 2 && spp >= 3 && bits == 8 -> argb(
                if (spp >= 4 && extra != 0) raster.u8(r + x * spp + 3) else 255,
                raster.u8(r + x * spp), raster.u8(r + x * spp + 1), raster.u8(r + x * spp + 2))
            photo == 3 && bits == 8 && cmap != null -> {
                val i = raster.u8(r + x); val n = cmap.size / 3
                argb(255, cmap.getOrElse(i) { 0 } shr 8, cmap.getOrElse(n + i) { 0 } shr 8, cmap.getOrElse(2 * n + i) { 0 } shr 8)
            }
            bits == 1 -> {
                val v = (raster.u8(r + x / 8) shr (7 - x % 8)) and 1
                gray(if ((v == 1) == (photo == 1)) 255 else 0)
            }
            photo == 0 -> gray(255 - raster.u8(r + x * spp))
            else -> gray(raster.u8(r + x * spp))
        }
    }
    return bmp(px, w, h)
}

private fun tiffLzw(src: ByteArray, off: Int, len: Int, outLen: Int): ByteArray {
    val out = ByteArray(outLen)
    var o = 0
    val table = arrayOfNulls<ByteArray>(4096)
    for (i in 0..255) table[i] = byteArrayOf(i.toByte())
    var next = 258; var bits = 9
    var buf = 0; var cnt = 0
    var p = off; val end = minOf(src.size, off + len)
    var prev: ByteArray? = null
    fun readCode(): Int {
        while (cnt < bits) {
            if (p >= end) return 257
            buf = (buf shl 8) or (src[p++].toInt() and 0xFF); cnt += 8
        }
        val code = (buf shr (cnt - bits)) and ((1 shl bits) - 1)
        cnt -= bits
        buf = buf and ((1 shl cnt) - 1)
        return code
    }
    while (o < outLen) {
        val code = readCode()
        if (code == 257) break
        if (code == 256) { next = 258; bits = 9; prev = null; continue }
        val pv = prev
        val entry: ByteArray = when {
            code < next && table[code] != null -> table[code]!!
            pv != null -> pv + pv[0]
            else -> break
        }
        for (b in entry) { if (o < outLen) out[o++] = b }
        if (pv != null && next < 4096) table[next++] = pv + entry[0]
        prev = entry
        bits = when { next + 1 >= 2048 -> 12; next + 1 >= 1024 -> 11; next + 1 >= 512 -> 10; else -> 9 }
    }
    return out
}
