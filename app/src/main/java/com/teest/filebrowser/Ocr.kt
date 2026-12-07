package com.teest.filebrowser

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

/** Reads the text of a picture with Google's on-device recognizer (comes with the Play services, so it adds no size to the app). null = not available. */
suspend fun recognizeText(bmp: Bitmap, rotation: Int): String? = suspendCancellableCoroutine { cont ->
    try {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
            .process(InputImage.fromBitmap(bmp, rotation))
            .addOnSuccessListener { if (cont.isActive) cont.resume(it.text) }
            .addOnFailureListener { if (cont.isActive) cont.resume(null) }
    } catch (_: Throwable) { if (cont.isActive) cont.resume(null) }
}

/** The text found in a picture; parts of it can be selected, or everything copied. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OcrSheet(text: String, onClose: () -> Unit) {
    val ctx = LocalContext.current
    ModalBottomSheet(onClose) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Text("Erkannter Text", style = MaterialTheme.typography.titleMedium)
            Text("Zum Markieren einzelner Teile lange auf den Text drücken.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 2.dp, bottom = 12.dp))
            SelectionContainer(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(text, style = MaterialTheme.typography.bodyLarge)
            }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.End) {
                TextButton({
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("Text", text))
                    toast(ctx, "Kopiert")
                }) { Text("Alles kopieren") }
                TextButton(onClose) { Text("Schließen") }
            }
        }
    }
}
