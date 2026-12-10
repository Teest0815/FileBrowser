package com.teest.filebrowser

import androidx.compose.foundation.layout.size
import android.graphics.RectF
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.imePadding
import androidx.compose.material.icons.filled.Save
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationWidget
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDChoice
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDPushButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDRadioButton
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import java.io.File
import kotlin.math.max
import kotlin.math.min

/** One input widget of a PDF form; [rect] is normalized (0..1) relative to the page, origin top-left. */
class FormWidget(
    val key: String, val kind: Int, val rect: RectF, val multiline: Boolean, val onValue: String?,
    val options: List<String>, val exports: List<String>, val readOnly: Boolean, val initial: String,
)

const val FK_TEXT = 0
const val FK_CHECK = 1
const val FK_RADIO = 2
const val FK_CHOICE = 3

fun hasForm(doc: PDDocument?): Boolean = try {
    doc?.documentCatalog?.acroForm?.fieldTree?.any { it is PDTerminalField && it !is PDPushButton && it !is PDSignatureField } == true
} catch (_: Throwable) { false }

fun readFormWidgets(doc: PDDocument, pageIndex: Int, values: SnapshotStateMap<String, String>): List<FormWidget> = try {
    val form = doc.documentCatalog.acroForm
    val page = doc.getPage(pageIndex)
    if (form == null || page.rotation % 360 != 0) emptyList() else {
        val map = java.util.IdentityHashMap<COSDictionary, PDTerminalField>()
        for (f in form.fieldTree) if (f is PDTerminalField) for (w in f.widgets) map[w.cosObject] = f
        val cb = page.cropBox
        val out = ArrayList<FormWidget>()
        for (a in page.annotations) {
            if (a !is PDAnnotationWidget) continue
            val f = map[a.cosObject] ?: continue
            if (f is PDPushButton || f is PDSignatureField || a.isHidden || a.isNoView) continue
            val r = a.rectangle ?: continue
            if (cb.width <= 0f || cb.height <= 0f) continue
            val nx = (r.lowerLeftX - cb.lowerLeftX) / cb.width
            val ny = (cb.upperRightY - r.upperRightY) / cb.height
            val rect = RectF(nx, ny, nx + r.width / cb.width, ny + r.height / cb.height)
            val key = f.fullyQualifiedName ?: continue
            val ro = f.isReadOnly
            val fw = when (f) {
                is PDTextField -> FormWidget(key, FK_TEXT, rect, f.isMultiline, null, emptyList(), emptyList(), ro, f.value ?: "")
                is PDCheckBox -> FormWidget(key, FK_CHECK, rect, false, null, emptyList(), emptyList(), ro, if (f.isChecked) "true" else "false")
                is PDRadioButton -> {
                    val on = f.onValues.toList().getOrNull(f.widgets.indexOf(a)) ?: continue
                    FormWidget(key, FK_RADIO, rect, false, on, emptyList(), emptyList(), ro, f.value ?: "Off")
                }
                is PDChoice -> FormWidget(key, FK_CHOICE, rect, false, null,
                    f.optionsDisplayValues.toList(), f.optionsExportValues.toList(), ro, f.value.firstOrNull() ?: "")
                else -> continue
            }
            if (key !in values) values[key] = fw.initial
            out.add(fw)
        }
        out
    }
} catch (_: Throwable) { emptyList() }

/** Text style chosen while filling in (per field): size in pt and font 0 = sans, 1 = serif, 2 = mono. */
class FormStyle {
    val sizes = androidx.compose.runtime.mutableStateMapOf<String, Float>()
    val fonts = androidx.compose.runtime.mutableStateMapOf<String, Int>()
    val bold = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()
    val italic = androidx.compose.runtime.mutableStateMapOf<String, Boolean>()
    var focused by mutableStateOf<String?>(null)
    var touched by mutableStateOf(false)
}

val FONT_NAMES = listOf("Helvetica", "Times", "Courier")
val PDF_FONTS = listOf(
    "Helv" to "HELVETICA", "HeBo" to "HELVETICA_BOLD", "HeOb" to "HELVETICA_OBLIQUE", "HeBO" to "HELVETICA_BOLD_OBLIQUE",
    "TiRo" to "TIMES_ROMAN", "TiBo" to "TIMES_BOLD", "TiIt" to "TIMES_ITALIC", "TiBI" to "TIMES_BOLD_ITALIC",
    "Cour" to "COURIER", "CoBo" to "COURIER_BOLD", "CoOb" to "COURIER_OBLIQUE", "CoBO" to "COURIER_BOLD_OBLIQUE",
)
fun pdfFontName(font: Int, b: Boolean, i: Boolean): String {
    val base = when (font) { 1 -> arrayOf("TiRo", "TiBo", "TiIt", "TiBI"); 2 -> arrayOf("Cour", "CoBo", "CoOb", "CoBO"); else -> arrayOf("Helv", "HeBo", "HeOb", "HeBO") }
    return base[if (b && i) 3 else if (b) 1 else if (i) 2 else 0]
}

