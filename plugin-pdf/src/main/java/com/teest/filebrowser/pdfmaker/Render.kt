package com.teest.filebrowser.pdfmaker

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.media.ExifInterface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import java.io.File
import kotlin.math.max
import kotlin.math.min

private const val PW = 595
private const val PH = 842
private const val M = 50f
private const val CW = PW - 2 * M
private const val LIMIT = PH - 60f

fun loadBitmap(f: File, maxSide: Int = 1800): Bitmap? {
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, o)
    if (o.outWidth <= 0) return null
    var s = 1
    while (max(o.outWidth, o.outHeight) / s > maxSide) s *= 2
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

private class Pager(val pdf: PdfDocument, val numbers: Boolean) {
    var page: PdfDocument.Page? = null
    var n = 0
    var y = M
    val canvas: Canvas get() = page!!.canvas

    fun newPage() { finish(); n++; page = pdf.startPage(PdfDocument.PageInfo.Builder(PW, PH, n).create()); y = M }
    fun ensure(h: Float) { if (page == null) newPage() else if (y + h > LIMIT && y > M) newPage() }
    fun finish() {
        val p = page ?: return
        if (numbers) {
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = Color.GRAY; textAlign = Paint.Align.CENTER }
            p.canvas.drawText("Seite $n", PW / 2f, PH - 28f, tp)
        }
        pdf.finishPage(p); page = null
    }
}

private fun paintFor(style: Int, bold: Boolean, italic: Boolean): TextPaint {
    val size = when (style) { 0 -> 26f; 1 -> 18f; else -> 12f }
    val b = bold || style < 2
    val face = when { b && italic -> Typeface.BOLD_ITALIC; b -> Typeface.BOLD; italic -> Typeface.ITALIC; else -> Typeface.NORMAL }
    return TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size; color = Color.BLACK; typeface = Typeface.create(Typeface.SANS_SERIF, face) }
}

private fun layoutOf(text: String, paint: TextPaint, width: Int, align: Int): StaticLayout =
    StaticLayout.Builder.obtain(text, 0, text.length, paint, max(1, width))
        .setAlignment(when (align) { 1 -> Layout.Alignment.ALIGN_CENTER; 2 -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_NORMAL })
        .setLineSpacing(0f, 1.2f).setIncludePad(false).build()

/** Draws a text layout; long texts continue on the next page line by line. */
private fun Pager.drawText(l: StaticLayout) {
    var i = 0
    while (i < l.lineCount) {
        ensure((l.getLineBottom(i) - l.getLineTop(i)).toFloat())
        val avail = LIMIT - y
        var j = i
        while (j + 1 < l.lineCount && l.getLineBottom(j + 1) - l.getLineTop(i) <= avail) j++
        val h = (l.getLineBottom(j) - l.getLineTop(i)).toFloat()
        canvas.save()
        canvas.clipRect(M, y, M + CW, y + h)
        canvas.translate(M, y - l.getLineTop(i))
        l.draw(canvas)
        canvas.restore()
        y += h
        i = j + 1
        if (i < l.lineCount) newPage()
    }
}

fun renderPdf(doc: Doc, out: File) {
    val pdf = PdfDocument()
    val pg = Pager(pdf, doc.pageNumbers)
    try {
        pg.newPage()
        for (b in doc.blocks) when (b.kind) {
            "text" -> {
                if (b.text.isBlank()) { pg.y += 12f; continue }
                pg.drawText(layoutOf(b.text, paintFor(b.style, b.bold, b.italic), CW.toInt(), b.align))
                pg.y += if (b.style == 0) 14f else if (b.style == 1) 10f else 8f
            }
            "line" -> {
                pg.ensure(14f)
                val p = Paint().apply { color = Color.LTGRAY; strokeWidth = 1f }
                pg.canvas.drawLine(M, pg.y + 6f, M + CW, pg.y + 6f, p)
                pg.y += 14f
            }
            "break" -> pg.newPage()
            "image" -> {
                val bmp = loadBitmap(File(b.path)) ?: continue
                var w = CW * b.pct
                var h = w * bmp.height / bmp.width
                if (h > LIMIT - M) { h = LIMIT - M; w = h * bmp.width / bmp.height }
                pg.ensure(h)
                val l = when (b.align) { 1 -> M + (CW - w) / 2f; 2 -> M + CW - w; else -> M }
                pg.canvas.drawBitmap(bmp, null, RectF(l, pg.y, l + w, pg.y + h), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                bmp.recycle()
                pg.y += h + 10f
            }
            "table" -> {
                val cols = b.rows.maxOfOrNull { it.size } ?: 0
                if (cols == 0) continue
                val cw = CW / cols
                val line = Paint().apply { color = Color.GRAY; strokeWidth = 0.7f; style = Paint.Style.STROKE }
                val fill = Paint().apply { color = Color.rgb(230, 232, 238) }
                b.rows.forEachIndexed { ri, row ->
                    val head = b.header && ri == 0
                    val paint = paintFor(2, head, false).apply { textSize = 11f }
                    val ls = (0 until cols).map { c -> layoutOf(row.getOrElse(c) { "" }, paint, (cw - 10f).toInt(), 0) }
                    val h = max(ls.maxOf { it.height }.toFloat(), 14f) + 10f
                    pg.ensure(h)
                    if (head) pg.canvas.drawRect(M, pg.y, M + CW, pg.y + h, fill)
                    ls.forEachIndexed { c, l ->
                        pg.canvas.save(); pg.canvas.translate(M + c * cw + 5f, pg.y + 5f); l.draw(pg.canvas); pg.canvas.restore()
                        pg.canvas.drawRect(M + c * cw, pg.y, M + (c + 1) * cw, pg.y + h, line)
                    }
                    pg.y += h
                }
                pg.y += 12f
            }
        }
        pg.finish()
        out.outputStream().use { pdf.writeTo(it) }
    } finally { pdf.close() }
}
