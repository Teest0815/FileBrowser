package com.teest.filebrowser.music

import android.content.Context
import android.widget.Toast

val MIDI_EXT = setOf("mid", "midi", "imy", "ota")
val AUDIO_EXT = setOf("mp3", "wav", "ogg", "m4a", "flac", "aac", "opus", "3ga", "amr", "mka") + MIDI_EXT

fun toast(ctx: Context, msg: String) = Toast.makeText(ctx, msg, Toast.LENGTH_SHORT).show()
