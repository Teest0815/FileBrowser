package com.teest.filebrowser

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.pdf.PdfDocument
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/** Streams an existing PDF file to the print framework. */
class FilePrintAdapter(private val file: File, private val jobName: String) : PrintDocumentAdapter() {
    override fun onLayout(
        old: PrintAttributes?, new: PrintAttributes?, cancel: CancellationSignal?,
        cb: LayoutResultCallback, extras: Bundle?,
    ) {
        if (cancel?.isCanceled == true) { cb.onLayoutCancelled(); return }
        cb.onLayoutFinished(
            PrintDocumentInfo.Builder(jobName).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN).build(), true)
    }

    override fun onWrite(pages: Array<out PageRange>?, dest: ParcelFileDescriptor, cancel: CancellationSignal?, cb: WriteResultCallback) {
        try {
            file.inputStream().use { i -> FileOutputStream(dest.fileDescriptor).use { o -> i.copyTo(o) } }
            cb.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
        } catch (e: Exception) {
            cb.onWriteFailed(e.message)
        }
    }
}

fun printPdfFile(ctx: Context, pdf: File, name: String, media: PrintAttributes.MediaSize? = null) {
    val pm = ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager
    val attrs = PrintAttributes.Builder().apply { if (media != null) setMediaSize(media) }.build()
    pm.print(name, FilePrintAdapter(pdf, name), attrs)
}

fun isPrintable(f: File): Boolean = when (kindOf(f)) {
    Kind.Pdf, Kind.Image, Kind.Text, Kind.Doc, Kind.Web, Kind.Mail -> true
    else -> false
}

/** Entry point for "Drucken": PDFs directly, documents and text through a PDF conversion, images via the layout dialog. */
suspend fun printAnyFile(ctx: Context, f: File) {
    val pdf = withContext(Dispatchers.IO) {
        runCatching {
            if (f.ext == "pdf") f
            else {
                val dir = File(ctx.cacheDir, "print").apply { mkdirs() }
                dir.listFiles()?.forEach { it.delete() }
                if (kindOf(f) == Kind.Text) {
                    val esc = f.readText().take(2_000_000).replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                    val h = File(dir, f.nameWithoutExtension + ".html")
                    h.writeText("<tt>" + esc.replace("\n", "<br>").replace("  ", "&nbsp; ") + "</tt>")
                    documentToPdf(ctx, h, dir)
                } else documentToPdf(ctx, f, dir)
            }
        }.getOrNull()
    }
    if (pdf == null) toast(ctx, "Drucken nicht möglich") else printPdfFile(ctx, pdf, f.name)
}

enum class PrintScale(val label: String) { Fit("Einpassen"), Fill("Füllen"), Original("Originalgröße"), Custom("Breite") }

private fun placeRect(
    pw: Float, ph: Float, iw: Float, ih: Float, mode: PrintScale, cm: Float, ax: Int, ay: Int, margin: Float,
): RectF {
    val aw = pw - 2 * margin; val ah = ph - 2 * margin
    val s = when (mode) {
        PrintScale.Fit -> minOf(aw / iw, ah / ih)
        PrintScale.Fill -> maxOf(aw / iw, ah / ih)
        PrintScale.Original -> 72f / 300f
        PrintScale.Custom -> (cm / 2.54f * 72f) / iw
    }
    val dw = iw * s; val dh = ih * s
    val x = margin + (aw - dw) * ax / 2f
    val y = margin + (ah - dh) * ay / 2f
    return RectF(x, y, x + dw, y + dh)
}

private fun loadForPrint(f: File): Bitmap? = runCatching {
    if (f.ext in IMAGE_CUSTOM_EXT) decodeCustomImage(f)
    else {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var sample = 1
        while (maxOf(o.outWidth, o.outHeight) / sample > 3500) sample *= 2
        BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample })
    }
}.getOrNull()

