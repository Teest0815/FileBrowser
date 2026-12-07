package com.teest.filebrowser.cleaner

import androidx.compose.runtime.Composable
import com.teest.filebrowser.kit.ComposeEntry

class Entry : ComposeEntry() {
    @Composable override fun Content() { CleanerApp() }
}
