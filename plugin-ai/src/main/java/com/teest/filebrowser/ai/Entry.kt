package com.teest.filebrowser.ai

import android.os.Bundle
import androidx.compose.runtime.Composable
import com.teest.filebrowser.kit.ComposeEntry
import com.teest.filebrowser.pluginapi.AiBridge

class Entry : ComposeEntry() {
    override fun onAttached() { AiBridge.service = AiServiceImpl }

    @Composable override fun Content() { AiApp() }

    /** The app asks to translate a text (from the picture, text or PDF viewer). */
    override fun onRequest(extras: Bundle) {
        extras.getString("translate")?.let { AiUi.openTranslate(it) }
    }
}
