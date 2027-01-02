package com.example.playback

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
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.view.WindowManager
import com.example.MainActivity
import com.example.R
import com.example.accessibility.TimestampAccessibilityService
import com.example.data.CueBarDatabase
import com.example.data.PlayerPreferences
import com.example.data.PlayerPreferencesRepository
import com.example.data.TrackEntity
import com.example.util.AudioFileHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class FloatingAudioService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var preferencesRepo: PlayerPreferencesRepository
    private lateinit var database: CueBarDatabase
    private lateinit var notificationManager: NotificationManager
    private lateinit var audioManager: AudioManager
    private lateinit var windowManager: WindowManager

    private var mediaSession: MediaSession? = null
    private var mediaPlayer: MediaPlayer? = null
    private var overlayHolder: FloatingOverlayViewHolder? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    private var tickerJob: Job? = null
    private var waveformJob: Job? = null
    private var currentPrefs = PlayerPreferences()
    private var prefsLoaded = false
    private var isPrepared = false
    private var pendingSeekMs: Long? = null
    private var pendingAutoPlay: Boolean = false
    private var lastSaveTimestamp = 0L
    private var isNoisyReceiverRegistered = false
    private var isStopping = false
    private var lastNonNormalSpeed = 1.0f
    private var lastAppliedSpeed = 1.0f
    private var hasAttemptedRecovery = false
    private var hasPlaybackEverStarted = false

    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                pausePlayback()
            }
        }
    }

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> pausePlayback()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> mediaPlayer?.setVolume(0.35f, 0.35f)
            AudioManager.AUDIOFOCUS_GAIN -> mediaPlayer?.setVolume(1.0f, 1.0f)
        }
    }

    override fun onCreate() {
        super.onCreate()
        preferencesRepo = PlayerPreferencesRepository(this)
        database = CueBarDatabase.getInstance(this)
        notificationManager = getSystemService(NotificationManager::class.java)
        audioManager = getSystemService(AudioManager::class.java)
        windowManager = getSystemService(WindowManager::class.java)

        createNotificationChannel()
        initMediaSession()

        overlayHolder = FloatingOverlayViewHolder(
            context = this,
            windowManager = windowManager,
            onRewind = { skipBy(-currentPrefs.skipSeconds * 1000L) },
            onPlayPause = { togglePlayPause() },
            onForward = { skipBy(currentPrefs.skipSeconds * 1000L) },
            onSeekTo = { ms -> seekTo(ms) },
            onCycleSpeed = { cycleSpeed() },
            onDecreaseSpeed = { setPlaybackSpeed(PlaybackController.state.value.speed - 0.1f) },
            onIncreaseSpeed = { setPlaybackSpeed(PlaybackController.state.value.speed + 0.1f) },
            onResetSpeed = { setPlaybackSpeed(1.0f) },
            onToggleNormalSpeed = { toggleNormalSpeed() },
            onInsertTimestamp = { insertTimestampAtCursor() },
            onOpenSettings = { openOverlaySettings() },
            onPauseAndHide = { pauseAndHideOverlay() },
            onCloseOverlay = { stopEverything() },
            onPositionChanged = { x, y ->
                serviceScope.launch { preferencesRepo.setOverlayPosition(x, y) }
            },
            onWidthScaleChanged = { widthScale ->
                serviceScope.launch { preferencesRepo.setOverlayWidthScale(widthScale) }
            }
        )

        PlaybackController.updateState { it.copy(isServiceRunning = true) }

        serviceScope.launch {
            preferencesRepo.preferences.collectLatest { prefs ->
                currentPrefs = prefs
                prefsLoaded = true
                PlaybackController.updateState { it.copy(skipSeconds = prefs.skipSeconds) }
                overlayHolder?.updateAppearance(prefs)
                if (PlaybackController.state.value.isServiceRunning) {
                    updateNotification()
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopEverything()
            return START_NOT_STICKY
        }
        isStopping = false
        ensureForeground()
        when (intent?.action) {
            ACTION_LOAD_TRACK -> {
                val trackId = intent.getLongExtra(EXTRA_TRACK_ID, -1L)
                val uriStr = intent.getStringExtra(EXTRA_URI)
                val title = intent.getStringExtra(EXTRA_TITLE) ?: getString(R.string.app_name)
                val startPos = intent.getLongExtra(EXTRA_POSITION_MS, 0L)
                val durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 0L)
                val speed = intent.getFloatExtra(EXTRA_SPEED, 1.0f)
                val autoPlay = intent.getBooleanExtra(EXTRA_AUTO_PLAY, false)
                val showOverlay = intent.getBooleanExtra(EXTRA_SHOW_OVERLAY, false)
                if (!uriStr.isNullOrBlank() && trackId > 0L) {
                    loadAudio(trackId, uriStr, title, startPos, durationMs, speed, autoPlay)
                    if (showOverlay) showOverlayIfPermitted()
                }
            }
            ACTION_OPEN_URI_FLOAT -> {
                val uri = intent.data
                if (uri != null) {
                    openUriDirectlyInFloat(uri)
                }
            }
            ACTION_TOGGLE_PLAY -> togglePlayPause()
            ACTION_PLAY -> startPlayback()
            ACTION_PAUSE -> pausePlayback()
            ACTION_REWIND -> skipBy(-currentPrefs.skipSeconds * 1000L)
            ACTION_FORWARD -> skipBy(currentPrefs.skipSeconds * 1000L)
            ACTION_SEEK_TO -> {
                val pos = intent.getLongExtra(EXTRA_POSITION_MS, 0L)
                seekTo(pos)
            }
            ACTION_SET_SPEED -> {
                val speed = intent.getFloatExtra(EXTRA_SPEED, 1.0f)
                setPlaybackSpeed(speed)
            }
            ACTION_SHOW_OVERLAY -> showOverlayIfPermitted()
            ACTION_HIDE_OVERLAY -> hideOverlay()
            ACTION_PAUSE_AND_HIDE -> pauseAndHideOverlay()
            ACTION_RESUME_FROM_HIDE -> resumeFromHide()
            ACTION_RESET_OVERLAY_POSITION -> overlayHolder?.resetPositionAndSize()
            ACTION_STOP -> stopEverything()
        }
        return START_STICKY
    }

    private fun ensureForeground() {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            }.onFailure {
                runCatching { startForeground(NOTIFICATION_ID, notification) }
            }
        } else {
            runCatching { startForeground(NOTIFICATION_ID, notification) }
        }
    }

    private fun openUriDirectlyInFloat(uri: Uri) {
        AudioFileHelper.tryTakePersistableReadPermission(this, uri)
        // Pop up the floating player immediately while metadata resolves off the main thread
        showOverlayIfPermitted()
        serviceScope.launch {
            val meta = AudioFileHelper.extractMetadata(this@FloatingAudioService, uri)
            if (!meta.hasAudioTrack) {
                val msg = getString(R.string.error_no_audio_track)
                android.widget.Toast.makeText(this@FloatingAudioService, msg, android.widget.Toast.LENGTH_LONG).show()
                PlaybackController.updateState { it.copy(isBuffering = false, isPlaying = false, errorMessage = msg) }
                PlaybackController.emitEvent(PlaybackEvent.Error(msg))
                if (!PlaybackController.state.value.isLoaded) {
                    stopEverything()
                }
                return@launch
            }
            val uriStr = uri.toString()
            val dao = database.cueBarDao()
            val existing = dao.getTrackByUri(uriStr)
            val trackId: Long
            val resumePos: Long
            val speed: Float
            if (existing != null) {
                trackId = existing.id
                resumePos = existing.lastPositionMs
                speed = existing.playbackSpeed
                dao.updateTrack(
                    existing.copy(
                        title = meta.title,
                        durationMs = if (meta.durationMs > 0L) meta.durationMs else existing.durationMs,
                        sizeBytes = if (meta.sizeBytes > 0L) meta.sizeBytes else existing.sizeBytes,
                        mimeType = meta.mimeType,
                        lastPlayedAt = System.currentTimeMillis()
                    )
                )
            } else {
                resumePos = 0L
                speed = 1.0f
                trackId = dao.insertTrack(
                    TrackEntity(
                        uriString = uriStr,
                        title = meta.title,
                        durationMs = meta.durationMs,
                        sizeBytes = meta.sizeBytes,
                        mimeType = meta.mimeType
                    )
                )
            }
            loadAudio(
                trackId = trackId,
                uriString = uriStr,
                title = meta.title,
                startPositionMs = resumePos,
                initialDurationMs = meta.durationMs,
                speed = speed,
                autoPlay = true
            )
            showOverlayIfPermitted()
        }
    }

    private fun recoverPlayerAtCurrentPosition(autoPlay: Boolean) {
        val state = PlaybackController.state.value
        val trackId = state.trackId ?: return
        val uriStr = state.uriString?.takeIf { it.isNotBlank() } ?: return
        if (isStopping) return
        loadAudio(
            trackId = trackId,
            uriString = uriStr,
            title = state.title,
            startPositionMs = state.positionMs,
            initialDurationMs = state.durationMs,
            speed = state.speed,
            autoPlay = autoPlay,
            isRecovery = true
        )
    }

    private fun loadAudio(
        trackId: Long,
        uriString: String,
        title: String,
        startPositionMs: Long,
        initialDurationMs: Long,
        speed: Float,
        autoPlay: Boolean,
        isRecovery: Boolean = false
    ) {
        releasePlayer()
        isPrepared = false
        lastAppliedSpeed = 1.0f
        if (!isRecovery) {
            hasAttemptedRecovery = false
        }
        hasPlaybackEverStarted = false
        pendingSeekMs = startPositionMs.coerceAtLeast(0L)
        pendingAutoPlay = autoPlay

        val clampedInitialSpeed = speed.coerceIn(0.5f, 2.0f)
        if (kotlin.math.abs(clampedInitialSpeed - 1.0f) >= 0.04f) {
            lastNonNormalSpeed = clampedInitialSpeed
        }

        PlaybackController.updateState {
            it.copy(
                trackId = trackId,
                uriString = uriString,
                title = title,
                isLoaded = true,
                isPlaying = false,
                isBuffering = true,
                isTemporarilyHidden = false,
                positionMs = startPositionMs.coerceAtLeast(0L),
                durationMs = initialDurationMs.coerceAtLeast(0L),
                speed = clampedInitialSpeed,
                lastNonNormalSpeed = lastNonNormalSpeed,
                errorMessage = null,
                waveform = if (isRecovery && it.uriString == uriString) it.waveform else emptyList()
            )
        }

        // Load waveform envelope off the main thread
        if (!isRecovery || PlaybackController.state.value.waveform.isEmpty()) {
            waveformJob?.cancel()
            waveformJob = serviceScope.launch {
                val uri = Uri.parse(uriString)
                val peaks = AudioFileHelper.sampleWaveform(this@FloatingAudioService, uri, buckets = 58)
                if (PlaybackController.state.value.uriString == uriString) {
                    PlaybackController.updateState { it.copy(waveform = peaks) }
                }
            }
        }

        val player = MediaPlayer()
        mediaPlayer = player
        runCatching {
            player.setAudioAttributes(
                AudioAttributes.Builder()
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .build()
            )
            runCatching { player.setWakeMode(this, android.os.PowerManager.PARTIAL_WAKE_LOCK) }
            player.setDataSource(this, Uri.parse(uriString))
            player.setOnPreparedListener { mp ->
                if (mp !== mediaPlayer) return@setOnPreparedListener
                isPrepared = true
                lastAppliedSpeed = 1.0f
                val dur = runCatching { mp.duration.toLong().coerceAtLeast(0L) }.getOrDefault(initialDurationMs.coerceAtLeast(0L))
                val targetSeek = (pendingSeekMs ?: 0L).coerceIn(0L, dur)
                pendingSeekMs = null
                if (targetSeek > 0L) {
                    seekPlayerInternal(mp, targetSeek)
                }

                PlaybackController.updateState {
                    it.copy(
                        isBuffering = false,
                        durationMs = dur,
                        positionMs = targetSeek,
                        errorMessage = null
                    )
                }
                updateMediaSessionMetadata(title, dur)
                updateNotification()
                overlayHolder?.updateState(PlaybackController.state.value)

                if (pendingAutoPlay) {
                    pendingAutoPlay = false
                    startPlayback(skipAutoRewind = isRecovery)
                }
            }
            player.setOnCompletionListener { mp ->
                if (mp !== mediaPlayer) return@setOnCompletionListener
                val dur = PlaybackController.state.value.durationMs
                PlaybackController.updateState {
                    it.copy(isPlaying = false, positionMs = dur)
                }
                persistCurrentProgress()
                stopTicker()
                updateMediaSessionState()
                updateNotification()
                overlayHolder?.updateState(PlaybackController.state.value)
            }
            player.setOnErrorListener { mp, what, extra ->
                if (mp !== mediaPlayer) return@setOnErrorListener true
                val stateBefore = PlaybackController.state.value
                val wasPlaying = stateBefore.isPlaying
                isPrepared = false
                stopTicker()

                if (!hasAttemptedRecovery && stateBefore.isLoaded && !stateBefore.uriString.isNullOrBlank() &&
                    (what == MediaPlayer.MEDIA_ERROR_SERVER_DIED || what == MediaPlayer.MEDIA_ERROR_UNKNOWN)
                ) {
                    hasAttemptedRecovery = true
                    recoverPlayerAtCurrentPosition(autoPlay = wasPlaying)
                    return@setOnErrorListener true
                }

                val msg = "Could not play audio file (code $what/$extra)"
                PlaybackController.updateState {
                    it.copy(isBuffering = false, isPlaying = false, errorMessage = msg)
                }
                PlaybackController.emitEvent(PlaybackEvent.Error(msg))
                updateNotification()
                overlayHolder?.updateState(PlaybackController.state.value)
                true
            }
            player.prepareAsync()
        }.onFailure {
            isPrepared = false
            val msg = "Unable to open media file. Please re-import it."
            PlaybackController.updateState {
                it.copy(isBuffering = false, isPlaying = false, errorMessage = msg)
            }
            PlaybackController.emitEvent(PlaybackEvent.Error(msg))
        }
        updateNotification()
        overlayHolder?.updateState(PlaybackController.state.value)
    }

    private fun togglePlayPause() {
        val state = PlaybackController.state.value
        if (!state.isLoaded) {
            openMainApp()
            return
        }
        val actuallyPlaying = mediaPlayer?.let { mp ->
            if (isPrepared) runCatching { mp.isPlaying }.getOrDefault(false) else false
        } ?: false
        if (state.isPlaying && actuallyPlaying) pausePlayback() else startPlayback()
    }

    private fun startPlayback(skipAutoRewind: Boolean = false) {
        val currentState = PlaybackController.state.value
        val mp = mediaPlayer
        if (mp == null || !isPrepared) {
            if (currentState.isLoaded && !currentState.uriString.isNullOrBlank()) {
                if (currentState.isBuffering) {
                    pendingAutoPlay = true
                } else {
                    recoverPlayerAtCurrentPosition(autoPlay = true)
                }
            }
            return
        }
        if (!requestAudioFocus()) {
            android.widget.Toast.makeText(
                this,
                "Audio is busy in another app. Tap Play again to retry.",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            PlaybackController.updateState { it.copy(isPlaying = false) }
            updateNotification()
            overlayHolder?.updateState(PlaybackController.state.value)
            return
        }

        // Transcription convenience: slight auto-rewind when resuming from pause
        val autoRewindMs = currentPrefs.autoRewindOnResumeSeconds * 1000L
        if (!skipAutoRewind && !currentState.isPlaying && autoRewindMs > 0L && currentState.positionMs > 0L &&
            currentState.positionMs < currentState.durationMs - 500L
        ) {
            val target = (currentState.positionMs - autoRewindMs).coerceAtLeast(0L)
            seekPlayerInternal(mp, target)
            PlaybackController.updateState { it.copy(positionMs = target) }
        } else if (currentState.durationMs > 0L && currentState.positionMs >= currentState.durationMs - 200L) {
            seekPlayerInternal(mp, 0L)
            PlaybackController.updateState { it.copy(positionMs = 0L) }
        }

        registerNoisyReceiver()
        val startedOk = runCatching {
            mp.setVolume(1.0f, 1.0f)
            mp.start()
            mp.isPlaying
        }.getOrDefault(false)

        if (!startedOk) {
            // Codec or audio server was reclaimed during a long pause; seamlessly rebuild at saved position
            if (!hasAttemptedRecovery && currentState.isLoaded && !currentState.uriString.isNullOrBlank()) {
                hasAttemptedRecovery = true
                recoverPlayerAtCurrentPosition(autoPlay = true)
                return
            }
            android.widget.Toast.makeText(
                this,
                "Could not resume playback. Please re-open the file.",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            PlaybackController.updateState { it.copy(isPlaying = false) }
            updateNotification()
            overlayHolder?.updateState(PlaybackController.state.value)
            return
        }

        // Apply custom speed only while actively playing so paused video codecs never get wedged
        if (kotlin.math.abs(currentState.speed - lastAppliedSpeed) >= 0.04f) {
            applySpeedInternal(mp, currentState.speed)
        }
        hasPlaybackEverStarted = true
        PlaybackController.updateState { it.copy(isPlaying = true, errorMessage = null) }
        startTicker()
        updateMediaSessionState()
        updateNotification()
        overlayHolder?.updateState(PlaybackController.state.value)
    }

    private fun pausePlayback() {
        val mp = mediaPlayer
        if (mp != null && isPrepared && runCatching { mp.isPlaying }.getOrDefault(false)) {
            runCatching { mp.pause() }
        }
        pendingAutoPlay = false
        unregisterNoisyReceiver()
        val pos = if (mp != null && isPrepared) runCatching { mp.currentPosition.toLong() }.getOrDefault(PlaybackController.state.value.positionMs)
        else PlaybackController.state.value.positionMs

        PlaybackController.updateState { it.copy(isPlaying = false, positionMs = pos) }
        stopTicker()
        persistCurrentProgress()
        updateMediaSessionState()
        updateNotification()
        overlayHolder?.updateState(PlaybackController.state.value)
    }

    private fun skipBy(deltaMs: Long) {
        val state = PlaybackController.state.value
        if (!state.isLoaded) return
        val basePos = if (mediaPlayer != null && isPrepared) {
            runCatching { mediaPlayer!!.currentPosition.toLong() }.getOrDefault(state.positionMs)
        } else state.positionMs
        val target = (basePos + deltaMs).coerceIn(0L, state.durationMs.coerceAtLeast(basePos + deltaMs.coerceAtLeast(0L)))
        seekTo(target)
    }

    private fun seekTo(positionMs: Long) {
        val state = PlaybackController.state.value
        val clamped = if (state.durationMs > 0L) positionMs.coerceIn(0L, state.durationMs) else positionMs.coerceAtLeast(0L)
        val mp = mediaPlayer
        if (mp != null && isPrepared) {
            seekPlayerInternal(mp, clamped)
        } else {
            pendingSeekMs = clamped
        }
        PlaybackController.updateState { it.copy(positionMs = clamped) }
        persistCurrentProgress()
        updateMediaSessionState()
        overlayHolder?.updateState(PlaybackController.state.value)
    }

    private fun setPlaybackSpeed(speed: Float) {
        val clamped = (kotlin.math.round(speed * 10f) / 10f).coerceIn(0.5f, 2.0f)
        if (kotlin.math.abs(clamped - 1.0f) >= 0.04f) {
            lastNonNormalSpeed = clamped
        }
        PlaybackController.updateState {
            it.copy(speed = clamped, lastNonNormalSpeed = lastNonNormalSpeed)
        }
        val mp = mediaPlayer
        if (mp != null && isPrepared && runCatching { mp.isPlaying }.getOrDefault(false)) {
            applySpeedInternal(mp, clamped)
        }
        val trackId = PlaybackController.state.value.trackId
        if (trackId != null) {
            serviceScope.launch(Dispatchers.IO) {
                database.cueBarDao().updateTrackSpeed(trackId, clamped)
            }
        }
        updateMediaSessionState()
        overlayHolder?.updateState(PlaybackController.state.value)
    }

    private fun toggleNormalSpeed() {
        val current = PlaybackController.state.value.speed
        if (kotlin.math.abs(current - 1.0f) >= 0.04f) {
            // Remember custom speed (e.g. 1.3x) and temporarily drop to 1.0x
            lastNonNormalSpeed = (kotlin.math.round(current * 10f) / 10f).coerceIn(0.5f, 2.0f)
            setPlaybackSpeed(1.0f)
        } else if (kotlin.math.abs(lastNonNormalSpeed - 1.0f) >= 0.04f) {
            // Return right back to the remembered custom speed
            setPlaybackSpeed(lastNonNormalSpeed)
        }
    }

    private fun cycleSpeed() {
        val current = PlaybackController.state.value.speed
        val idx = SPEED_PRESETS.indexOfFirst { kotlin.math.abs(it - current) < 0.04f }
        val next = SPEED_PRESETS[(idx + 1) % SPEED_PRESETS.size]
        setPlaybackSpeed(next)
    }

    private fun showOverlayIfPermitted() {
        if (!Settings.canDrawOverlays(this)) {
            PlaybackController.emitEvent(PlaybackEvent.Error(getString(R.string.perm_overlay_subtitle)))
            return
        }
        if (!prefsLoaded) {
            serviceScope.launch {
                currentPrefs = preferencesRepo.preferences.first()
                prefsLoaded = true
                attachOverlayNow()
            }
        } else {
            attachOverlayNow()
        }
    }

    private fun attachOverlayNow() {
        if (isStopping || !Settings.canDrawOverlays(this)) return
        overlayHolder?.show(currentPrefs, PlaybackController.state.value)
        PlaybackController.updateState {
            it.copy(
                isOverlayVisible = overlayHolder?.isAttached == true,
                isTemporarilyHidden = false
            )
        }
        updateNotification()
    }

    private fun hideOverlay() {
        overlayHolder?.hide()
        PlaybackController.updateState {
            it.copy(isOverlayVisible = false, isTemporarilyHidden = false)
        }
        updateNotification()
    }

    private fun pauseAndHideOverlay() {
        pausePlayback()
        overlayHolder?.hide()
        PlaybackController.updateState {
            it.copy(isOverlayVisible = false, isTemporarilyHidden = true)
        }
        updateNotification()
    }

    private fun resumeFromHide() {
        showOverlayIfPermitted()
        startPlayback()
    }

    private fun insertTimestampAtCursor() {
        val state = PlaybackController.state.value
        val posMs = if (mediaPlayer != null && isPrepared) {
            runCatching { mediaPlayer!!.currentPosition.toLong() }.getOrDefault(state.positionMs)
        } else {
            state.positionMs
        }
        val stamp = TimestampAccessibilityService.copyFormattedTimestamp(this, posMs)
        if (!TimestampAccessibilityService.isServiceConnected()) {
            android.widget.Toast.makeText(
                this,
                getString(R.string.timestamp_copied_enable_hint, stamp),
                android.widget.Toast.LENGTH_LONG
            ).show()
            return
        }
        serviceScope.launch {
            // Brief yield so Android flushes the HTML clipboard entry across processes before ACTION_PASTE
            delay(65L)
            val pasted = TimestampAccessibilityService.pasteAtCursor()
            val message = if (pasted) {
                getString(R.string.timestamp_pasted, stamp)
            } else {
                getString(R.string.timestamp_copied_paste_hint, stamp)
            }
            android.widget.Toast.makeText(this@FloatingAudioService, message, android.widget.Toast.LENGTH_SHORT).show()
        }
    }

    private fun openMainApp() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
    }

    private fun openOverlaySettings() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_OVERLAY)
        }
        startActivity(intent)
    }

    private fun stopEverything() {
        isStopping = true
        persistCurrentProgress()
        unregisterNoisyReceiver()
        overlayHolder?.hide()
        releasePlayer()
        abandonAudioFocus()
        mediaSession?.let { session ->
            runCatching {
                session.setPlaybackState(
                    PlaybackState.Builder()
                        .setState(PlaybackState.STATE_NONE, 0L, 0f)
                        .build()
                )
                session.isActive = false
                session.release()
            }
        }
        mediaSession = null
        PlaybackController.updateState {
            it.copy(
                isPlaying = false,
                isOverlayVisible = false,
                isTemporarilyHidden = false,
                isServiceRunning = false
            )
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        notificationManager.cancel(NOTIFICATION_ID)
        stopSelf()
    }

    private fun seekPlayerInternal(mp: MediaPlayer, ms: Long) {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                mp.seekTo(ms, MediaPlayer.SEEK_CLOSEST)
            } else {
                mp.seekTo(ms.toInt())
            }
        }
    }

    private fun applySpeedInternal(mp: MediaPlayer, speed: Float) {
        val target = speed.coerceIn(0.5f, 2.0f)
        runCatching {
            val params = PlaybackParams().apply {
                this.speed = target
                this.pitch = 1.0f
            }
            mp.playbackParams = params
            lastAppliedSpeed = target
        }
    }

    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = serviceScope.launch {
            var activeTicks = 0
            while (isActive) {
                val mp = mediaPlayer
                val playingNow = mp != null && isPrepared && runCatching { mp.isPlaying }.getOrDefault(false)
                if (playingNow) {
                    activeTicks++
                    if (activeTicks >= 5 && hasPlaybackEverStarted) {
                        // Once playback runs smoothly for ~1s, allow future pause/resume recoveries too
                        hasAttemptedRecovery = false
                    }
                    val pos = runCatching { mp!!.currentPosition.toLong() }.getOrDefault(PlaybackController.state.value.positionMs)
                    val dur = runCatching { mp!!.duration.toLong() }.getOrDefault(PlaybackController.state.value.durationMs)
                    PlaybackController.updateState {
                        it.copy(positionMs = pos, durationMs = if (dur > 0L) dur else it.durationMs)
                    }
                    overlayHolder?.updateState(PlaybackController.state.value)
                    val now = System.currentTimeMillis()
                    if (now - lastSaveTimestamp > 3000L) {
                        lastSaveTimestamp = now
                        persistCurrentProgress()
                    }
                } else if (PlaybackController.state.value.isPlaying && !PlaybackController.state.value.isBuffering) {
                    // Player stopped unexpectedly (e.g. reclaimed codec/audio track) — recover once or sync UI state
                    if (!hasAttemptedRecovery && PlaybackController.state.value.isLoaded) {
                        hasAttemptedRecovery = true
                        recoverPlayerAtCurrentPosition(autoPlay = true)
                    } else {
                        PlaybackController.updateState { it.copy(isPlaying = false) }
                        updateMediaSessionState()
                        updateNotification()
                        overlayHolder?.updateState(PlaybackController.state.value)
                    }
                    break
                }
                delay(200L)
            }
        }
    }

    private fun stopTicker() {
        tickerJob?.cancel()
        tickerJob = null
    }

    private fun persistCurrentProgress() {
        val state = PlaybackController.state.value
        val trackId = state.trackId ?: return
        val pos = state.positionMs
        val dur = state.durationMs
        serviceScope.launch(Dispatchers.IO) {
            database.cueBarDao().updateTrackProgress(trackId, pos, dur)
        }
    }

    private fun initMediaSession() {
        mediaSession = MediaSession(this, "CueBarSession").apply {
            setCallback(object : MediaSession.Callback() {
                override fun onPlay() = startPlayback()
                override fun onPause() = pausePlayback()
                override fun onRewind() = skipBy(-currentPrefs.skipSeconds * 1000L)
                override fun onFastForward() = skipBy(currentPrefs.skipSeconds * 1000L)
                override fun onSeekTo(pos: Long) = seekTo(pos)
                override fun onStop() = stopEverything()
            })
            isActive = true
        }
    }

    private fun updateMediaSessionMetadata(title: String, durationMs: Long) {
        mediaSession?.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, getString(R.string.app_name))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
                .build()
        )
    }

    private fun updateMediaSessionState() {
        val state = PlaybackController.state.value
        val actions = PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_REWIND or
            PlaybackState.ACTION_FAST_FORWARD or
            PlaybackState.ACTION_SEEK_TO or
            PlaybackState.ACTION_STOP
        val pbState = if (state.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
        mediaSession?.setPlaybackState(
            PlaybackState.Builder()
                .setActions(actions)
                .setState(pbState, state.positionMs, if (state.isPlaying) state.speed else 0f)
                .build()
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_desc)
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(): Notification {
        val state = PlaybackController.state.value
        val contentIntent = if (state.isTemporarilyHidden) {
            servicePendingIntent(ACTION_RESUME_FROM_HIDE, 5)
        } else {
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
                },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        val title = when {
            state.isTemporarilyHidden -> "Play & Type paused & hidden"
            state.isPlaying -> "Play & Type playing"
            else -> "Play & Type paused"
        }

        val subtitle = when {
            state.isTemporarilyHidden -> "Tap to resume floating player"
            state.title.isNotBlank() -> state.title
            else -> getString(R.string.tagline)
        }

        return builder
            .setSmallIcon(R.drawable.ic_cuebar_notif)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(contentIntent)
            .setOngoing(state.isPlaying || state.isOverlayVisible || state.isTemporarilyHidden)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()
    }

    private fun updateNotification() {
        if (isStopping) return
        runCatching { notificationManager.notify(NOTIFICATION_ID, buildNotification()) }
    }

    private fun servicePendingIntent(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, FloatingAudioService::class.java).apply { this.action = action }
        return PendingIntent.getService(
            this,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun requestAudioFocus(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = audioFocusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
                .also { audioFocusRequest = it }
            audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        }
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusListener)
        }
    }

    private fun registerNoisyReceiver() {
        if (!isNoisyReceiverRegistered) {
            runCatching {
                registerReceiver(becomingNoisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
                isNoisyReceiverRegistered = true
            }
        }
    }

    private fun unregisterNoisyReceiver() {
        if (isNoisyReceiverRegistered) {
            runCatching { unregisterReceiver(becomingNoisyReceiver) }
            isNoisyReceiverRegistered = false
        }
    }

    private fun releasePlayer() {
        stopTicker()
        waveformJob?.cancel()
        mediaPlayer?.let { mp ->
            runCatching { mp.stop() }
            runCatching { mp.release() }
        }
        mediaPlayer = null
        isPrepared = false
    }

    override fun onDestroy() {
        persistCurrentProgress()
        unregisterNoisyReceiver()
        hideOverlay()
        releasePlayer()
        abandonAudioFocus()
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        PlaybackController.updateState {
            it.copy(isPlaying = false, isOverlayVisible = false, isServiceRunning = false)
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "cuebar_playback_channel"
        const val NOTIFICATION_ID = 1001

        const val ACTION_LOAD_TRACK = "com.example.cuebar.LOAD_TRACK"
        const val ACTION_OPEN_URI_FLOAT = "com.example.cuebar.OPEN_URI_FLOAT"
        const val ACTION_TOGGLE_PLAY = "com.example.cuebar.TOGGLE_PLAY"
        const val ACTION_PLAY = "com.example.cuebar.PLAY"
        const val ACTION_PAUSE = "com.example.cuebar.PAUSE"
        const val ACTION_REWIND = "com.example.cuebar.REWIND"
        const val ACTION_FORWARD = "com.example.cuebar.FORWARD"
        const val ACTION_SEEK_TO = "com.example.cuebar.SEEK_TO"
        const val ACTION_SET_SPEED = "com.example.cuebar.SET_SPEED"
        const val ACTION_SHOW_OVERLAY = "com.example.cuebar.SHOW_OVERLAY"
        const val ACTION_HIDE_OVERLAY = "com.example.cuebar.HIDE_OVERLAY"
        const val ACTION_PAUSE_AND_HIDE = "com.example.cuebar.PAUSE_AND_HIDE"
        const val ACTION_RESUME_FROM_HIDE = "com.example.cuebar.RESUME_FROM_HIDE"
        const val ACTION_RESET_OVERLAY_POSITION = "com.example.cuebar.RESET_POSITION"
        const val ACTION_STOP = "com.example.cuebar.STOP"

        const val EXTRA_TRACK_ID = "extra_track_id"
        const val EXTRA_URI = "extra_uri"
        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_POSITION_MS = "extra_position_ms"
        const val EXTRA_DURATION_MS = "extra_duration_ms"
        const val EXTRA_SPEED = "extra_speed"
        const val EXTRA_AUTO_PLAY = "extra_auto_play"
        const val EXTRA_SHOW_OVERLAY = "extra_show_overlay"
    }
}
