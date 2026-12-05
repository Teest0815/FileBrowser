package com.teest.filebrowser

import android.graphics.RectF
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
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

fun saveFormCopy(doc: PDDocument, values: Map<String, String>, out: File): Boolean = try {
    val form = doc.documentCatalog.acroForm ?: throw IllegalStateException()
    var failed = false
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
                is PDTextField -> f.setValue(v)
            }
        } catch (_: Throwable) { failed = true }
    }
    if (failed) form.needAppearances = true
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
    val fontPx = if (wd.multiline) 11f * fit else min(basePx * 0.62f, 16f * fit)
    val style = TextStyle(color = Color.Black, fontSize = with(dens) { fontPx.coerceAtLeast(6f).toSp() })
    when (wd.kind) {
        FK_TEXT -> BasicTextField(
            value, { values[wd.key] = it; onEdit() }, Modifier.fillMaxSize().background(FieldBg).padding(horizontal = 2.dp),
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
                DropdownMenu(open, { open = false }) {
                    wd.options.forEach { o -> DropdownMenuItem({ Text(o) }, { values[wd.key] = o; onEdit(); open = false }) }
                }
            }
        }
    }
}
