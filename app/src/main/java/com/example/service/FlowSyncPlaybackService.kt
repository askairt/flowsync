package com.example.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.example.MainActivity
import com.example.R

data class PlaybackBridgeState(
    val title: String = "FlowSync",
    val author: String = "MCFI Video Player",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false
)

interface PlaybackBridgeCallbacks {
    fun onTogglePlayPause()
    fun onPlayNext()
    fun onPlayPrevious()
    fun onStopPlayback()
    fun onSeekTo(positionMs: Long)
}

/**
 * Lightweight in-process bridge syncing FlowSyncViewModel with FlowSyncPlaybackService
 * for MediaSession lock-screen controls and persistent media playback notifications.
 */
object PlaybackBridge {
    @Volatile
    var state: PlaybackBridgeState = PlaybackBridgeState()

    @Volatile
    var callbacks: PlaybackBridgeCallbacks? = null

    @Volatile
    var isServiceRunning: Boolean = false
}

/**
 * Foreground MediaPlayback service that keeps audio/playback active in background or PiP
 * and exposes lock-screen & notification transport controls via Android MediaSession.
 */
class FlowSyncPlaybackService : Service() {

    companion object {
        private const val TAG = "FlowSyncPlaybackService"
        private const val CHANNEL_ID = "flowsync_media_playback"
        private const val NOTIFICATION_ID = 4102

        const val ACTION_SYNC = "com.example.service.ACTION_SYNC"
        const val ACTION_TOGGLE_PLAY_PAUSE = "com.example.service.ACTION_TOGGLE_PLAY_PAUSE"
        const val ACTION_NEXT = "com.example.service.ACTION_NEXT"
        const val ACTION_PREVIOUS = "com.example.service.ACTION_PREVIOUS"
        const val ACTION_STOP = "com.example.service.ACTION_STOP"

        fun startOrUpdate(context: Context) {
            // Never promote the service to the foreground when nothing is actually playing: on
            // Android 12+ a foreground start that is followed by an immediate stop is what produced
            // ForegroundServiceDidNotStartInTimeException. An already-running service is always
            // allowed to receive updated state.
            val snapshot = PlaybackBridge.state
            if (!PlaybackBridge.isServiceRunning && !snapshot.isPlaying) {
                Log.d(TAG, "Skipping foreground start: playback is idle")
                return
            }
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, FlowSyncPlaybackService::class.java).apply {
                action = ACTION_SYNC
            }
            runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    appCtx.startForegroundService(intent)
                } else {
                    appCtx.startService(intent)
                }
            }.onFailure { err ->
                Log.w(TAG, "Unable to start playback service: ${err.message}")
            }
        }

        fun updateIfRunning(context: Context) {
            if (!PlaybackBridge.isServiceRunning) return
            val appCtx = context.applicationContext
            val intent = Intent(appCtx, FlowSyncPlaybackService::class.java).apply {
                action = ACTION_SYNC
            }
            runCatching { appCtx.startService(intent) }
        }

        fun stop(context: Context) {
            val appCtx = context.applicationContext
            runCatching {
                appCtx.stopService(Intent(appCtx, FlowSyncPlaybackService::class.java))
            }
        }
    }

    private var mediaSession: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        PlaybackBridge.isServiceRunning = true
        ensureNotificationChannel()
        initMediaSession()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android 12+ kills the process with ForegroundServiceDidNotStartInTimeException when
        // startForegroundService() is not followed by startForeground() within the timeout.
        // Promote FIRST, unconditionally, before any action handling, early return or stopSelf().
        promoteToForeground(PlaybackBridge.state)

        when (intent?.action) {
            ACTION_TOGGLE_PLAY_PAUSE -> PlaybackBridge.callbacks?.onTogglePlayPause()
            ACTION_NEXT -> PlaybackBridge.callbacks?.onPlayNext()
            ACTION_PREVIOUS -> PlaybackBridge.callbacks?.onPlayPrevious()
            ACTION_STOP -> {
                PlaybackBridge.callbacks?.onStopPlayback()
                stopSelfSafely()
                return START_NOT_STICKY
            }
        }

        val snapshot = PlaybackBridge.state
        syncMediaSession(snapshot)
        // Refresh the notification with the latest metadata/actions now that the action ran.
        promoteToForeground(snapshot)
        return START_NOT_STICKY
    }

    /**
     * Calls startForeground() with a best-effort notification. A notification build failure must
     * never skip the foreground promotion, so a minimal notification is used as the last resort.
     */
    private fun promoteToForeground(snapshot: PlaybackBridgeState) {
        val notification = runCatching { buildNotification(snapshot) }.getOrElse { err ->
            Log.w(TAG, "Notification build failed (${err.message}); using minimal notification")
            buildMinimalNotification(snapshot)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        }.onFailure { err ->
            Log.w(TAG, "startForeground failed: ${err.message}")
        }
    }

    private fun buildMinimalNotification(state: PlaybackBridgeState): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        return builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(state.title.ifBlank { getString(R.string.app_name) })
            .setContentText(state.author.ifBlank { getString(R.string.app_name) })
            .setOngoing(false)
            .build()
    }

    override fun onDestroy() {
        PlaybackBridge.isServiceRunning = false
        mediaSession?.run {
            isActive = false
            release()
        }
        mediaSession = null
        super.onDestroy()
    }

    private fun stopSelfSafely() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val existing = manager.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    getString(R.string.notification_channel_playback),
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = getString(R.string.notification_channel_playback_desc)
                    setShowBadge(false)
                }
                manager.createNotificationChannel(channel)
            }
        }
    }

    private fun initMediaSession() {
        val session = MediaSession(this, "FlowSyncMediaSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() {
                    if (!PlaybackBridge.state.isPlaying) {
                        PlaybackBridge.callbacks?.onTogglePlayPause()
                    }
                }

                override fun onPause() {
                    if (PlaybackBridge.state.isPlaying) {
                        PlaybackBridge.callbacks?.onTogglePlayPause()
                    }
                }

                override fun onSkipToNext() {
                    PlaybackBridge.callbacks?.onPlayNext()
                }

                override fun onSkipToPrevious() {
                    PlaybackBridge.callbacks?.onPlayPrevious()
                }

                override fun onStop() {
                    PlaybackBridge.callbacks?.onStopPlayback()
                    stopSelfSafely()
                }

                override fun onSeekTo(pos: Long) {
                    PlaybackBridge.callbacks?.onSeekTo(pos)
                }
            })
            isActive = true
        }
        mediaSession = session
    }

    private fun syncMediaSession(state: PlaybackBridgeState) {
        val session = mediaSession ?: return
        val metadata = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, state.title.ifBlank { getString(R.string.app_name) })
            .putString(MediaMetadata.METADATA_KEY_ARTIST, state.author.ifBlank { getString(R.string.app_name) })
            .putLong(MediaMetadata.METADATA_KEY_DURATION, state.durationMs.coerceAtLeast(0L))
            .build()
        session.setMetadata(metadata)

        var actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SEEK_TO
        if (state.hasPrevious) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
        if (state.hasNext) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT

        val pbState = PlaybackState.Builder()
            .setActions(actions)
            .setState(
                if (state.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                state.positionMs.coerceAtLeast(0L),
                if (state.isPlaying) 1.0f else 0.0f
            )
            .build()
        session.setPlaybackState(pbState)
    }

    private fun buildNotification(state: PlaybackBridgeState): Notification {
        val contentIntent = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(state.title.ifBlank { getString(R.string.app_name) })
            .setContentText(state.author.ifBlank { getString(R.string.app_name) })
            .setContentIntent(contentIntent)
            .setOngoing(state.isPlaying)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)

        val compactIndices = mutableListOf<Int>()
        var actionIndex = 0

        if (state.hasPrevious) {
            builder.addAction(
                makeAction(
                    iconRes = android.R.drawable.ic_media_previous,
                    label = getString(R.string.queue_previous),
                    action = ACTION_PREVIOUS,
                    requestCode = 101
                )
            )
            compactIndices += actionIndex
            actionIndex++
        }

        builder.addAction(
            makeAction(
                iconRes = if (state.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                label = if (state.isPlaying) getString(R.string.cd_pause) else getString(R.string.cd_play),
                action = ACTION_TOGGLE_PLAY_PAUSE,
                requestCode = 102
            )
        )
        compactIndices += actionIndex
        actionIndex++

        if (state.hasNext) {
            builder.addAction(
                makeAction(
                    iconRes = android.R.drawable.ic_media_next,
                    label = getString(R.string.queue_next),
                    action = ACTION_NEXT,
                    requestCode = 103
                )
            )
            compactIndices += actionIndex
            actionIndex++
        }

        builder.addAction(
            makeAction(
                iconRes = android.R.drawable.ic_menu_close_clear_cancel,
                label = getString(R.string.action_close),
                action = ACTION_STOP,
                requestCode = 104
            )
        )

        val style = Notification.MediaStyle()
            .setShowActionsInCompactView(*compactIndices.take(3).toIntArray())
        mediaSession?.let { style.setMediaSession(it.sessionToken) }
        builder.style = style

        return builder.build()
    }

    private fun makeAction(
        iconRes: Int,
        label: String,
        action: String,
        requestCode: Int
    ): Notification.Action {
        val pi = PendingIntent.getService(
            this,
            requestCode,
            Intent(this, FlowSyncPlaybackService::class.java).apply { this.action = action },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Action.Builder(
            Icon.createWithResource(this, iconRes),
            label,
            pi
        ).build()
    }
}
