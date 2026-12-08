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
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextPaint
import android.text.style.AbsoluteSizeSpan
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import java.io.File
import kotlin.math.max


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

private class Pager(val pdf: PdfDocument, val doc: Doc) {
    val PW = doc.pageW; val PH = doc.pageH
    val M = doc.margin.toFloat()
    val top = if (doc.header.isNotBlank()) max(M, 44f) else M
    val bottom = PH - (if (doc.footer.isNotBlank() || doc.pageNumbers) max(M, 48f) else M)
    val CW = PW - 2 * M
    var page: PdfDocument.Page? = null
    var n = 0
    var y = top
    // an image the text flows around: where it ends, how wide it is (with gap) and on which side
    var floatBottom = 0f; var floatW = 0f; var floatSide = 0; var floatPage = -1
    val canvas: Canvas get() = page!!.canvas

    fun newPage() { finish(); n++; page = pdf.startPage(PdfDocument.PageInfo.Builder(PW, PH, n).create()); y = top; floatPage = -1 }
    fun ensure(h: Float) { if (page == null) newPage() else if (y + h > bottom && y > top) newPage() }
    /** After a block that cannot flow around the image: continue below it. */
    fun clearFloat() { if (floatPage == n && y < floatBottom) y = floatBottom; floatPage = -1 }
    fun finish() {
        val p = page ?: return
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 9f; color = Color.GRAY }
        if (doc.header.isNotBlank()) { tp.textAlign = Paint.Align.CENTER; p.canvas.drawText(doc.header, PW / 2f, 28f, tp) }
        if (doc.footer.isNotBlank()) { tp.textAlign = Paint.Align.LEFT; p.canvas.drawText(doc.footer, M, PH - 26f, tp) }
        if (doc.pageNumbers) { tp.textAlign = Paint.Align.RIGHT; p.canvas.drawText("Seite $n", PW - M, PH - 26f, tp) }
        pdf.finishPage(p); page = null
    }
}

private fun layoutOf(text: CharSequence, paint: TextPaint, width: Int, align: Int, spacing: Float = 1.15f, left: IntArray? = null, right: IntArray? = null): StaticLayout =
    StaticLayout.Builder.obtain(text, 0, text.length, paint, max(1, width))
        .also { if (left != null && right != null) it.setIndents(left, right) }
        .setAlignment(when (align) { 1 -> Layout.Alignment.ALIGN_CENTER; 2 -> Layout.Alignment.ALIGN_OPPOSITE; else -> Layout.Alignment.ALIGN_NORMAL })
        .setLineSpacing(0f, spacing).setIncludePad(false).build()

private fun fontName(f: Int) = when (f) { 1 -> "serif"; 2 -> "monospace"; else -> "sans-serif" }

private fun basePaint(): TextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 12f; color = Color.BLACK; typeface = Typeface.SANS_SERIF }

/** The text of a paragraph with all its character formats as spans (StaticLayout understands them). */
private fun spannable(b: Blk): SpannableStringBuilder {
    val sb = SpannableStringBuilder(b.text)
    val cs = b.cs
    if (cs.size != b.text.length) return sb
    var i = 0
    while (i < cs.size) {
        var j = i; while (j < cs.size && cs[j] == cs[i]) j++
        val c = cs[i]
        val fl = Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
        sb.setSpan(TypefaceSpan(fontName(c.font)), i, j, fl)
        if (c.bold || c.italic) sb.setSpan(StyleSpan(if (c.bold && c.italic) Typeface.BOLD_ITALIC else if (c.bold) Typeface.BOLD else Typeface.ITALIC), i, j, fl)
        if (c.underline) sb.setSpan(UnderlineSpan(), i, j, fl)
        if (c.strike) sb.setSpan(StrikethroughSpan(), i, j, fl)
        sb.setSpan(ForegroundColorSpan(c.color), i, j, fl)
        sb.setSpan(AbsoluteSizeSpan(c.size, false), i, j, fl)
        i = j
    }
    return sb
}

/** Draws a text layout at x; long texts continue on the next page line by line. */
private fun Pager.drawText(l: StaticLayout, x: Float, w: Float) {
    val limit = bottom
    var i = 0
    while (i < l.lineCount) {
        ensure((l.getLineBottom(i) - l.getLineTop(i)).toFloat())
        val avail = limit - y
        var j = i
        while (j + 1 < l.lineCount && l.getLineBottom(j + 1) - l.getLineTop(i) <= avail) j++
        val h = (l.getLineBottom(j) - l.getLineTop(i)).toFloat()
        canvas.save()
        canvas.clipRect(x, y, x + w, y + h)
        canvas.translate(x, y - l.getLineTop(i))
        l.draw(canvas)
        canvas.restore()
        y += h
        i = j + 1
        if (i < l.lineCount) newPage()
    }
}

