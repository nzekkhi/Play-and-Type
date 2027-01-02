package com.example.ui

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.accessibility.TimestampAccessibilityService
import com.example.data.CueBarDatabase
import com.example.data.OverlayTheme
import com.example.data.PlayerPreferences
import com.example.data.PlayerPreferencesRepository
import com.example.data.TrackEntity
import com.example.playback.AudioPlaybackState
import com.example.playback.PlaybackController
import com.example.playback.PlaybackEvent
import com.example.util.AudioFileHelper
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class AppDestination {
    STUDIO, LIBRARY, OVERLAY
}

class CueBarViewModel(application: Application) : AndroidViewModel(application) {

    private val context = application.applicationContext
    private val dao = CueBarDatabase.getInstance(context).cueBarDao()
    private val prefsRepo = PlayerPreferencesRepository(context)

    val playbackState: StateFlow<AudioPlaybackState> = PlaybackController.state

    val preferences: StateFlow<PlayerPreferences> = prefsRepo.preferences.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = PlayerPreferences()
    )

    val tracks: StateFlow<List<TrackEntity>> = dao.observeAllTracks().stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _hasOverlayPermission = MutableStateFlow(checkOverlayPermission())
    val hasOverlayPermission: StateFlow<Boolean> = _hasOverlayPermission.asStateFlow()

    private val _hasNotificationPermission = MutableStateFlow(checkNotificationPermission())
    val hasNotificationPermission: StateFlow<Boolean> = _hasNotificationPermission.asStateFlow()

    private val _hasAccessibilityPermission = MutableStateFlow(checkAccessibilityPermission())
    val hasAccessibilityPermission: StateFlow<Boolean> = _hasAccessibilityPermission.asStateFlow()

    private val _currentTab = MutableStateFlow(AppDestination.STUDIO)
    val currentTab: StateFlow<AppDestination> = _currentTab.asStateFlow()

    private val _snackbarMessages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val snackbarMessages: SharedFlow<String> = _snackbarMessages.asSharedFlow()

    private val _pendingNavigateHome = MutableStateFlow(false)
    val pendingNavigateHome: StateFlow<Boolean> = _pendingNavigateHome.asStateFlow()

    init {
        viewModelScope.launch {
            PlaybackController.events.collect { event ->
                when (event) {
                    is PlaybackEvent.Error -> {
                        _snackbarMessages.tryEmit(event.message)
                    }
                }
            }
        }
    }

    fun selectTab(tab: AppDestination) {
        _currentTab.value = tab
    }

    fun refreshPermissions() {
        _hasOverlayPermission.value = checkOverlayPermission()
        _hasNotificationPermission.value = checkNotificationPermission()
        _hasAccessibilityPermission.value = checkAccessibilityPermission()
    }

    fun checkAccessibilityPermission(): Boolean =
        TimestampAccessibilityService.isEnabledInSettings(context)

    fun checkOverlayPermission(): Boolean = Settings.canDrawOverlays(context)

    fun checkNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    fun importAudioUri(
        uri: Uri,
        autoPlay: Boolean = true,
        showOverlay: Boolean = true,
        goHomeOnImport: Boolean = true
    ) {
        AudioFileHelper.tryTakePersistableReadPermission(context, uri)
        viewModelScope.launch {
            val meta = AudioFileHelper.extractMetadata(context, uri)
            if (!meta.hasAudioTrack) {
                _snackbarMessages.tryEmit(context.getString(R.string.error_no_audio_track))
                return@launch
            }
            val uriStr = uri.toString()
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
            val shouldFloat = showOverlay && checkOverlayPermission()
            PlaybackController.loadTrack(
                context = context,
                trackId = trackId,
                uriString = uriStr,
                title = meta.title,
                startPositionMs = resumePos,
                durationMs = meta.durationMs,
                speed = speed,
                autoPlay = autoPlay,
                showOverlay = shouldFloat
            )
            _currentTab.value = AppDestination.STUDIO
            if (goHomeOnImport && shouldFloat) {
                _pendingNavigateHome.value = true
            }
        }
    }

    fun consumePendingNavigateHome() {
        _pendingNavigateHome.value = false
    }

    fun loadRecentTrack(track: TrackEntity, autoPlay: Boolean = false, showOverlay: Boolean = false) {
        val shouldFloat = showOverlay && checkOverlayPermission()
        PlaybackController.loadTrack(
            context = context,
            trackId = track.id,
            uriString = track.uriString,
            title = track.title,
            startPositionMs = track.lastPositionMs,
            durationMs = track.durationMs,
            speed = track.playbackSpeed,
            autoPlay = autoPlay,
            showOverlay = shouldFloat
        )
        _currentTab.value = AppDestination.STUDIO
        if (shouldFloat && autoPlay) {
            _pendingNavigateHome.value = true
        }
    }

    fun removeTrack(trackId: Long) {
        viewModelScope.launch {
            if (playbackState.value.trackId == trackId) {
                PlaybackController.stopService(context)
            }
            dao.deleteTrack(trackId)
        }
    }

    /**
     * Clicking Play in the full-screen app opens the floating player, starts playback,
     * and closes the full-screen app straight to the launcher home screen.
     */
    fun onStudioPlayPauseClick() {
        val state = playbackState.value
        if (state.isPlaying) {
            PlaybackController.pause(context)
        } else {
            if (checkOverlayPermission()) {
                PlaybackController.showOverlay(context)
                PlaybackController.play(context)
                _pendingNavigateHome.value = true
            } else {
                PlaybackController.play(context)
            }
        }
    }

    fun rewind() = PlaybackController.rewind(context)
    fun forward() = PlaybackController.forward(context)
    fun seekTo(ms: Long) = PlaybackController.seekTo(context, ms)
    fun setSpeed(speed: Float) = PlaybackController.setSpeed(context, speed)

    fun toggleFloatingOverlay() {
        refreshPermissions()
        if (!checkOverlayPermission()) {
            openOverlayPermissionSettings()
            return
        }
        if (playbackState.value.isOverlayVisible) {
            PlaybackController.hideOverlay(context)
        } else {
            PlaybackController.showOverlay(context)
        }
    }

    // Preferences setters
    fun setSkipSeconds(seconds: Int) = viewModelScope.launch { prefsRepo.setSkipSeconds(seconds) }
    fun setAutoRewindSeconds(seconds: Int) = viewModelScope.launch { prefsRepo.setAutoRewindSeconds(seconds) }
    fun setOverlayTheme(theme: OverlayTheme) = viewModelScope.launch { prefsRepo.setOverlayTheme(theme) }
    fun setOverlayOpacity(opacity: Float) = viewModelScope.launch { prefsRepo.setOverlayOpacity(opacity) }
    fun setOverlayWidthScale(scale: Float) = viewModelScope.launch { prefsRepo.setOverlayWidthScale(scale) }
    fun setSpeedLongPressMs(ms: Int) = viewModelScope.launch { prefsRepo.setSpeedLongPressMs(ms) }
    fun setKeepScreenOn(keep: Boolean) = viewModelScope.launch { prefsRepo.setKeepScreenOn(keep) }

    fun resetOverlayPosition() {
        viewModelScope.launch {
            prefsRepo.resetOverlayPosition()
            PlaybackController.resetOverlayPosition(context)
            _snackbarMessages.tryEmit("Floating bar size and position reset")
        }
    }

    fun openOverlayPermissionSettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        ).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { context.startActivity(intent) }
    }

    fun openNotificationSettings() {
        val intent = Intent().apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                action = Settings.ACTION_APP_NOTIFICATION_SETTINGS
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            } else {
                action = Settings.ACTION_APPLICATION_DETAILS_SETTINGS
                data = Uri.parse("package:${context.packageName}")
            }
            flags = Intent.FLAG_ACTIVITY_NEW_TASK
        }
        runCatching { context.startActivity(intent) }
    }

    fun openAccessibilitySettings() {
        TimestampAccessibilityService.openAccessibilitySettings(context)
    }

    fun launchEditorApp(packageName: String, label: String) {
        if (checkOverlayPermission() && playbackState.value.isLoaded && !playbackState.value.isOverlayVisible) {
            PlaybackController.showOverlay(context)
        }
        val launchIntent = context.packageManager.getLaunchIntentForPackage(packageName)
        if (launchIntent != null) {
            launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(launchIntent)
        } else {
            _snackbarMessages.tryEmit("$label is not installed on this device")
        }
    }

    companion object {
        const val PKG_GOOGLE_DOCS = "com.google.android.apps.docs.editors.docs"
        const val PKG_MICROSOFT_WORD = "com.microsoft.office.word"
    }
}