@Composable
fun ImagePrintDialog(file: File, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val dims by produceState<Pair<Int, Int>?>(null, file) { value = withContext(Dispatchers.IO) { imageSize(file) } }
    var mode by remember { mutableStateOf(PrintScale.Fit) }
    var cm by remember { mutableFloatStateOf(10f) }
    var ax by remember { mutableIntStateOf(1) }
    var ay by remember { mutableIntStateOf(1) }
    var letter by remember { mutableStateOf(false) }
    var landscape by remember { mutableStateOf(false) }
    val d = dims
    val pageW = (if (letter) 612f else 595f).let { if (landscape) (if (letter) 792f else 842f) else it }
    val pageH = (if (letter) 792f else 842f).let { if (landscape) (if (letter) 612f else 595f) else it }
    val margin = 18f
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Bild drucken") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(!letter, { letter = false }, { Text("A4") })
                    FilterChip(letter, { letter = true }, { Text("Letter") })
                    FilterChip(!landscape, { landscape = false }, { Text("Hoch") })
                    FilterChip(landscape, { landscape = true }, { Text("Quer") })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PrintScale.values().take(2).forEach { m -> FilterChip(mode == m, { mode = m }, { Text(m.label) }) }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PrintScale.values().drop(2).forEach { m -> FilterChip(mode == m, { mode = m }, { Text(m.label) }) }
                }
                if (mode == PrintScale.Custom) {
                    Text("Breite: ${"%.1f".format(cm)} cm", style = MaterialTheme.typography.bodySmall)
                    Slider(cm, { cm = it }, valueRange = 2f..30f)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    // preview of the page with the placed image
                    val line = MaterialTheme.colorScheme.outline
                    val fillC = MaterialTheme.colorScheme.primary.copy(alpha = .45f)
                    Canvas(Modifier.width(110.dp).height((110f * pageH / pageW).dp).background(Color.White).border(1.dp, line)) {
                        if (d != null) {
                            val k = size.width / pageW
                            val r = placeRect(pageW, pageH, d.first.toFloat(), d.second.toFloat(), mode, cm, ax, ay, margin)
                            val l = maxOf(0f, r.left); val t = maxOf(0f, r.top)
                            val rr = minOf(pageW, r.right); val bb = minOf(pageH, r.bottom)
                            drawRect(fillC, Offset(l * k, t * k), Size((rr - l) * k, (bb - t) * k))
                        }
                    }
                    Column {
                        Text("Position", style = MaterialTheme.typography.bodySmall)
                        for (y in 0..2) Row {
                            for (x in 0..2) Box(
                                Modifier.padding(2.dp).size(30.dp).clip(RoundedCornerShape(6.dp))
                                    .background(if (x == ax && y == ay) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { ax = x; ay = y },
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton({
                val dd = d
                scope.launch {
                    val pdf = withContext(Dispatchers.IO) {
                        runCatching {
                            val bmp = loadForPrint(file) ?: return@runCatching null
                            val doc = PdfDocument()
                            val page = doc.startPage(PdfDocument.PageInfo.Builder(pageW.toInt(), pageH.toInt(), 1).create())
                            val c = page.canvas
                            c.clipRect(0f, 0f, pageW, pageH)
                            // coordinates are based on the real pixel size even if the bitmap was subsampled
                            val r = placeRect(pageW, pageH, (dd?.first ?: bmp.width).toFloat(), (dd?.second ?: bmp.height).toFloat(), mode, cm, ax, ay, margin)
                            c.drawBitmap(bmp, null, r, Paint(Paint.FILTER_BITMAP_FLAG))
                            doc.finishPage(page)
                            val dir = File(ctx.cacheDir, "print").apply { mkdirs() }
                            val out = File(dir, "bild.pdf")
                            out.outputStream().use { doc.writeTo(it) }
                            doc.close()
                            out
                        }.getOrNull()
                    }
                    if (pdf == null) toast(ctx, "Bild konnte nicht geladen werden")
                    else printPdfFile(ctx, pdf, file.name, (if (letter) PrintAttributes.MediaSize.NA_LETTER else PrintAttributes.MediaSize.ISO_A4).let { if (landscape) it.asLandscape() else it.asPortrait() })
                    onDismiss()
                }
            }) { Text("Drucken") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}

