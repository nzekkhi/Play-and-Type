package com.example.playback

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlin.math.abs

val SPEED_PRESETS = (5..20).map { it / 10f } // 0.5, 0.6, ..., 1.0, 1.1, ..., 2.0
val SKIP_PRESETS = listOf(2, 3, 4, 5, 10, 15)
val AUTO_REWIND_PRESETS = listOf(0, 1, 2, 3)
val LONG_PRESS_PRESETS = listOf(150, 200, 300, 400, 500)

data class AudioPlaybackState(
    val trackId: Long? = null,
    val uriString: String? = null,
    val title: String = "",
    val isLoaded: Boolean = false,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val isOverlayVisible: Boolean = false,
    val isTemporarilyHidden: Boolean = false,
    val isServiceRunning: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1.0f,
    val lastNonNormalSpeed: Float = 1.0f,
    val skipSeconds: Int = 5,
    val waveform: List<Float> = emptyList(),
    val errorMessage: String? = null
)

sealed interface PlaybackEvent {
    data class Error(val message: String) : PlaybackEvent
}

object PlaybackController {
    private val _state = MutableStateFlow(AudioPlaybackState())
    val state: StateFlow<AudioPlaybackState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<PlaybackEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<PlaybackEvent> = _events.asSharedFlow()

    fun updateState(transform: (AudioPlaybackState) -> AudioPlaybackState) {
        _state.update(transform)
    }

    fun emitEvent(event: PlaybackEvent) {
        _events.tryEmit(event)
    }

    fun loadTrack(
        context: Context,
        trackId: Long,
        uriString: String,
        title: String,
        startPositionMs: Long,
        durationMs: Long,
        speed: Float,
        autoPlay: Boolean,
        showOverlay: Boolean
    ) {
        val intent = Intent(context, FloatingAudioService::class.java).apply {
            action = FloatingAudioService.ACTION_LOAD_TRACK
            putExtra(FloatingAudioService.EXTRA_TRACK_ID, trackId)
            putExtra(FloatingAudioService.EXTRA_URI, uriString)
            putExtra(FloatingAudioService.EXTRA_TITLE, title)
            putExtra(FloatingAudioService.EXTRA_POSITION_MS, startPositionMs)
            putExtra(FloatingAudioService.EXTRA_DURATION_MS, durationMs)
            putExtra(FloatingAudioService.EXTRA_SPEED, speed)
            putExtra(FloatingAudioService.EXTRA_AUTO_PLAY, autoPlay)
            putExtra(FloatingAudioService.EXTRA_SHOW_OVERLAY, showOverlay)
        }
        ContextCompat.startForegroundService(context, intent)
    }

    fun sendAction(context: Context, action: String, extraLong: Long? = null, extraFloat: Float? = null) {
        val intent = Intent(context, FloatingAudioService::class.java).apply {
            this.action = action
            if (extraLong != null) putExtra(FloatingAudioService.EXTRA_POSITION_MS, extraLong)
            if (extraFloat != null) putExtra(FloatingAudioService.EXTRA_SPEED, extraFloat)
        }
        if (_state.value.isServiceRunning ||
            action == FloatingAudioService.ACTION_SHOW_OVERLAY ||
            action == FloatingAudioService.ACTION_PLAY
        ) {
            ContextCompat.startForegroundService(context, intent)
        }
    }

    fun play(context: Context) {
        sendAction(context, FloatingAudioService.ACTION_PLAY)
    }

    fun pause(context: Context) {
        sendAction(context, FloatingAudioService.ACTION_PAUSE)
    }

    fun togglePlayPause(context: Context) {
        sendAction(context, FloatingAudioService.ACTION_TOGGLE_PLAY)
    }

    fun rewind(context: Context) {
        sendAction(context, FloatingAudioService.ACTION_REWIND)
    }

    fun forward(context: Context) {
        sendAction(context, FloatingAudioService.ACTION_FORWARD)
    }

    fun seekTo(context: Context, positionMs: Long) {
        sendAction(context, FloatingAudioService.ACTION_SEEK_TO, extraLong = positionMs)
    }

    fun setSpeed(context: Context, speed: Float) {
        val rounded = (kotlin.math.round(speed * 10f) / 10f).coerceIn(0.5f, 2.0f)
        sendAction(context, FloatingAudioService.ACTION_SET_SPEED, extraFloat = rounded)
    }

    fun cycleSpeed(context: Context) {
        val current = _state.value.speed
        val idx = SPEED_PRESETS.indexOfFirst { abs(it - current) < 0.04f }
        val next = SPEED_PRESETS[(idx + 1) % SPEED_PRESETS.size]
        setSpeed(context, next)
    }

    fun showOverlay(context: Context) {
        sendAction(context, FloatingAudioService.ACTION_SHOW_OVERLAY)
    }

    fun hideOverlay(context: Context) {
        sendAction(context, FloatingAudioService.ACTION_HIDE_OVERLAY)
    }

    fun stopService(context: Context) {
        val intent = Intent(context, FloatingAudioService::class.java).apply {
            action = FloatingAudioService.ACTION_STOP
        }
        context.startService(intent)
    }

    fun resetOverlayPosition(context: Context) {
        sendAction(context, FloatingAudioService.ACTION_RESET_OVERLAY_POSITION)
    }
}