val LocalFormStyle = androidx.compose.runtime.staticCompositionLocalOf { FormStyle() }

fun saveFormCopy(doc: PDDocument, values: Map<String, String>, out: File, sizes: Map<String, Float> = emptyMap(), fonts: Map<String, Int> = emptyMap(), bold: Map<String, Boolean> = emptyMap(), italic: Map<String, Boolean> = emptyMap(), extra: (PDDocument) -> Unit = {}): Boolean = try {
    val form = doc.documentCatalog.acroForm
    var failed = false
    if (form != null && values.isNotEmpty()) {
    runCatching {
        val dr = form.defaultResources ?: com.tom_roush.pdfbox.pdmodel.PDResources().also { form.defaultResources = it }
        val F = com.tom_roush.pdfbox.pdmodel.font.PDType1Font::class.java
        for ((n, c) in PDF_FONTS) dr.put(com.tom_roush.pdfbox.cos.COSName.getPDFName(n), F.getField(c).get(null) as com.tom_roush.pdfbox.pdmodel.font.PDFont)
    }
    for ((k, v) in values) {
        val f = form.getField(k) ?: continue
        try {
            when (f) {
                is PDCheckBox -> if (v == "true") f.check() else f.unCheck()
                is PDRadioButton -> f.setValue(v)
                is PDChoice -> {
                    val i = f.optionsDisplayValues.indexOf(v)
                    f.setValue(if (i >= 0 && i < f.optionsExportValues.size) f.optionsExportValues[i] else v)
                }
                is PDTextField -> {
                    if (k in sizes || k in fonts || k in bold || k in italic) {
                        val fn = pdfFontName(fonts[k] ?: 0, bold[k] == true, italic[k] == true)
                        f.defaultAppearance = "/$fn ${sizes[k] ?: 0f} Tf 0 g"
                    }
                    f.setValue(v)
                }
            }
        } catch (_: Throwable) { failed = true }
    }
    if (failed) form.needAppearances = true
    }
    extra(doc)
    doc.save(out)
    true
} catch (_: Throwable) { false }

@Composable
fun PdfFormOverlay(
    widgets: List<FormWidget>, values: SnapshotStateMap<String, String>, onEdit: () -> Unit,
    pw: Float, ph: Float, fit: Float, w: Float, h: Float,
    scale: () -> Float, offX: () -> Float, offY: () -> Float,
) {
    Layout(
        content = { widgets.forEach { wd -> FormFieldView(wd, values, onEdit, wd.rect.height() * ph * fit, fit) } },
        modifier = Modifier.fillMaxSize(),
    ) { ms, c ->
        val pls = ms.mapIndexed { i, m ->
            val wd = widgets[i]
            m.measure(Constraints.fixed(max(1, (wd.rect.width() * pw * fit).toInt()), max(1, (wd.rect.height() * ph * fit).toInt())))
        }
        layout(c.maxWidth, c.maxHeight) {
            val s = scale()
            val left = w / 2f + offX() - pw * fit * s / 2f
            val top = h / 2f + offY() - ph * fit * s / 2f
            for (i in pls.indices) {
                val r = widgets[i].rect
                val x = left + r.left * pw * fit * s
                val y = top + r.top * ph * fit * s
                if (x > w || y > h || x + pls[i].width * s < 0f || y + pls[i].height * s < 0f) continue
                pls[i].placeWithLayer(x.toInt(), y.toInt()) {
                    scaleX = s; scaleY = s; transformOrigin = TransformOrigin(0f, 0f)
                }
            }
        }
    }
}

private val FieldBg = Color(0xFFDDE8FF)

