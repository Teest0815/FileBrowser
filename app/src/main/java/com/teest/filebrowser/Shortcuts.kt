package com.teest.filebrowser

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.pm.ShortcutInfoCompat
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.core.graphics.drawable.IconCompat
import androidx.exifinterface.media.ExifInterface
import java.io.File

const val ACTION_OPEN_SHORTCUT = "com.teest.filebrowser.OPEN_SHORTCUT"

/** Decodes any supported image, scaled so its longer side is at most [maxSide], with EXIF rotation applied. */
fun loadBitmapScaled(f: File, maxSide: Int): Bitmap? = runCatching {
    if (f.ext in IMAGE_CUSTOM_EXT) {
        val b = decodeCustomImage(f) ?: return null
        val s = maxSide.toFloat() / maxOf(b.width, b.height)
        return if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true) else b
    }
    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.path, o)
    var sample = 1
    while (o.outWidth / sample > maxSide * 2 || o.outHeight / sample > maxSide * 2) sample *= 2
    var b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    if (f.ext in setOf("jpg", "jpeg")) {
        val deg = when (ExifInterface(f.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1)) { 3 -> 180f; 6 -> 90f; 8 -> 270f; else -> 0f }
        if (deg != 0f) b = Bitmap.createBitmap(b, 0, 0, b.width, b.height, android.graphics.Matrix().apply { postRotate(deg) }, true)
    }
    val s = maxSide.toFloat() / maxOf(b.width, b.height)
    if (s < 1f) Bitmap.createScaledBitmap(b, (b.width * s).toInt().coerceAtLeast(1), (b.height * s).toInt().coerceAtLeast(1), true) else b
}.getOrNull()

private fun centerCrop(src: Bitmap, size: Int): Bitmap {
    val side = minOf(src.width, src.height)
    val sq = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
    return Bitmap.createScaledBitmap(sq, size, size, true)
}

private fun letterIcon(f: File, size: Int): Bitmap {
    val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val c = Canvas(bmp)
    val p = Paint(Paint.ANTI_ALIAS_FLAG)
    p.color = (if (f.isDirectory) androidx.compose.ui.graphics.Color(0xFFFFB300) else f.colorFor()).toArgb()
    c.drawRoundRect(RectF(0f, 0f, size.toFloat(), size.toFloat()), size * 0.22f, size * 0.22f, p)
    p.color = android.graphics.Color.WHITE
    p.textAlign = Paint.Align.CENTER
    p.isFakeBoldText = true
    val label = if (f.isDirectory) f.name.take(1).uppercase() else f.ext.take(4).uppercase().ifEmpty { "?" }
    p.textSize = size * (if (label.length > 3) 0.26f else 0.34f)
    c.drawText(label, size / 2f, size / 2f - (p.descent() + p.ascent()) / 2f, p)
    return bmp
}

fun shortcutIcon(f: File, custom: Bitmap?, size: Int = 192): Bitmap = when {
    custom != null -> centerCrop(custom, size)
    f.isFile && f.ext in IMAGE_EXT -> loadBitmapScaled(f, 512)?.let { centerCrop(it, size) } ?: letterIcon(f, size)
    else -> letterIcon(f, size)
}

fun createShortcut(ctx: Context, f: File, title: String, icon: Bitmap): Boolean {
    if (!ShortcutManagerCompat.isRequestPinShortcutSupported(ctx)) return false
    val intent = Intent(ctx, MainActivity::class.java).setAction(ACTION_OPEN_SHORTCUT).putExtra("path", f.path)
    val info = ShortcutInfoCompat.Builder(ctx, "file_${f.path.hashCode()}_${System.currentTimeMillis()}")
        .setShortLabel(title.ifBlank { f.name }.take(24))
        .setLongLabel(title.ifBlank { f.name })
        .setIcon(IconCompat.createWithBitmap(icon))
        .setIntent(intent)
        .build()
    return ShortcutManagerCompat.requestPinShortcut(ctx, info, null)
}

@Composable
fun ShortcutDialog(file: File, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var title by remember { mutableStateOf(file.nameWithoutExtension.ifEmpty { file.name }) }
    var custom by remember { mutableStateOf<Bitmap?>(null) }
    val preview = remember(custom) { shortcutIcon(file, custom, 128) }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) custom = runCatching {
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            var s = 1
            while (o.outWidth / s > 1024 || o.outHeight / s > 1024) s *= 2
            ctx.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = s }) }
        }.getOrNull()
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Verknüpfung auf Startseite") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Image(preview.asImageBitmap(), null, Modifier.size(64.dp).clip(RoundedCornerShape(14.dp)))
                    OutlinedTextField(title, { title = it }, label = { Text("Titel") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ pick.launch("image/*") }) { Text("Eigenes Bild …") }
                    if (custom != null) TextButton({ custom = null }) { Text("Zurücksetzen") }
                }
            }
        },
        confirmButton = {
            TextButton({
                val ok = createShortcut(ctx, file, title, shortcutIcon(file, custom))
                if (!ok) toast(ctx, "Dein Launcher unterstützt keine Verknüpfungen")
                onDismiss()
            }) { Text("Hinzufügen") }
        },
        dismissButton = { TextButton(onDismiss) { Text("Abbrechen") } },
    )
}
