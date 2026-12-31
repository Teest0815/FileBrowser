package com.teest.filebrowser

import android.os.Bundle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import com.teest.filebrowser.pluginapi.AiBridge
import com.teest.filebrowser.pluginapi.AiService
import com.teest.filebrowser.pluginapi.TextCallback
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** The AI plugin's service, or null if the plugin is not installed. */
fun aiService(ctx: android.content.Context): AiService? {
    if (!PluginManager.installed(ctx, "ai")) return null   // removed (maybe this session): nothing of the AI features is used
    AiBridge.service?.let { return it }
    PluginManager.entry(ctx, "ai")
    return AiBridge.service
}

/** Name (without extension) the AI suggests for a picture or scanned PDF, or null. */
suspend fun AiService.nameFor(path: String): String? = suspendCancellableCoroutine { c ->
    suggestName(path, object : TextCallback { override fun onText(text: String) { if (c.isActive) c.resume(text.takeIf { it.isNotBlank() }) } })
}

/** Folder name the AI suggests for a picture, or null. */
suspend fun AiService.folderFor(path: String): String? = suspendCancellableCoroutine { c ->
    contentFolder(path, object : TextCallback { override fun onText(text: String) { if (c.isActive) c.resume(text.takeIf { it.isNotBlank() }) } })
}

/**
 * "Translate" lives in the AI plugin now: this opens its translate screen with [initialText]. Without the plugin it says so.
 * (It keeps the old dialog's call shape, so the viewers did not change.)
 */
@Composable
fun TranslateDialog(initialText: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    LaunchedEffect(Unit) {
        val st = PluginManager.state
        if (st != null && PluginManager.installed(ctx, "ai") && PluginManager.request(ctx, "ai", Bundle().apply { putString("translate", initialText) })) {
            st.selected.clear(); st.stack.add(Screen.PluginView("ai"))
        } else toast(ctx, "Zum Übersetzen das Plugin „KI-Funktionen“ im Plugin-Store installieren")
        onDismiss()
    }
}
