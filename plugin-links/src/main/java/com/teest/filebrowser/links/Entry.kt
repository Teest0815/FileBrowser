package com.teest.filebrowser.links

import android.os.Bundle
import androidx.compose.runtime.Composable
import com.teest.filebrowser.kit.ComposeEntry

class Entry : ComposeEntry() {
    @Composable override fun Content() { LinksApp() }

    /** A shortcut (or the app) asks to open a link. */
    override fun onRequest(extras: Bundle) {
        extras.getString("url")?.takeIf { it.isNotBlank() }?.let { Links.open(it) }
    }
}
