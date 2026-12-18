package com.teest.filebrowser

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Asks for a password. [wrong] shows the "wrong password" hint; [busy] disables the button while it is checked. */
@Composable
fun PasswordDialog(title: String, name: String, wrong: Boolean, busy: Boolean, onSubmit: (String) -> Unit, onCancel: () -> Unit) {
    var pw by remember { mutableStateOf("") }
    var show by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(title) },
        text = {
            androidx.compose.foundation.layout.Column {
                Text(name, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                androidx.compose.foundation.layout.Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    pw, { pw = it }, Modifier.focusRequester(focus), singleLine = true, label = { Text("Passwort") }, isError = wrong,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        IconButton({ show = !show }) { Icon(if (show) Icons.Filled.VisibilityOff else Icons.Filled.Visibility, "Anzeigen") }
                    },
                    supportingText = if (wrong) ({ Text("Falsches Passwort") }) else null,
                )
            }
        },
        confirmButton = { TextButton({ onSubmit(pw) }, enabled = pw.isNotEmpty() && !busy) { Text("Öffnen") } },
        dismissButton = { TextButton(onCancel) { Text("Abbrechen") } },
    )
}

/** Password-protected PDFs: a readable copy without encryption is made in the cache; the original is never changed. */
object PdfLock {
    private val unlocked = HashMap<String, File>()
    private fun key(f: File) = f.path + ":" + f.lastModified()
    private fun dir(ctx: Context) = File(ctx.cacheDir, "pdf_unlocked")

    fun cached(f: File): File? = synchronized(unlocked) { unlocked[key(f)]?.takeIf { it.exists() } }

    /** Deletes all unlocked copies (called when the app starts and ends). */
    fun clear(ctx: Context) { synchronized(unlocked) { unlocked.clear() }; runCatching { dir(ctx).deleteRecursively() } }

    /** True if the system PDF renderer refuses the file because it needs a password to open. */
    fun isLocked(f: File): Boolean = try {
        ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { PdfRenderer(it).close() }
        false
    } catch (_: SecurityException) { true } catch (_: Throwable) { false }

    /** The unlocked copy, or null for a wrong password. */
    fun unlock(ctx: Context, f: File, password: String): File? {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        val d = dir(ctx).also { it.mkdirs() }
        val out = File(d, "${key(f).hashCode().toUInt()}_${f.name}")
        val doc = try { PDDocument.load(f, password) } catch (_: InvalidPasswordException) { return null }
        try {
            doc.isAllSecurityToBeRemoved = true
            doc.save(out)
        } finally { doc.close() }
        synchronized(unlocked) { unlocked[key(f)] = out }
        return out
    }
}

/** Opens a PDF; asks for the password first if it is protected. */
@Composable
fun PdfViewer(state: AppState, file: File) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var src by remember(file) { mutableStateOf<File?>(null) }
    var ask by remember(file) { mutableStateOf(false) }
    var wrong by remember(file) { mutableStateOf(false) }
    var busy by remember(file) { mutableStateOf(false) }
    LaunchedEffect(file) {
        val c = PdfLock.cached(file)
        if (c != null) src = c
        else if (withContext(Dispatchers.IO) { PdfLock.isLocked(file) }) ask = true
        else src = file
    }
    val s = src
    if (s != null) PdfViewerInner(state, s, file)
    else Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
        if (!ask) AppCircularProgress()
    }
    if (ask && s == null) PasswordDialog("PDF ist geschützt", file.name, wrong, busy, onSubmit = { pw ->
        busy = true; wrong = false
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { PdfLock.unlock(ctx, file, pw) } }
            busy = false
            val f = r.getOrNull()
            if (f != null) { src = f; ask = false }
            else if (r.isFailure) { toast(ctx, "PDF konnte nicht entschlüsselt werden"); state.pop() }
            else wrong = true
        }
    }, onCancel = { state.pop() })
}
