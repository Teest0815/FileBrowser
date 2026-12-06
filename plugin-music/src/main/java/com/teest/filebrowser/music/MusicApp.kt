package com.teest.filebrowser.music

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory

class MusicApp : Application(), ImageLoaderFactory {
    override fun newImageLoader(): ImageLoader = ImageLoader.Builder(this)
        .components {
            add(AudioCoverKeyer())
            add(AudioCoverFetcher.Factory())
        }
        .crossfade(false)
        .diskCache(null)
        .build()
}
