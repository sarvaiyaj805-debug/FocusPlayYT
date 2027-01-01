package com.cineplay.focusyt

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media.session.MediaButtonReceiver

object YtBgBridge {
    @Volatile var onTogglePlayPause: (() -> Unit)? = null
    @Volatile var onPauseOnly: (() -> Unit)? = null
    @Volatile var onResumeOnly: (() -> Unit)? = null
    @Volatile var onStopAndClose: (() -> Unit)? = null
    @Volatile var currentTitle: String = "YouTube Background Audio"
    @Volatile var isPlaying: Boolean = true
    @Volatile var isServiceRunning: Boolean = false
}

class YtBackgroundService : Service() {

    companion object {
        const val CHANNEL_ID = "focusyt_yt_background"
        const val NOTIF_ID = 5601

        const val ACTION_START = "com.cineplay.focusyt.YT_BG_START"
        const val ACTION_UPDATE = "com.cineplay.focusyt.YT_BG_UPDATE"
        const val ACTION_TOGGLE = "com.cineplay.focusyt.YT_BG_TOGGLE"
        const val ACTION_STOP = "com.cineplay.focusyt.YT_BG_STOP"
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var noisyRegistered = false
    private var mediaSession: MediaSessionCompat? = null

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                YtBgBridge.isPlaying = false
                YtBgBridge.onPauseOnly?.invoke()
                updateMediaSessionState()
                updateNotification()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannel()
        initMediaSession()
        ContextCompat.registerReceiver(
            this,
            noisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        noisyRegistered = true
    }

    private fun buildOpenPendingIntent(): PendingIntent {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
        }
        return PendingIntent.getActivity(
            this, 30, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun initMediaSession() {
        val mbrIntent = Intent(Intent.ACTION_MEDIA_BUTTON).apply {
            setClass(this@YtBackgroundService, YtBackgroundService::class.java)
        }
        val mbrPi = PendingIntent.getBroadcast(
            this, 35, mbrIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val session = MediaSessionCompat(this, "FocusPlayYtSession").apply {
            setSessionActivity(buildOpenPendingIntent())
            setMediaButtonReceiver(mbrPi)
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    YtBgBridge.isPlaying = true
                    if (YtBgBridge.onResumeOnly != null) {
                        YtBgBridge.onResumeOnly?.invoke()
                    } else {
                        YtBgBridge.onTogglePlayPause?.invoke()
                    }
                    updateMediaSessionState()
                    updateNotification()
                }

                override fun onPause() {
                    YtBgBridge.isPlaying = false
                    YtBgBridge.onPauseOnly?.invoke()
                    updateMediaSessionState()
                    updateNotification()
                }

                override fun onStop() {
                    YtBgBridge.onStopAndClose?.invoke()
                    stopSelfSafe()
                }
            })
            isActive = true
        }
        mediaSession = session
        updateMediaSessionState()
    }

    private fun updateMediaSessionState() {
        val session = mediaSession ?: return
        val playing = YtBgBridge.isPlaying
        val stateCode = if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val pbState = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_STOP
            )
            .setState(stateCode, 0L, if (playing) 1.0f else 0.0f)
            .build()
        session.setPlaybackState(pbState)

        val meta = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, YtBgBridge.currentTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "FocusPlay YT & Music")
            .build()
        session.setMetadata(meta)
        session.isActive = true
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == Intent.ACTION_MEDIA_BUTTON) {
            mediaSession?.let { MediaButtonReceiver.handleIntent(it, intent) }
            return START_NOT_STICKY
        }

        when (intent?.action) {
            ACTION_START -> {
                YtBgBridge.isServiceRunning = true
                acquireWakeLock()
                updateMediaSessionState()
                startAsForeground()
            }
            ACTION_UPDATE -> {
                if (YtBgBridge.isServiceRunning) {
                    updateMediaSessionState()
                    updateNotification()
                }
            }
            ACTION_TOGGLE -> {
                startAsForeground()
                YtBgBridge.onTogglePlayPause?.invoke()
                updateMediaSessionState()
                updateNotification()
            }
            ACTION_STOP -> {
                YtBgBridge.onStopAndClose?.invoke()
                stopSelfSafe()
                return START_NOT_STICKY
            }
            else -> {
                stopSelfSafe()
                return START_NOT_STICKY
            }
        }
        return START_NOT_STICKY
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock == null) {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "FocusPlayYT::YtBgLock").apply {
                    setReferenceCounted(false)
                }
            }
            wakeLock?.acquire(4 * 60 * 60 * 1000L)
        } catch (_: Exception) {}
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {}
    }

    private fun startAsForeground() {
        val notif = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIF_ID, notif)
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIF_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val openPi = buildOpenPendingIntent()

        fun svcPi(action: String, code: Int): PendingIntent {
            val i = Intent(this, YtBackgroundService::class.java).apply { this.action = action }
            return PendingIntent.getService(this, code, i, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }

        val playing = YtBgBridge.isPlaying
        val playPauseIcon = if (playing) R.drawable.ic_pause else R.drawable.ic_play
        val playPauseLabel = if (playing) "Pause" else "Play"
        val token = mediaSession?.sessionToken

        val style = MediaStyle().setShowActionsInCompactView(0, 1)
        if (token != null) {
            style.setMediaSession(token)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_headphones)
            .setContentTitle(YtBgBridge.currentTitle)
            .setContentText(if (playing) "YouTube Background Play (Screen-Off Ready)" else "Paused • Tap Play to resume")
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openPi)
            .addAction(playPauseIcon, playPauseLabel, svcPi(ACTION_TOGGLE, 31))
            .addAction(R.drawable.ic_close, "Stop", svcPi(ACTION_STOP, 32))
            .setStyle(style)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val ch = NotificationChannel(
                CHANNEL_ID,
                "FocusPlay YouTube Background",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Keeps YouTube audio playing when screen is off"
                setShowBadge(false)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private fun stopSelfSafe() {
        YtBgBridge.isServiceRunning = false
        releaseWakeLock()
        try {
            mediaSession?.isActive = false
        } catch (_: Exception) {}
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {}
        stopSelf()
    }

    override fun onDestroy() {
        YtBgBridge.isServiceRunning = false
        if (noisyRegistered) {
            try { unregisterReceiver(noisyReceiver) } catch (_: Exception) {}
            noisyRegistered = false
        }
        try {
            mediaSession?.isActive = false
            mediaSession?.release()
        } catch (_: Exception) {}
        mediaSession = null
        releaseWakeLock()
        super.onDestroy()
    }
}
