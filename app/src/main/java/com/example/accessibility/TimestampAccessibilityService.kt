package com.example.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import java.util.Locale

/**
 * Minimal AccessibilityService used strictly when the user taps the Timestamp button
 * on the floating player to paste a bold [hh:mm:ss] timestamp (with unbolded spaces
 * on both sides) directly at the cursor in Google Docs, Word, or other editors.
 */
class TimestampAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally no-op: we never monitor keystrokes or screen content in the background.
    }

    override fun onInterrupt() {
        // No ongoing feedback to interrupt.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (instance === this) {
            instance = null
        }
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    private fun performPasteAtCursor(): Boolean {
        val ownPkg = packageName

        // 1. Check the active window first (skipping our own package)
        rootInActiveWindow?.let { root ->
            if (root.packageName?.toString() != ownPkg) {
                if (tryPasteInRoot(root)) return true
            }
        }

        // 2. Check all interactive windows (essential for tablet split-screen / floating docks)
        val interactiveWindows = runCatching { windows }.getOrNull().orEmpty()
        val ordered = interactiveWindows.sortedByDescending { win ->
            (if (win.isFocused) 4 else 0) +
                (if (win.isActive) 2 else 0) +
                (if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION) 1 else 0)
        }
        for (win in ordered) {
            val root = runCatching { win.root }.getOrNull() ?: continue
            if (root.packageName?.toString() == ownPkg) continue
            if (tryPasteInRoot(root)) return true
        }
        return false
    }

    private fun tryPasteInRoot(root: AccessibilityNodeInfo): Boolean {
        // Preferred: the exact node currently holding input focus
        root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.let { focused ->
            if (focused.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                return true
            }
        }

        // Fallback: focused editable node
        findEditableNode(root, requireFocused = true)?.let { node ->
            if (node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                return true
            }
        }

        // Last resort: editable node advertising ACTION_PASTE
        findEditableNode(root, requireFocused = false)?.let { node ->
            if (node.performAction(AccessibilityNodeInfo.ACTION_PASTE)) {
                return true
            }
        }

        return false
    }

    private fun findEditableNode(
        node: AccessibilityNodeInfo?,
        requireFocused: Boolean,
        depth: Int = 0
    ): AccessibilityNodeInfo? {
        if (node == null || depth > 24) return null

        val supportsPaste = node.actionList.any { it.id == AccessibilityNodeInfo.ACTION_PASTE }
        if (requireFocused) {
            if (node.isFocused && (node.isEditable || supportsPaste)) {
                return node
            }
        } else {
            if (node.isEditable && supportsPaste) {
                return node
            }
        }

        for (i in 0 until node.childCount) {
            val found = findEditableNode(node.getChild(i), requireFocused, depth + 1)
            if (found != null) return found
        }
        return null
    }

    companion object {
        @Volatile
        private var instance: TimestampAccessibilityService? = null

        fun isServiceConnected(): Boolean = instance != null

        fun isEnabledInSettings(context: Context): Boolean {
            if (instance != null) return true
            val expected = ComponentName(context, TimestampAccessibilityService::class.java)
            val enabledServices = runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
                )
            }.getOrNull().orEmpty()
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)
            while (splitter.hasNext()) {
                val entry = ComponentName.unflattenFromString(splitter.next())
                if (entry == expected) return true
            }
            return false
        }

        fun openAccessibilitySettings(context: Context) {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            runCatching { context.startActivity(intent) }
        }

        fun formatBracketTimestamp(ms: Long): String {
            val safeMs = ms.coerceAtLeast(0L)
            val totalSeconds = safeMs / 1000L
            val hours = totalSeconds / 3600L
            val minutes = (totalSeconds % 3600L) / 60L
            val seconds = totalSeconds % 60L
            return String.format(Locale.US, "[unintelligible %02d:%02d:%02d]", hours, minutes, seconds)
        }

        /**
         * Copies " [unintelligible HH:mm:ss] " to the clipboard with bold formatting strictly on
         * the bracketed timestamp and unbolded non-collapsing spaces on both sides. Marks the clip
         * sensitive so Android hides the large clipboard text preview card.
         */
        fun copyFormattedTimestamp(context: Context, positionMs: Long): String {
            val stamp = formatBracketTimestamp(positionMs)
            val plainText = " $stamp "
            val htmlText = "<span style=\"font-weight:400;\">&nbsp;</span>" +
                "<b style=\"font-weight:700;\">$stamp</b>" +
                "<span style=\"font-weight:400;\">&nbsp;</span>"
            val clipData = ClipData.newHtmlText("Timestamp", plainText, htmlText).apply {
                val sensitiveKey = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ClipDescription.EXTRA_IS_SENSITIVE
                } else {
                    "android.content.extra.IS_SENSITIVE"
                }
                description.extras = (description.extras ?: PersistableBundle()).apply {
                    putBoolean(sensitiveKey, true)
                }
            }
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            clipboard?.setPrimaryClip(clipData)
            return stamp
        }

        fun pasteAtCursor(): Boolean {
            return runCatching { instance?.performPasteAtCursor() ?: false }.getOrDefault(false)
        }
    }
}
