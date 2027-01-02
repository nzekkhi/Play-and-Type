package com.example

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.AppDestination
import com.example.ui.CueBarViewModel
import com.example.ui.screens.LibraryScreen
import com.example.ui.screens.OverlaySettingsScreen
import com.example.ui.screens.PermissionGateScreen
import com.example.ui.screens.StudioScreen
import com.example.ui.theme.MyApplicationTheme

class MainActivity : ComponentActivity() {

    private val viewModel: CueBarViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingAudioIntent(intent)

        setContent {
            MyApplicationTheme {
                CueBarApp(
                    viewModel = viewModel,
                    onGoHomeAndClose = { closeToHomeScreen() }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingAudioIntent(intent)
    }

    private fun handleIncomingAudioIntent(intent: Intent?) {
        if (intent?.getStringExtra(EXTRA_OPEN_TAB) == TAB_OVERLAY) {
            viewModel.selectTab(AppDestination.OVERLAY)
        }
        if (intent?.action == Intent.ACTION_VIEW) {
            intent.data?.let { uri ->
                val canFloat = viewModel.checkOverlayPermission()
                viewModel.importAudioUri(
                    uri = uri,
                    autoPlay = true,
                    showOverlay = canFloat,
                    goHomeOnImport = canFloat
                )
            }
        }
    }

    companion object {
        const val EXTRA_OPEN_TAB = "extra_open_tab"
        const val TAB_OVERLAY = "overlay"
    }

    private fun closeToHomeScreen() {
        val homeIntent = Intent(Intent.ACTION_MAIN).apply {
            addCategory(Intent.CATEGORY_HOME)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        runCatching { startActivity(homeIntent) }
        moveTaskToBack(true)
        finishAndRemoveTask()
    }
}

@Composable
private fun CueBarApp(
    viewModel: CueBarViewModel,
    onGoHomeAndClose: () -> Unit
) {
    val playbackState by viewModel.playbackState.collectAsStateWithLifecycle()
    val preferences by viewModel.preferences.collectAsStateWithLifecycle()
    val tracks by viewModel.tracks.collectAsStateWithLifecycle()
    val currentTab by viewModel.currentTab.collectAsStateWithLifecycle()
    val hasOverlayPermission by viewModel.hasOverlayPermission.collectAsStateWithLifecycle()
    val hasNotificationPermission by viewModel.hasNotificationPermission.collectAsStateWithLifecycle()
    val hasAccessibilityPermission by viewModel.hasAccessibilityPermission.collectAsStateWithLifecycle()
    val pendingNavigateHome by viewModel.pendingNavigateHome.collectAsStateWithLifecycle()

    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(Unit) {
        viewModel.snackbarMessages.collect { message ->
            snackbarHostState.showSnackbar(message)
        }
    }

    LaunchedEffect(pendingNavigateHome) {
        if (pendingNavigateHome) {
            viewModel.consumePendingNavigateHome()
            kotlinx.coroutines.delay(180L)
            onGoHomeAndClose()
        }
    }

    BackHandler(enabled = currentTab != AppDestination.STUDIO) {
        viewModel.selectTab(AppDestination.STUDIO)
    }

    val audioPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            val canFloat = viewModel.checkOverlayPermission()
            viewModel.importAudioUri(
                uri = uri,
                autoPlay = true,
                showOverlay = canFloat,
                goHomeOnImport = canFloat
            )
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        viewModel.refreshPermissions()
        if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // If user permanently denied or prompt was suppressed, route straight to App Notification Settings
            viewModel.openNotificationSettings()
        }
    }

    val requestNotificationPermission: () -> Unit = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    val launchAudioPicker: () -> Unit = {
        audioPickerLauncher.launch(arrayOf("audio/*", "video/*"))
    }

    // Require both Overlay and Notification permissions before entering the app
    if (!hasOverlayPermission || !hasNotificationPermission) {
        PermissionGateScreen(
            hasOverlayPermission = hasOverlayPermission,
            hasNotificationPermission = hasNotificationPermission,
            onGrantOverlayPermission = viewModel::openOverlayPermissionSettings,
            onGrantNotificationPermission = requestNotificationPermission
        )
        return
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            bottomBar = {
                if (!useRail) {
                    NavigationBar(
                        containerColor = MaterialTheme.colorScheme.surface,
                        tonalElevation = 2.dp
                    ) {
                        CueBarNavItem.entries.forEach { item ->
                            val selected = currentTab == item.destination
                            NavigationBarItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(item.destination) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes)
                                    )
                                },
                                label = { Text(stringResource(item.labelRes)) },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                ),
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail(
                        containerColor = MaterialTheme.colorScheme.surface,
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        CueBarNavItem.entries.forEach { item ->
                            val selected = currentTab == item.destination
                            NavigationRailItem(
                                selected = selected,
                                onClick = { viewModel.selectTab(item.destination) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) item.selectedIcon else item.unselectedIcon,
                                        contentDescription = stringResource(item.labelRes)
                                    )
                                },
                                label = { Text(stringResource(item.labelRes)) },
                                colors = NavigationRailItemDefaults.colors(
                                    selectedIconColor = MaterialTheme.colorScheme.primary,
                                    selectedTextColor = MaterialTheme.colorScheme.primary,
                                    indicatorColor = MaterialTheme.colorScheme.primaryContainer
                                ),
                                modifier = Modifier.testTag(item.testTag)
                            )
                        }
                    }
                }

                Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    when (currentTab) {
                        AppDestination.STUDIO -> {
                            StudioScreen(
                                playbackState = playbackState,
                                preferences = preferences,
                                recentTracks = tracks,
                                hasOverlayPermission = hasOverlayPermission,
                                onImportAudio = launchAudioPicker,
                                onGrantOverlayPermission = viewModel::openOverlayPermissionSettings,
                                onTogglePlayPause = viewModel::onStudioPlayPauseClick,
                                onRewind = viewModel::rewind,
                                onForward = viewModel::forward,
                                onSeekTo = viewModel::seekTo,
                                onSetSpeed = viewModel::setSpeed,
                                onToggleFloat = {
                                    if (!hasNotificationPermission && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                        requestNotificationPermission()
                                    }
                                    viewModel.toggleFloatingOverlay()
                                },
                                onSelectRecent = { track ->
                                    viewModel.loadRecentTrack(track, autoPlay = false, showOverlay = false)
                                },
                                onOpenEditor = viewModel::launchEditorApp
                            )
                        }

                        AppDestination.LIBRARY -> {
                            LibraryScreen(
                                tracks = tracks,
                                activeTrackId = playbackState.trackId,
                                onImportAudio = launchAudioPicker,
                                onSelectTrack = { track, shouldFloat ->
                                    viewModel.loadRecentTrack(
                                        track = track,
                                        autoPlay = shouldFloat,
                                        showOverlay = shouldFloat
                                    )
                                },
                                onRemoveTrack = viewModel::removeTrack
                            )
                        }

                        AppDestination.OVERLAY -> {
                            OverlaySettingsScreen(
                                preferences = preferences,
                                currentSpeed = playbackState.speed,
                                samplePositionMs = playbackState.positionMs,
                                hasOverlayPermission = hasOverlayPermission,
                                hasNotificationPermission = hasNotificationPermission,
                                hasAccessibilityPermission = hasAccessibilityPermission,
                                onSetOverlayTheme = viewModel::setOverlayTheme,
                                onSetOverlayOpacity = viewModel::setOverlayOpacity,
                                onSetOverlayWidthScale = viewModel::setOverlayWidthScale,
                                onSetKeepScreenOn = viewModel::setKeepScreenOn,
                                onSetSkipSeconds = viewModel::setSkipSeconds,
                                onSetAutoRewindSeconds = viewModel::setAutoRewindSeconds,
                                onSetSpeedLongPressMs = viewModel::setSpeedLongPressMs,
                                onResetPosition = viewModel::resetOverlayPosition,
                                onGrantOverlayPermission = viewModel::openOverlayPermissionSettings,
                                onGrantNotificationPermission = requestNotificationPermission,
                                onGrantAccessibilityPermission = viewModel::openAccessibilitySettings
                            )
                        }
                    }
                }
            }
        }
    }
}

private enum class CueBarNavItem(
    val destination: AppDestination,
    val labelRes: Int,
    val selectedIcon: androidx.compose.ui.graphics.vector.ImageVector,
    val unselectedIcon: androidx.compose.ui.graphics.vector.ImageVector,
    val testTag: String
) {
    STUDIO(
        destination = AppDestination.STUDIO,
        labelRes = R.string.nav_studio,
        selectedIcon = Icons.Rounded.GraphicEq,
        unselectedIcon = Icons.Outlined.GraphicEq,
        testTag = "nav_studio"
    ),
    LIBRARY(
        destination = AppDestination.LIBRARY,
        labelRes = R.string.nav_library,
        selectedIcon = Icons.Rounded.LibraryMusic,
        unselectedIcon = Icons.Outlined.LibraryMusic,
        testTag = "nav_library"
    ),
    OVERLAY(
        destination = AppDestination.OVERLAY,
        labelRes = R.string.nav_settings,
        selectedIcon = Icons.Rounded.Tune,
        unselectedIcon = Icons.Outlined.Tune,
        testTag = "nav_overlay"
    )
}