@Composable
private fun FormFieldView(wd: FormWidget, values: SnapshotStateMap<String, String>, onEdit: () -> Unit, basePx: Float, fit: Float) {
    val dens = LocalDensity.current
    val value = values[wd.key] ?: wd.initial
    val fs = LocalFormStyle.current
    val chosen = fs.sizes[wd.key]
    val fontPx = if (chosen != null) chosen * fit else if (wd.multiline) 11f * fit else min(basePx * 0.62f, 16f * fit)
    val family = when (fs.fonts[wd.key] ?: 0) { 1 -> FontFamily.Serif; 2 -> FontFamily.Monospace; else -> FontFamily.SansSerif }
    val style = TextStyle(color = Color.Black, fontSize = with(dens) { fontPx.coerceAtLeast(6f).toSp() }, fontFamily = family,
        fontWeight = if (fs.bold[wd.key] == true) androidx.compose.ui.text.font.FontWeight.Bold else null,
        fontStyle = if (fs.italic[wd.key] == true) androidx.compose.ui.text.font.FontStyle.Italic else null)
    when (wd.kind) {
        FK_TEXT -> BasicTextField(
            value, { values[wd.key] = it; onEdit() },
            Modifier.fillMaxSize().background(FieldBg).padding(horizontal = 2.dp).onFocusChanged {
                if (it.isFocused) fs.focused = wd.key else if (fs.focused == wd.key) fs.focused = null
            },
            readOnly = wd.readOnly, singleLine = !wd.multiline, textStyle = style,
            decorationBox = { inner ->
                Box(Modifier.fillMaxSize(), contentAlignment = if (wd.multiline) Alignment.TopStart else Alignment.CenterStart) { inner() }
            },
        )
        FK_CHECK -> Box(
            Modifier.fillMaxSize().background(FieldBg).clickable(enabled = !wd.readOnly) {
                values[wd.key] = if (value == "true") "false" else "true"; onEdit()
            },
            contentAlignment = Alignment.Center,
        ) { if (value == "true") Text("✓", style = style.copy(fontSize = with(dens) { (basePx * 0.8f).toSp() })) }
        FK_RADIO -> Box(
            Modifier.fillMaxSize().background(FieldBg).clickable(enabled = !wd.readOnly) {
                values[wd.key] = wd.onValue ?: "Off"; onEdit()
            },
            contentAlignment = Alignment.Center,
        ) { if (value == wd.onValue) Text("●", style = style.copy(fontSize = with(dens) { (basePx * 0.7f).toSp() })) }
        else -> {
            var open by remember { mutableStateOf(false) }
            Box(Modifier.fillMaxSize().background(FieldBg).clickable(enabled = !wd.readOnly) { open = true }, contentAlignment = Alignment.CenterStart) {
                Text(value + "  ▾", style = style, maxLines = 1, modifier = Modifier.padding(horizontal = 2.dp))
                AppMenu(open, { open = false }) {
                    wd.options.forEach { o -> DropdownMenuItem({ Text(o) }, { values[wd.key] = o; onEdit(); open = false }) }
                }
            }
        }
    }
}

/** Bottom-right: font controls for the focused text field (above the keyboard) and the save button. */
@Composable
fun FormBar(style: FormStyle, dirty: Boolean, modifier: Modifier, tint: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified, solid: androidx.compose.ui.graphics.Color = androidx.compose.ui.graphics.Color.Unspecified, onSave: () -> Unit) {
    val f = style.focused
    androidx.compose.foundation.layout.Column(
        modifier.androidx_imePadding().padding(16.dp),
        horizontalAlignment = Alignment.End,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp),
    ) {
        if (dirty || style.touched) {
            // same look as the page number (blurred tinted glass in the page's foreground colour), a square with only the symbol
            val fg = if (tint == androidx.compose.ui.graphics.Color.Unspecified) androidx.compose.material3.MaterialTheme.colorScheme.onSurface else tint
            val shape = androidx.compose.foundation.shape.RoundedCornerShape(20.dp)
            val solidFill = if (solid == androidx.compose.ui.graphics.Color.Unspecified) androidx.compose.material3.MaterialTheme.colorScheme.surfaceVariant else solid
            androidx.compose.material3.Surface(
                onSave, Modifier.size(64.dp).glass(shape, fg.copy(alpha = 0.16f), fg.copy(alpha = 0.14f).let { if (solid == androidx.compose.ui.graphics.Color.Unspecified) it else solidFill }, blur = true),
                shape = shape, color = androidx.compose.ui.graphics.Color.Transparent, contentColor = fg,
            ) {
                androidx.compose.foundation.layout.Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    androidx.compose.material3.Icon(androidx.compose.material.icons.Icons.Filled.Save, "Speichern", Modifier.size(30.dp))
                }
            }
        }
        if (f != null) androidx.compose.material3.Surface(
            shape = androidx.compose.foundation.shape.RoundedCornerShape(16.dp),
            color = androidx.compose.material3.MaterialTheme.colorScheme.surfaceVariant, shadowElevation = 6.dp,
        ) {
            androidx.compose.foundation.layout.Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                val size = style.sizes[f] ?: 12f
                androidx.compose.material3.TextButton({ style.sizes[f] = (size - 1f).coerceAtLeast(5f); style.touched = true }) { Text("A−") }
                Text("${size.toInt()} pt")
                androidx.compose.material3.TextButton({ style.sizes[f] = (size + 1f).coerceAtMost(48f); style.touched = true }) { Text("A+") }
                var open by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                Box {
                    androidx.compose.material3.TextButton({ open = true }) { Text(FONT_NAMES[style.fonts[f] ?: 0] + " ▾") }
                    AppMenu(open, { open = false }) {
                        FONT_NAMES.forEachIndexed { i, n ->
                            DropdownMenuItem({ Text(n) }, { style.fonts[f] = i; style.touched = true; open = false })
                        }
                    }
                }
                androidx.compose.material3.FilterChip(style.bold[f] == true, { style.bold[f] = style.bold[f] != true; style.touched = true }, { Text("F") },
                    modifier = Modifier.padding(horizontal = 2.dp))
                androidx.compose.material3.FilterChip(style.italic[f] == true, { style.italic[f] = style.italic[f] != true; style.touched = true }, { Text("K") },
                    modifier = Modifier.padding(horizontal = 2.dp))
            }
        }
    }
}

private fun Modifier.androidx_imePadding(): Modifier = this.imePadding()
