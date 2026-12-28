package com.reel.player

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.video.VideoFrameDecoder
import com.reel.player.data.History
import com.reel.player.data.Prefs
import com.reel.player.data.Servers

class ReelApp : Application(), SingletonImageLoader.Factory {
    override fun onCreate() {
        super.onCreate()
        app = this
        com.reel.player.data.AppLog.init(this)
        com.reel.player.ui.Tv.init(this)
        Prefs.init(this)
        Prefs.applyNightMode(this)
        com.reel.player.data.NetLibrary.init(this)
        Servers.init(this)
        History.init(this)
        com.reel.player.data.Playlists.init(this)
        com.reel.player.data.PlLibrary.init(this)
        com.reel.player.data.Epg.init(this)
        com.reel.player.data.Xtream.init(this)
        registerActivityLifecycleCallbacks(com.reel.player.remote.ForegroundWatch)
        com.reel.player.remote.RemoteServer.init(this)
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader =
        ImageLoader.Builder(context).components {
            add(VideoFrameDecoder.Factory())
            // try logos even when Android reports no internet: IPTV boxes often serve them on the home network
            add(coil3.network.okhttp.OkHttpNetworkFetcherFactory(connectivityChecker = { coil3.network.ConnectivityChecker.ONLINE }))
        }.build()

    companion object { lateinit var app: ReelApp }
}
