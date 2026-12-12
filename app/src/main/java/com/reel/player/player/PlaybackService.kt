package com.reel.player.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import com.reel.player.R

/** Keeps audio going when "Play in background" is on and the player is left. Shows play/pause/next in the shade. */
class PlaybackService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> PlayerController.toggle()
            ACTION_NEXT -> PlayerController.next()
            ACTION_PREV -> PlayerController.prev()
            ACTION_CLOSE -> { PlayerController.release(); stopSelf(); return START_NOT_STICKY }
        }
        if (!PlayerController.isActive) { stopSelf(); return START_NOT_STICKY }
        // Fire OS 7 / Android 9 has no foreground-service types
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) startForeground(ID, build(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        else startForeground(ID, build(this))
        return START_NOT_STICKY
    }

    companion object {
        private const val ID = 7
        private const val CHANNEL = "playback"
        const val ACTION_TOGGLE = "reel.toggle"; const val ACTION_NEXT = "reel.next"; const val ACTION_PREV = "reel.prev"; const val ACTION_CLOSE = "reel.close"
        var running = false; private set

        fun start(c: Context) { running = true; ContextCompat.startForegroundService(c, Intent(c, PlaybackService::class.java)) }
        fun stop(c: Context) { if (running) { running = false; c.stopService(Intent(c, PlaybackService::class.java)) } }
        fun refresh(c: Context?) { if (running && c != null) runCatching { c.getSystemService(NotificationManager::class.java).notify(ID, build(c)) } }

        private fun pi(c: Context, action: String) = PendingIntent.getService(c, action.hashCode(),
            Intent(c, PlaybackService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

        fun build(c: Context): Notification {
            val nm = c.getSystemService(NotificationManager::class.java)
            if (nm.getNotificationChannel(CHANNEL) == null)
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Playback", NotificationManager.IMPORTANCE_LOW))
            val open = PendingIntent.getActivity(c, 0, Intent(c, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(PlayerActivity.EXTRA_RESUME, true), PendingIntent.FLAG_IMMUTABLE)
            val item = PlayerController.current
            return NotificationCompat.Builder(c, CHANNEL)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(item?.label ?: "Reel IPTV")
                .setContentText(if (PlayerController.playing) "Playing" else "Paused")
                .setContentIntent(open)
                .setOngoing(PlayerController.playing)
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .addAction(android.R.drawable.ic_media_previous, "Previous", pi(c, ACTION_PREV))
                .addAction(if (PlayerController.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                    if (PlayerController.playing) "Pause" else "Play", pi(c, ACTION_TOGGLE))
                .addAction(android.R.drawable.ic_media_next, "Next", pi(c, ACTION_NEXT))
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Close", pi(c, ACTION_CLOSE))
                .setStyle(MediaStyle().setMediaSession(PlayerController.sessionToken).setShowActionsInCompactView(0, 1, 2))
                .build()
        }
    }
}
