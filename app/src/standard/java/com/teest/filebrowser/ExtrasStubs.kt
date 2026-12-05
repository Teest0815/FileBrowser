package com.teest.filebrowser

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

// The slim edition has no music player and no 3D gallery; these stand-ins keep the shared code compiling.

const val ACTION_OPEN_GALLERY = "com.teest.filebrowser.OPEN_GALLERY"
const val ACTION_OPEN_MUSIC = "com.teest.filebrowser.OPEN_MUSIC"

class GalleryPrefs(@Suppress("UNUSED_PARAMETER") ctx: Context)

@Composable fun GalleryScreen(state: AppState) {}
@Composable fun GallerySettingsScreen(state: AppState) {}
@Composable fun MusicScreen(state: AppState) {}
@Composable fun NowPlayingScreen(state: AppState) {}

object MusicPlayer {
    val started = false
    fun hasQueue(ctx: Context) = false
    fun stopAll() {}
}

class PlayerUi {
    val count = 0
    val playing = false
}

@Composable fun rememberPlayerUi(): PlayerUi = remember { PlayerUi() }
@Composable fun MiniPlayer(ui: PlayerUi, onOpen: () -> Unit) {}
@Composable fun ExternalMiniPlayer() {}

object ExternalMedia {
    val active = false
    val playing = false
    fun start(ctx: Context) {}
}

fun playAudioFile(ctx: Context, state: AppState, f: java.io.File) { state.stack.add(Screen.MediaView(f)) }
