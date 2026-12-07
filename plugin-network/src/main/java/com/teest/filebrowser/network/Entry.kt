package com.teest.filebrowser.network

import androidx.compose.runtime.Composable
import com.teest.filebrowser.kit.ComposeEntry

class Entry : ComposeEntry() {
    override fun onAttached() { Net.load(com.teest.filebrowser.kit.Kit.app) }
    @Composable override fun Content() { NetworkApp() }
}
