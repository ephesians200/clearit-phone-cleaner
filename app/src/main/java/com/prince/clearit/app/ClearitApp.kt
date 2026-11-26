package com.prince.clearit.app

import android.app.Application
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.decode.VideoFrameDecoder
import dagger.hilt.android.HiltAndroidApp

@HiltAndroidApp
class ClearitApp : Application(), ImageLoaderFactory {
    override fun onCreate() {
        super.onCreate()
        // Reader copies (zip/apk) are temporary: wipe leftovers from a previous run.
        Thread { com.prince.clearit.core.storage.UriCache.purge(this) }.start()
    }

    /** Coil with a video-frame decoder so video thumbnails work for content:// URIs. */
    override fun newImageLoader(): ImageLoader =
        ImageLoader.Builder(this).components { add(VideoFrameDecoder.Factory()) }.crossfade(true).build()
}