fun renderPdf(doc: Doc, out: File) {
    val pdf = PdfDocument()
    val pg = Pager(pdf, doc)
    val M = pg.M; val CW = pg.CW
    try {
        pg.newPage()
        var numbered = 0
        for (b in doc.blocks) {
            if (b.kind != "text") numbered = 0
            when (b.kind) {
                "text" -> {
                    numbered = if (b.list == 2) numbered + 1 else 0
                    val indent = if (b.list != 0) 22f else 0f
                    val src: CharSequence = if (b.text.isEmpty()) SpannableStringBuilder(" ").apply {
                        setSpan(AbsoluteSizeSpan(b.base.size, false), 0, 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    } else spannable(b)
                    val width = (CW - indent).toInt()
                    var l = layoutOf(src, basePaint(), width, b.align)
                    // next to a floating image: the first lines get shorter (indented on the image's side)
                    if (pg.floatPage == pg.n && pg.y < pg.floatBottom) {
                        val remain = pg.floatBottom - pg.y
                        repeat(2) {
                            var k = 0
                            while (k < l.lineCount && l.getLineTop(k) < remain) k++
                            if (k > 0) {
                                val ind = IntArray(k + 1) { if (it < k) pg.floatW.toInt() else 0 }
                                val zero = IntArray(k + 1)
                                l = if (pg.floatSide == 0) layoutOf(src, basePaint(), width, b.align, left = ind, right = zero)
                                else layoutOf(src, basePaint(), width, b.align, left = zero, right = ind)
                            }
                        }
                    }
                    if (b.list != 0) {
                        pg.ensure((l.getLineBottom(0) - l.getLineTop(0)).toFloat())
                        val mark = layoutOf(if (b.list == 1) "\u2022" else "$numbered.", basePaint().apply { textSize = (b.cs.firstOrNull() ?: b.base).size.toFloat() }, 22, 0)
                        pg.canvas.save(); pg.canvas.translate(M + 2f, pg.y); mark.draw(pg.canvas); pg.canvas.restore()
                    }
                    pg.drawText(l, M + indent, CW - indent)
                    pg.y += if ((b.cs.maxOfOrNull { it.size } ?: b.base.size) >= 18) 8f else 4f
                }
                "line" -> {
                    pg.clearFloat()
                    pg.ensure(14f)
                    val p = Paint().apply { color = Color.LTGRAY; strokeWidth = 1f }
                    pg.canvas.drawLine(M, pg.y + 6f, M + CW, pg.y + 6f, p)
                    pg.y += 14f
                }
                "break" -> { pg.clearFloat(); pg.newPage() }
                "image" -> {
                    val bmp = loadBitmap(File(b.path)) ?: continue
                    val flows = b.wrap && b.pct < 0.9f && b.align != 1
                    if (!flows) pg.clearFloat()
                    var w = CW * b.pct
                    var h = w * bmp.height / bmp.width
                    val maxH = pg.bottom - pg.top
                    if (h > maxH) { h = maxH; w = h * bmp.width / bmp.height }
                    pg.ensure(h)
                    val l = when (b.align) { 1 -> M + (CW - w) / 2f; 2 -> M + CW - w; else -> M }
                    pg.canvas.drawBitmap(bmp, null, RectF(l, pg.y, l + w, pg.y + h), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                    bmp.recycle()
                    if (flows) {
                        pg.floatBottom = pg.y + h + 6f; pg.floatW = w + 12f; pg.floatSide = if (b.align == 2) 2 else 0; pg.floatPage = pg.n
                    } else pg.y += h + 10f
                }
                "table" -> {
                    pg.clearFloat()
                    val cols = b.rows.maxOfOrNull { it.size } ?: 0
                    if (cols == 0) continue
                    val cw = CW / cols
                    val line = Paint().apply { color = Color.GRAY; strokeWidth = 0.7f; style = Paint.Style.STROKE }
                    val fill = Paint().apply { color = Color.rgb(230, 232, 238) }
                    b.rows.forEachIndexed { ri, row ->
                        val head = b.header && ri == 0
                        val paint = basePaint().apply { textSize = 11f; typeface = Typeface.create(Typeface.SANS_SERIF, if (head) Typeface.BOLD else Typeface.NORMAL) }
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
        }
        pg.finish()
        out.outputStream().use { pdf.writeTo(it) }
    } finally { pdf.close() }
}
