package com.naqistudio.app.core.audio

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import androidx.core.content.ContextCompat
import com.naqistudio.app.MainActivity
import com.naqistudio.app.R
import java.io.Closeable

/**
 * Lightweight native lockscreen & Bluetooth media controls built strictly on
 * `android.media.session.MediaSession` + `Notification.MediaStyle` (zero extra Gradle deps!).
 */
class NaqiMediaController(
    private val context: Context,
    private val onTogglePlay: () -> Unit,
    private val onSeekMs: (Long) -> Unit,
    private val onStop: () -> Unit
) : Closeable {

    private val session = MediaSession(context, "NaqiStudioSession")
    private val notifManager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    private var receiverRegistered = false
    private var currentTitle = ""
    private var currentSubtitle = ""
    private var currentDurationMs = 0L

    private val actionReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_TOGGLE -> onTogglePlay()
                ACTION_STOP -> onStop()
            }
        }
    }

    init {
        ensureChannel()
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() { this@NaqiMediaController.onTogglePlay.invoke() }
            override fun onPause() { this@NaqiMediaController.onTogglePlay.invoke() }
            override fun onStop() { this@NaqiMediaController.onStop.invoke() }
            override fun onSeekTo(pos: Long) { this@NaqiMediaController.onSeekMs.invoke(pos) }
        })
        runCatching {
            val filter = IntentFilter().apply {
                addAction(ACTION_TOGGLE)
                addAction(ACTION_STOP)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(actionReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                context.registerReceiver(actionReceiver, filter)
            }
            receiverRegistered = true
        }
    }

    fun updateMetadata(title: String, subtitle: String, durationMs: Long) {
        currentTitle = title
        currentSubtitle = subtitle
        currentDurationMs = durationMs
        val meta = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
            .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
            .build()
        session.setMetadata(meta)
    }

    fun updatePlaybackState(isPlaying: Boolean, positionMs: Long) {
        val stateCode = if (isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        val state = PlaybackState.Builder()
            .setActions(
                PlaybackState.ACTION_PLAY or
                    PlaybackState.ACTION_PAUSE or
                    PlaybackState.ACTION_PLAY_PAUSE or
                    PlaybackState.ACTION_STOP or
                    PlaybackState.ACTION_SEEK_TO
            )
            .setState(stateCode, positionMs, if (isPlaying) 1.0f else 0.0f)
            .build()
        session.isActive = isPlaying
        session.setPlaybackState(state)
        if (isPlaying) {
            postMediaNotification(isPlaying = true)
        } else {
            clearNotification()
        }
    }

    fun clearNotification() {
        runCatching { notifManager.cancel(NOTIF_ID) }
    }

    private fun ensureChannel() {
        val ch = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notif_channel_media),
            NotificationManager.IMPORTANCE_LOW
        ).apply { setShowBadge(false) }
        notifManager.createNotificationChannel(ch)
    }

    private fun postMediaNotification(isPlaying: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val openIntent = PendingIntent.getActivity(
            context,
            NOTIF_ID,
            Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val toggleIntent = PendingIntent.getBroadcast(
            context,
            1,
            Intent(ACTION_TOGGLE).setPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getBroadcast(
            context,
            2,
            Intent(ACTION_STOP).setPackage(context.packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val toggleLabel = if (isPlaying) context.getString(R.string.action_pause) else context.getString(R.string.action_play)
        val toggleIcon = Icon.createWithResource(context, if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play)
        val stopIcon = Icon.createWithResource(context, android.R.drawable.ic_menu_close_clear_cancel)

        val notif = Notification.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_naqi)
            .setContentTitle(currentTitle.ifBlank { context.getString(R.string.app_name) })
            .setContentText(currentSubtitle.ifBlank { "Naqi Studio" })
            .setContentIntent(openIntent)
            .setOngoing(isPlaying)
            .addAction(Notification.Action.Builder(toggleIcon, toggleLabel, toggleIntent).build())
            .addAction(Notification.Action.Builder(stopIcon, context.getString(R.string.action_stop), stopIntent).build())
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1))
            .build()

        runCatching { notifManager.notify(NOTIF_ID, notif) }
    }

    override fun close() {
        clearNotification()
        session.isActive = false
        session.release()
        if (receiverRegistered) {
            runCatching { context.unregisterReceiver(actionReceiver) }
            receiverRegistered = false
        }
    }

    companion object {
        private const val CHANNEL_ID = "naqi_media_playback"
        private const val NOTIF_ID = 4202
        private const val ACTION_TOGGLE = "com.naqistudio.app.ACTION_MEDIA_TOGGLE"
        private const val ACTION_STOP = "com.naqistudio.app.ACTION_MEDIA_STOP"
    }
}
