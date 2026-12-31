package com.bgps.player

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat as MediaNotificationCompat
import kotlin.random.Random

data class TrackItem(
    val name: String,
    val displayName: String,
    val uriString: String
)

class AudioPlaybackService : Service() {

    companion object {
        const val CHANNEL_ID = "bgps_playback_channel"
        const val NOTIFICATION_ID = 1001
        const val ACTION_PLAY_PAUSE = "com.bgps.player.ACTION_PLAY_PAUSE"
        const val ACTION_NEXT_RANDOM = "com.bgps.player.ACTION_NEXT_RANDOM"
        const val ACTION_STOP = "com.bgps.player.ACTION_STOP"
    }

    inner class LocalBinder : Binder() {
        fun getService(): AudioPlaybackService = this@AudioPlaybackService
    }

    private val binder = LocalBinder()
    private var mediaPlayer: MediaPlayer? = null
    private var stateListener: (() -> Unit)? = null

    var tracks: List<TrackItem> = emptyList()
        private set
    var currentIndex: Int = -1
        private set
    var userSelectedCurrent: Boolean = false
        private set
    var lastError: String = ""
        private set
    private var isPrepared: Boolean = false
    private var errorStreak: Int = 0

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> togglePlayPause()
            ACTION_NEXT_RANDOM -> playRandom(excludeCurrent = true)
            ACTION_STOP -> {
                stopPlayback()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_STICKY
    }

    fun setStateListener(listener: (() -> Unit)?) {
        stateListener = listener
    }

    fun setTrackListAndAutoPlayRandom(newTracks: List<TrackItem>, autoPlay: Boolean) {
        tracks = newTracks
        lastError = ""
        errorStreak = 0
        if (tracks.isEmpty()) {
            currentIndex = -1
            userSelectedCurrent = false
            releasePlayer()
            notifyState()
            return
        }
        if (autoPlay) {
            playRandom(excludeCurrent = false)
        } else {
            notifyState()
        }
    }

    fun playTrack(index: Int, userSelected: Boolean) {
        if (index !in tracks.indices) return
        val track = tracks[index]
        currentIndex = index
        userSelectedCurrent = userSelected
        lastError = ""
        isPrepared = false

        releasePlayer()

        try {
            val mp = MediaPlayer().apply {
                setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                setDataSource(applicationContext, Uri.parse(track.uriString))
                setOnPreparedListener { player ->
                    isPrepared = true
                    errorStreak = 0
                    player.start()
                    promoteToForeground()
                    notifyState()
                }
                setOnCompletionListener {
                    // Always play another random track when ANY file ends
                    playRandom(excludeCurrent = true)
                }
                setOnErrorListener { _, _, _ ->
                    isPrepared = false
                    errorStreak++
                    lastError = "Skipped unreadable file: ${track.displayName}"
                    if (tracks.size > 1 && errorStreak < minOf(tracks.size, 5)) {
                        playRandom(excludeCurrent = true)
                    } else {
                        notifyState()
                    }
                    true
                }
                prepareAsync()
            }
            mediaPlayer = mp
            promoteToForeground()
            notifyState()
        } catch (e: Exception) {
            lastError = "Could not open ${track.displayName}"
            if (tracks.size > 1 && errorStreak < minOf(tracks.size, 5)) {
                errorStreak++
                playRandom(excludeCurrent = true)
            } else {
                notifyState()
            }
        }
    }

    fun playRandom(excludeCurrent: Boolean) {
        if (tracks.isEmpty()) {
            notifyState()
            return
        }
        val nextIndex = if (tracks.size == 1) {
            0
        } else {
            var candidate: Int
            do {
                candidate = Random.nextInt(tracks.size)
            } while (excludeCurrent && candidate == currentIndex)
            candidate
        }
        playTrack(nextIndex, userSelected = false)
    }

    fun togglePlayPause() {
        val mp = mediaPlayer
        if (mp == null || !isPrepared) {
            if (tracks.isNotEmpty()) {
                if (currentIndex in tracks.indices) {
                    playTrack(currentIndex, userSelectedCurrent)
                } else {
                    playRandom(excludeCurrent = false)
                }
            }
            return
        }
        if (mp.isPlaying) {
            mp.pause()
        } else {
            mp.start()
        }
        updateNotification()
        notifyState()
    }

    fun restartCurrent() {
        val mp = mediaPlayer
        if (mp != null && isPrepared) {
            mp.seekTo(0)
            if (!mp.isPlaying) mp.start()
            updateNotification()
            notifyState()
        } else if (currentIndex in tracks.indices) {
            playTrack(currentIndex, userSelectedCurrent)
        }
    }

    fun seekToMs(ms: Int) {
        val mp = mediaPlayer
        if (mp != null && isPrepared) {
            mp.seekTo(ms.coerceIn(0, mp.duration.coerceAtLeast(0)))
            notifyState()
        }
    }

    fun isPlaying(): Boolean = try {
        mediaPlayer?.isPlaying == true
    } catch (_: IllegalStateException) {
        false
    }

    fun currentPositionMs(): Int = try {
        if (isPrepared) mediaPlayer?.currentPosition ?: 0 else 0
    } catch (_: IllegalStateException) {
        0
    }

    fun durationMs(): Int = try {
        if (isPrepared) mediaPlayer?.duration ?: 0 else 0
    } catch (_: IllegalStateException) {
        0
    }

    private fun stopPlayback() {
        releasePlayer()
        notifyState()
    }

    private fun releasePlayer() {
        isPrepared = false
        try {
            mediaPlayer?.stop()
        } catch (_: Exception) {
        }
        try {
            mediaPlayer?.release()
        } catch (_: Exception) {
        }
        mediaPlayer = null
    }

    private fun promoteToForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotification() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentPending = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val playPauseIntent = Intent(this, AudioPlaybackService::class.java).apply {
            action = ACTION_PLAY_PAUSE
        }
        val playPausePending = PendingIntent.getService(
            this,
            1,
            playPauseIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val nextIntent = Intent(this, AudioPlaybackService::class.java).apply {
            action = ACTION_NEXT_RANDOM
        }
        val nextPending = PendingIntent.getService(
            this,
            2,
            nextIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val playing = isPlaying()
        val title = tracks.getOrNull(currentIndex)?.displayName ?: "BGPS Player"
        val subtitle = when {
            userSelectedCurrent && playing -> "Selected · Random next"
            playing -> "Random playback · BGPS"
            else -> "Paused"
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(contentPending)
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(
                if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (playing) "Pause" else "Play",
                playPausePending
            )
            .addAction(
                android.R.drawable.ic_media_next,
                "Random",
                nextPending
            )
            .setStyle(
                MediaNotificationCompat.MediaStyle()
                    .setShowActionsInCompactView(0, 1)
            )
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "BGPS Audio Playback",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Background playback controls for BGPS MP3 Player"
                setShowBadge(false)
            }
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun notifyState() {
        stateListener?.invoke()
    }

    override fun onDestroy() {
        releasePlayer()
        super.onDestroy()
    }
}
