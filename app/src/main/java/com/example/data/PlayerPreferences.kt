package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.cueBarDataStore: DataStore<Preferences> by preferencesDataStore(name = "cuebar_prefs")

enum class OverlayTheme {
    DARK, LIGHT
}

data class PlayerPreferences(
    val skipSeconds: Int = 5,
    val autoRewindOnResumeSeconds: Int = 1,
    val speedLongPressMs: Int = 200,
    val overlayTheme: OverlayTheme = OverlayTheme.LIGHT,
    val overlayOpacity: Float = 0.94f,
    val overlayWidthScale: Float = 1.0f,
    val keepScreenOnWhileFloating: Boolean = false,
    val overlayX: Int = -1,
    val overlayY: Int = -1
)

class PlayerPreferencesRepository(context: Context) {
    private val dataStore = context.applicationContext.cueBarDataStore

    private object Keys {
        val SKIP_SECONDS = intPreferencesKey("skip_seconds")
        val AUTO_REWIND_SECONDS = intPreferencesKey("auto_rewind_seconds")
        val SPEED_LONG_PRESS_MS = intPreferencesKey("speed_long_press_ms")
        val OVERLAY_THEME = stringPreferencesKey("overlay_theme")
        val OVERLAY_OPACITY = floatPreferencesKey("overlay_opacity")
        val OVERLAY_WIDTH_SCALE = floatPreferencesKey("overlay_width_scale")
        val KEEP_SCREEN_ON = booleanPreferencesKey("keep_screen_on")
        val OVERLAY_X = intPreferencesKey("overlay_x")
        val OVERLAY_Y = intPreferencesKey("overlay_y")
    }

    val preferences: Flow<PlayerPreferences> = dataStore.data.map { prefs ->
        val themeStr = prefs[Keys.OVERLAY_THEME] ?: OverlayTheme.LIGHT.name
        val theme = runCatching { OverlayTheme.valueOf(themeStr) }.getOrDefault(OverlayTheme.LIGHT)
        PlayerPreferences(
            skipSeconds = prefs[Keys.SKIP_SECONDS] ?: 5,
            autoRewindOnResumeSeconds = prefs[Keys.AUTO_REWIND_SECONDS] ?: 1,
            speedLongPressMs = (prefs[Keys.SPEED_LONG_PRESS_MS] ?: 200).coerceIn(100, 1000),
            overlayTheme = theme,
            overlayOpacity = (prefs[Keys.OVERLAY_OPACITY] ?: 0.94f).coerceIn(0.65f, 1.0f),
            overlayWidthScale = (prefs[Keys.OVERLAY_WIDTH_SCALE] ?: 1.0f).coerceIn(0.85f, 1.85f),
            keepScreenOnWhileFloating = prefs[Keys.KEEP_SCREEN_ON] ?: false,
            overlayX = prefs[Keys.OVERLAY_X] ?: -1,
            overlayY = prefs[Keys.OVERLAY_Y] ?: -1
        )
    }

    suspend fun setSkipSeconds(seconds: Int) {
        dataStore.edit { it[Keys.SKIP_SECONDS] = seconds.coerceIn(1, 30) }
    }

    suspend fun setAutoRewindSeconds(seconds: Int) {
        dataStore.edit { it[Keys.AUTO_REWIND_SECONDS] = seconds.coerceIn(0, 5) }
    }

    suspend fun setSpeedLongPressMs(ms: Int) {
        dataStore.edit { it[Keys.SPEED_LONG_PRESS_MS] = ms.coerceIn(100, 1000) }
    }

    suspend fun setOverlayTheme(theme: OverlayTheme) {
        dataStore.edit { it[Keys.OVERLAY_THEME] = theme.name }
    }

    suspend fun setOverlayOpacity(opacity: Float) {
        dataStore.edit { it[Keys.OVERLAY_OPACITY] = opacity.coerceIn(0.65f, 1.0f) }
    }

    suspend fun setOverlayWidthScale(scale: Float) {
        dataStore.edit { it[Keys.OVERLAY_WIDTH_SCALE] = scale.coerceIn(0.85f, 1.85f) }
    }

    suspend fun setKeepScreenOn(keep: Boolean) {
        dataStore.edit { it[Keys.KEEP_SCREEN_ON] = keep }
    }

    suspend fun setOverlayPosition(x: Int, y: Int) {
        dataStore.edit {
            it[Keys.OVERLAY_X] = x
            it[Keys.OVERLAY_Y] = y
        }
    }

    suspend fun resetOverlayPosition() {
        dataStore.edit {
            it[Keys.OVERLAY_X] = -1
            it[Keys.OVERLAY_Y] = -1
            it[Keys.OVERLAY_WIDTH_SCALE] = 1.0f
        }
    }
}
