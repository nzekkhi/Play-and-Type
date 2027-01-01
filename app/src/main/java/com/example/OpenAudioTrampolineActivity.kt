package com.example

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.core.content.ContextCompat
import com.example.playback.FloatingAudioService
import com.example.util.AudioFileHelper

/**
 * Zero-UI translucent trampoline Activity for "Open with -> CueBar".
 * Launches only the floating audio player service and finishes immediately without
 * ever opening CueBar's full-screen UI.
 */
class OpenAudioTrampolineActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uri: Uri? = intent?.data
        if (uri == null || intent?.action != Intent.ACTION_VIEW) {
            finish()
            return
        }

        // Preserve read permission if the source file manager supports persistable grants
        AudioFileHelper.tryTakePersistableReadPermission(this, uri)

        if (!Settings.canDrawOverlays(this)) {
            // Fall back to MainActivity only when overlay permission hasn't been granted yet
            val fallback = Intent(this, MainActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = uri
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(fallback)
            finish()
            return
        }

        val serviceIntent = Intent(this, FloatingAudioService::class.java).apply {
            action = FloatingAudioService.ACTION_OPEN_URI_FLOAT
            data = uri
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ContextCompat.startForegroundService(this, serviceIntent)
        finish()
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
