package com.example.playback

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import com.example.R
import com.example.data.OverlayTheme
import com.example.data.PlayerPreferences
import com.example.util.TimeFormatter
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Lightweight programmatic floating overlay dock managed via WindowManager.
 * Uses FLAG_NOT_FOCUSABLE so keyboard focus stays in Google Docs / Word / Notes while typing.
 *
 * Layout:
 *   Drag Bar:  ─────────────── (top center grabber)
 *   Header:    [Title]   [ − | 1.0× | + ]  |  [Hide] [X]
 *   Scrub:     [00:00  ────────●────────  00:00]
 *   Divider:   ─────────────────────────────────────────
 *   Transport: [⚙]    [rw]   [play]   [fw]    [1.0×⇄]
 */
class FloatingOverlayViewHolder(
    private val context: Context,
    private val windowManager: WindowManager,
    private val onRewind: () -> Unit,
    private val onPlayPause: () -> Unit,
    private val onForward: () -> Unit,
    private val onSeekTo: (Long) -> Unit,
    private val onCycleSpeed: () -> Unit,
    private val onDecreaseSpeed: () -> Unit,
    private val onIncreaseSpeed: () -> Unit,
    private val onResetSpeed: () -> Unit,
    private val onToggleNormalSpeed: () -> Unit,
    private val onInsertTimestamp: () -> Unit,
    private val onOpenSettings: () -> Unit,
    private val onPauseAndHide: () -> Unit,
    private val onCloseOverlay: () -> Unit,
    private val onPositionChanged: (Int, Int) -> Unit,
    private val onWidthScaleChanged: (Float) -> Unit
) {
    private var rootView: FrameLayout? = null
    private var contentColumn: LinearLayout? = null
    private var topDragBar: View? = null
    private var headerRow: LinearLayout? = null
    private var speedStepperPill: LinearLayout? = null
    private var headerDivider: View? = null
    private var scrubRow: LinearLayout? = null
    private var transportDivider: View? = null
    private var transportRow: LinearLayout? = null

    private var titleText: TextView? = null
    private var elapsedText: TextView? = null
    private var durationText: TextView? = null
    private var headerSpeedButton: TextView? = null
    private var speedMinusButton: ImageButton? = null
    private var speedPlusButton: ImageButton? = null
    private var pauseHideButton: ImageButton? = null
    private var closeButton: ImageButton? = null

    private var settingsButton: ImageButton? = null
    private var timestampButton: ImageButton? = null
    private var transportLeftGroup: LinearLayout? = null
    private var transportRightGroup: LinearLayout? = null
    private var playButton: ImageButton? = null
    private var rewindContainer: LinearLayout? = null
    private var rewindIcon: ImageView? = null
    private var rewindLabel: TextView? = null
    private var forwardContainer: LinearLayout? = null
    private var forwardIcon: ImageView? = null
    private var forwardLabel: TextView? = null
    private var normalSpeedToggleButton: TextView? = null
    private var resizeHandle: ImageView? = null
    private var seekBar: SeekBar? = null

    private var layoutParams: WindowManager.LayoutParams? = null
    private var isUserSeeking = false
    private var isResizing = false
    private var currentWidthScale = 1.0f
    private var currentPrefs = PlayerPreferences()
    private var currentState = AudioPlaybackState()

    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingSpeedReset: Runnable? = null

    val isAttached: Boolean
        get() = rootView != null

    @SuppressLint("ClickableViewAccessibility")
    fun show(initialPrefs: PlayerPreferences, initialState: AudioPlaybackState) {
        currentPrefs = initialPrefs
        currentState = initialState
        if (rootView != null) {
            updateAppearance(initialPrefs)
            updateState(initialState)
            return
        }

        currentWidthScale = initialPrefs.overlayWidthScale.coerceIn(MIN_WIDTH_SCALE, MAX_WIDTH_SCALE)

        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        var flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
        if (initialPrefs.keepScreenOnWhileFloating) {
            flags = flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        }

        val metrics = context.resources.displayMetrics
        val defaultX = dp(16)
        val defaultY = (metrics.heightPixels * 0.16f).toInt().coerceAtLeast(dp(64))

        val lp = WindowManager.LayoutParams(
            computeBaseWidthPx(),
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = if (initialPrefs.overlayX >= 0) initialPrefs.overlayX else defaultX
            y = if (initialPrefs.overlayY >= 0) initialPrefs.overlayY else defaultY
        }
        layoutParams = lp

        val root = FrameLayout(context).apply {
            elevation = dp(12).toFloat()
            clipChildren = false
            clipToPadding = false
        }

        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
        }

        // ── 0. Subtle top drag bar indicating you can grab the top area to move the window ──
        val dragBarContainer = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(2)
                bottomMargin = dp(2)
            }
            contentDescription = context.getString(R.string.cd_drag_overlay)
        }
        val dragBar = View(context).apply {
            layoutParams = FrameLayout.LayoutParams(dp(34), dp(4), Gravity.CENTER)
        }
        dragBarContainer.addView(dragBar)

        // ── 1. Header: [Title]  [− | 1.0× | +]  |  [Hide] [X] ──
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val title = TextView(context).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val stepperPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                dp(32)
            ).apply {
                marginStart = dp(6)
            }
        }

        val minusBtn = createIconButton(
            R.drawable.ic_remove,
            context.getString(R.string.cd_speed_decrease)
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onDecreaseSpeed()
        }.apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                tooltipText = context.getString(R.string.cd_speed_decrease)
            }
        }

        val hdrSpdBtn = TextView(context).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            text = TimeFormatter.formatSpeed(initialState.speed)
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            includeFontPadding = false
        }
        attachSpeedTouchListener(hdrSpdBtn)

        val plusBtn = createIconButton(
            R.drawable.ic_add,
            context.getString(R.string.cd_speed_increase)
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onIncreaseSpeed()
        }.apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                tooltipText = context.getString(R.string.cd_speed_increase)
            }
        }

        stepperPill.addView(minusBtn)
        stepperPill.addView(hdrSpdBtn)
        stepperPill.addView(plusBtn)

        val hDivider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(1), dp(18)).apply {
                marginStart = dp(7)
                marginEnd = dp(4)
            }
        }

        val hideBtn = createIconButton(
            R.drawable.ic_visibility_off,
            context.getString(R.string.cd_pause_hide)
        ) {
            onPauseAndHide()
        }.apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                tooltipText = context.getString(R.string.cd_pause_hide)
            }
        }

        val closeBtn = createIconButton(
            R.drawable.ic_close,
            context.getString(R.string.cd_close_overlay)
        ) {
            onCloseOverlay()
        }

        header.addView(title)
        header.addView(stepperPill)
        header.addView(hDivider)
        header.addView(hideBtn)
        header.addView(closeBtn)

        // ── 2. Scrubber Row ──
        val sRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val elapsed = TextView(context).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            text = "00:00"
        }
        val sb = SeekBar(context).apply {
            max = 1000
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && currentState.durationMs > 0L) {
                        val previewMs = (currentState.durationMs * progress) / 1000L
                        elapsedText?.text = TimeFormatter.formatDuration(previewMs)
                    }
                }

                override fun onStartTrackingTouch(seekBar: SeekBar?) {
                    isUserSeeking = true
                }

                override fun onStopTrackingTouch(seekBar: SeekBar?) {
                    isUserSeeking = false
                    val progress = seekBar?.progress ?: 0
                    if (currentState.durationMs > 0L) {
                        onSeekTo((currentState.durationMs * progress) / 1000L)
                    }
                }
            })
        }
        val total = TextView(context).apply {
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            text = "00:00"
        }
        sRow.addView(elapsed)
        sRow.addView(sb)
        sRow.addView(total)

        // Subtle horizontal hairline divider anchoring the primary transport row
        val tDivider = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(1)
            ).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
                topMargin = dp(2)
                bottomMargin = dp(4)
            }
        }

        // ── 3. Transport Row: [⚙ ⏱]   [rw]  [play]  [fw]   [1.0×⇄] ──
        val tRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val leftGroup = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
        }

        val settingsBtn = createIconButton(
            R.drawable.ic_settings,
            context.getString(R.string.cd_open_settings)
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onOpenSettings()
        }.apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                tooltipText = context.getString(R.string.cd_open_settings)
            }
        }

        val timestampBtn = createIconButton(
            R.drawable.ic_timestamp,
            context.getString(R.string.cd_insert_timestamp)
        ) {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            onInsertTimestamp()
        }.apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                tooltipText = context.getString(R.string.cd_insert_timestamp)
            }
        }

        leftGroup.addView(settingsBtn)
        leftGroup.addView(timestampBtn)

        val rwContainer = createSkipControl(R.drawable.ic_replay_skip, "-${initialPrefs.skipSeconds}s") {
            onRewind()
        }
        val rwIcon = rwContainer.getChildAt(0) as ImageView
        val rwLabel = rwContainer.getChildAt(1) as TextView

        val playBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_play_arrow)
            contentDescription = context.getString(R.string.cd_play)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener { onPlayPause() }
        }

        val fwContainer = createSkipControl(R.drawable.ic_forward_skip, "+${initialPrefs.skipSeconds}s") {
            onForward()
        }
        val fwIcon = fwContainer.getChildAt(0) as ImageView
        val fwLabel = fwContainer.getChildAt(1) as TextView

        val rightGroup = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
        }

        // Quick 1.0x <-> custom speed toggle chip, balanced against leftGroup so Play stays dead-center
        val normalSpdToggle = TextView(context).apply {
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            text = "1.0×"
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            includeFontPadding = false
            contentDescription = context.getString(R.string.cd_toggle_normal_speed)
            setOnClickListener {
                it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                onToggleNormalSpeed()
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                tooltipText = context.getString(R.string.cd_toggle_normal_speed)
            }
        }

        rightGroup.addView(normalSpdToggle)

        // Balanced spacers keep Play dead-center and gently spread skip buttons as width grows
        val leftSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }
        val rwPlaySpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 0.45f)
        }
        val playFwSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 0.45f)
        }
        val rightSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        tRow.addView(leftGroup)
        tRow.addView(leftSpacer)
        tRow.addView(rwContainer)
        tRow.addView(rwPlaySpacer)
        tRow.addView(playBtn)
        tRow.addView(playFwSpacer)
        tRow.addView(fwContainer)
        tRow.addView(rightSpacer)
        tRow.addView(rightGroup)

        content.addView(dragBarContainer)
        content.addView(header)
        content.addView(sRow)
        content.addView(tDivider)
        content.addView(tRow)

        // Subtle vertical double-bar grip centered on the right edge for horizontal width drag
        val resizeGrip = ImageView(context).apply {
            setImageResource(R.drawable.ic_resize_corner)
            contentDescription = context.getString(R.string.cd_resize_overlay)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            layoutParams = FrameLayout.LayoutParams(dp(18), dp(40), Gravity.CENTER_VERTICAL or Gravity.END)
            setPadding(dp(2), dp(6), dp(2), dp(6))
        }

        root.addView(content)
        root.addView(resizeGrip)

        attachDragListener(root, lp)
        attachDragListener(dragBarContainer, lp)
        attachDragListener(header, lp)
        attachResizeListener(resizeGrip, lp)

        rootView = root
        contentColumn = content
        topDragBar = dragBar
        headerRow = header
        speedStepperPill = stepperPill
        headerDivider = hDivider
        scrubRow = sRow
        transportDivider = tDivider
        transportRow = tRow
        titleText = title
        elapsedText = elapsed
        durationText = total
        headerSpeedButton = hdrSpdBtn
        speedMinusButton = minusBtn
        speedPlusButton = plusBtn
        pauseHideButton = hideBtn
        closeButton = closeBtn
        settingsButton = settingsBtn
        timestampButton = timestampBtn
        transportLeftGroup = leftGroup
        transportRightGroup = rightGroup
        playButton = playBtn
        rewindContainer = rwContainer
        rewindIcon = rwIcon
        rewindLabel = rwLabel
        forwardContainer = fwContainer
        forwardIcon = fwIcon
        forwardLabel = fwLabel
        normalSpeedToggleButton = normalSpdToggle
        resizeHandle = resizeGrip
        seekBar = sb

        applyLayoutSizes()
        applyWindowWidth(currentWidthScale)
        updateAppearance(initialPrefs)
        updateState(initialState)

        runCatching {
            windowManager.addView(root, lp)
        }.onFailure {
            rootView = null
        }
    }

    fun updateAppearance(prefs: PlayerPreferences) {
        currentPrefs = prefs
        val root = rootView ?: return

        val prefW = prefs.overlayWidthScale.coerceIn(MIN_WIDTH_SCALE, MAX_WIDTH_SCALE)
        if (!isResizing && abs(prefW - currentWidthScale) > 0.01f) {
            applyWindowWidth(prefW)
        }

        val isDark = prefs.overlayTheme == OverlayTheme.DARK
        val alphaInt = (prefs.overlayOpacity.coerceIn(0.65f, 1.0f) * 255).toInt()

        val bgBase = if (isDark) Color.parseColor("#16181D") else Color.parseColor("#FFFFFF")
        val bgColor = ColorUtils.setAlphaComponent(bgBase, alphaInt)
        val strokeColor = if (isDark) Color.parseColor("#30FFFFFF") else Color.parseColor("#22000000")
        val dividerColor = if (isDark) Color.parseColor("#1FFFFFFF") else Color.parseColor("#14000000")
        val dragBarColor = if (isDark) Color.parseColor("#55FFFFFF") else Color.parseColor("#33141619")
        val fgPrimary = if (isDark) Color.parseColor("#F4F3EF") else Color.parseColor("#141619")
        val fgMuted = if (isDark) Color.parseColor("#A6AAB2") else Color.parseColor("#5C636E")
        val accent = Color.parseColor("#E84A27")
        val accentRipple = Color.parseColor("#44FFFFFF")
        val neutralRipple = if (isDark) Color.parseColor("#2AFFFFFF") else Color.parseColor("#1A000000")
        val chipBg = if (isDark) Color.parseColor("#1EFFFFFF") else Color.parseColor("#0F141619")
        val chipStroke = if (isDark) Color.parseColor("#24FFFFFF") else Color.parseColor("#18000000")

        root.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(22).toFloat()
            setColor(bgColor)
            setStroke(dp(1), strokeColor)
        }

        topDragBar?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(2).toFloat()
            setColor(dragBarColor)
        }

        speedStepperPill?.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(16).toFloat()
            setColor(chipBg)
            setStroke(dp(1), chipStroke)
        }

        headerDivider?.setBackgroundColor(dividerColor)
        transportDivider?.setBackgroundColor(dividerColor)

        layoutParams?.let { lp ->
            val wantWake = prefs.keepScreenOnWhileFloating
            val hasWake = (lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) != 0
            if (wantWake != hasWake) {
                lp.flags = if (wantWake) {
                    lp.flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
                } else {
                    lp.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON.inv()
                }
                if (root.isAttachedToWindow) {
                    runCatching { windowManager.updateViewLayout(root, lp) }
                }
            }
        }

        titleText?.setTextColor(fgPrimary)
        elapsedText?.setTextColor(fgPrimary)
        durationText?.setTextColor(fgPrimary)
        resizeHandle?.imageTintList = ColorStateList.valueOf(ColorUtils.setAlphaComponent(fgMuted, 200))

        rewindIcon?.imageTintList = ColorStateList.valueOf(fgPrimary)
        rewindLabel?.setTextColor(fgMuted)
        rewindLabel?.text = "-${prefs.skipSeconds}s"
        rewindContainer?.background = circularRipple(neutralRipple)
        rewindContainer?.contentDescription = context.getString(R.string.cd_rewind, prefs.skipSeconds)

        forwardIcon?.imageTintList = ColorStateList.valueOf(fgPrimary)
        forwardLabel?.setTextColor(fgMuted)
        forwardLabel?.text = "+${prefs.skipSeconds}s"
        forwardContainer?.background = circularRipple(neutralRipple)
        forwardContainer?.contentDescription = context.getString(R.string.cd_forward, prefs.skipSeconds)

        playButton?.background = RippleDrawable(
            ColorStateList.valueOf(accentRipple),
            GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(accent)
            },
            null
        )
        playButton?.imageTintList = ColorStateList.valueOf(Color.WHITE)

        headerSpeedButton?.setTextColor(fgPrimary)
        headerSpeedButton?.background = RippleDrawable(
            ColorStateList.valueOf(neutralRipple),
            null,
            GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(Color.WHITE)
            }
        )

        listOf(settingsButton, pauseHideButton, closeButton).forEach { btn ->
            btn?.imageTintList = ColorStateList.valueOf(fgMuted)
            btn?.background = circularRipple(neutralRipple)
        }
        timestampButton?.imageTintList = ColorStateList.valueOf(fgPrimary)
        timestampButton?.background = circularRipple(neutralRipple)
        listOf(speedMinusButton, speedPlusButton).forEach { btn ->
            btn?.imageTintList = ColorStateList.valueOf(fgPrimary)
            btn?.background = circularRipple(neutralRipple)
        }

        seekBar?.progressTintList = ColorStateList.valueOf(accent)
        seekBar?.thumbTintList = ColorStateList.valueOf(accent)
        seekBar?.progressBackgroundTintList = ColorStateList.valueOf(fgMuted)

        updateSpeedControls(currentState.speed, currentState.lastNonNormalSpeed)
    }

    fun updateState(state: AudioPlaybackState) {
        currentState = state
        val root = rootView ?: return

        titleText?.text = state.title.ifBlank { context.getString(R.string.app_name) }
        playButton?.setImageResource(if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow)
        playButton?.contentDescription = context.getString(if (state.isPlaying) R.string.cd_pause else R.string.cd_play)
        headerSpeedButton?.text = TimeFormatter.formatSpeed(state.speed)
        updateSpeedControls(state.speed, state.lastNonNormalSpeed)

        val formattedPos = TimeFormatter.formatDuration(state.positionMs)
        val formattedDur = TimeFormatter.formatDuration(state.durationMs)
        durationText?.text = formattedDur

        if (!isUserSeeking) {
            elapsedText?.text = formattedPos
            val progress = if (state.durationMs > 0L) {
                ((state.positionMs.toDouble() / state.durationMs.toDouble()) * 1000.0).toInt().coerceIn(0, 1000)
            } else 0
            seekBar?.progress = progress
        }

        if (root.isAttachedToWindow) {
            root.requestLayout()
        }
    }

    fun resetPositionAndSize() {
        val root = rootView ?: return
        val lp = layoutParams ?: return
        currentWidthScale = 1.0f
        applyWindowWidth(1.0f)
        updateAppearance(currentPrefs.copy(overlayWidthScale = 1.0f))
        val metrics = context.resources.displayMetrics
        lp.x = dp(16)
        lp.y = (metrics.heightPixels * 0.16f).toInt().coerceAtLeast(dp(64))
        runCatching { windowManager.updateViewLayout(root, lp) }
        onPositionChanged(lp.x, lp.y)
    }

    fun hide() {
        cancelPendingSpeedReset()
        val root = rootView ?: return
        runCatching { windowManager.removeView(root) }
        rootView = null
        layoutParams = null
    }

    private fun applyLayoutSizes() {
        val content = contentColumn ?: return
        content.setPadding(dp(8), dp(6), dp(4), dp(8))

        headerRow?.apply {
            setPadding(dp(6), 0, dp(2), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        titleText?.apply {
            textSize = 13f
            (layoutParams as? LinearLayout.LayoutParams)?.marginEnd = dp(4)
        }

        val stepperBtnSize = dp(30)
        val stepperBtnPad = dp(6)
        listOf(speedMinusButton, speedPlusButton).forEach { btn ->
            btn?.layoutParams = LinearLayout.LayoutParams(stepperBtnSize, stepperBtnSize)
            btn?.setPadding(stepperBtnPad, stepperBtnPad, stepperBtnPad, stepperBtnPad)
        }
        headerSpeedButton?.apply {
            textSize = 11.5f
            minWidth = dp(40)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.MATCH_PARENT
            )
            setPadding(dp(4), 0, dp(4), 0)
        }

        val winActionSize = dp(34)
        val winActionPad = dp(7)
        listOf(pauseHideButton, closeButton).forEach { btn ->
            btn?.layoutParams = LinearLayout.LayoutParams(winActionSize, winActionSize)
            btn?.setPadding(winActionPad, winActionPad, winActionPad, winActionPad)
        }

        // Extra right padding on scrubRow keeps total duration clear of the right-edge resize grip
        scrubRow?.apply {
            setPadding(dp(6), dp(2), dp(18), dp(2))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        elapsedText?.textSize = 12f
        durationText?.textSize = 12f
        seekBar?.layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginStart = dp(4)
            marginEnd = dp(4)
        }

        val skipSize = dp(44)
        val skipIconSize = dp(20)
        listOf(rewindContainer, forwardContainer).forEach { container ->
            container?.layoutParams = LinearLayout.LayoutParams(skipSize, skipSize)
        }
        listOf(rewindIcon, forwardIcon).forEach { icon ->
            icon?.layoutParams = LinearLayout.LayoutParams(skipIconSize, skipIconSize)
        }
        listOf(rewindLabel, forwardLabel).forEach { label ->
            label?.textSize = 9.5f
            (label?.layoutParams as? LinearLayout.LayoutParams)?.topMargin = dp(1)
        }

        val playSize = dp(48)
        val playPad = dp(11)
        playButton?.apply {
            setPadding(playPad, playPad, playPad, playPad)
            layoutParams = LinearLayout.LayoutParams(playSize, playSize).apply {
                marginStart = dp(2)
                marginEnd = dp(2)
            }
        }

        // Equal 80dp side groups keep Play dead-center while housing Settings + Timestamp on the left and 1x toggle on the right
        val sideGroupWidth = dp(80)
        transportLeftGroup?.layoutParams = LinearLayout.LayoutParams(sideGroupWidth, dp(44))
        transportRightGroup?.layoutParams = LinearLayout.LayoutParams(sideGroupWidth, dp(44))

        settingsButton?.apply {
            setPadding(dp(8), dp(10), dp(8), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(40))
        }

        timestampButton?.apply {
            setPadding(dp(8), dp(10), dp(8), dp(10))
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(40)).apply {
                marginStart = dp(2)
            }
        }

        normalSpeedToggleButton?.apply {
            textSize = 11.5f
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(34))
        }

        transportRow?.setPadding(dp(6), 0, dp(10), 0)

        resizeHandle?.layoutParams = FrameLayout.LayoutParams(
            dp(18),
            dp(40),
            Gravity.CENTER_VERTICAL or Gravity.END
        )
    }

    private fun applyWindowWidth(widthScale: Float) {
        currentWidthScale = widthScale.coerceIn(MIN_WIDTH_SCALE, MAX_WIDTH_SCALE)

        val lp = layoutParams ?: return
        val content = contentColumn ?: return
        val metrics = context.resources.displayMetrics
        val minW = computeMinWidthPx()
        val maxW = (metrics.widthPixels - dp(8)).coerceAtLeast(minW)
        val targetW = (computeBaseWidthPx() * currentWidthScale).roundToInt().coerceIn(minW, maxW)

        lp.width = targetW
        lp.height = WindowManager.LayoutParams.WRAP_CONTENT
        content.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT,
            FrameLayout.LayoutParams.WRAP_CONTENT
        )
        transportRow?.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )

        rootView?.let { root ->
            if (root.isAttachedToWindow) {
                val maxX = (metrics.widthPixels - targetW).coerceAtLeast(0)
                val maxY = (metrics.heightPixels - root.height - dp(24)).coerceAtLeast(0)
                lp.x = lp.x.coerceIn(0, maxX)
                lp.y = lp.y.coerceIn(dp(20), maxY)
                runCatching { windowManager.updateViewLayout(root, lp) }
                root.requestLayout()
            }
        }
    }

    private fun computeMinWidthPx(): Int {
        val sidePad = dp(12) // content start(8) + end(4)
        // Header min: title(56) + stepper(30+40+30=100) + divider(12) + hide(34) + close(34) + headerPad(8)
        val headerMin = dp(56) + dp(100) + dp(12) + dp(68) + dp(8)
        // Transport min: leftGroup(80) + rw(44) + play(52) + fw(44) + rightGroup(80) + rowPad(16)
        val transportMin = dp(80) + dp(44) + dp(52) + dp(44) + dp(80) + dp(16)
        return maxOf(headerMin, transportMin) + sidePad
    }

    private fun computeBaseWidthPx(): Int {
        val maxScreen = context.resources.displayMetrics.widthPixels - dp(16)
        return dp(340).coerceAtMost(maxScreen).coerceAtLeast(computeMinWidthPx())
    }

    private fun updateSpeedControls(speed: Float, lastCustomSpeed: Float) {
        val canDecrease = speed > 0.51f
        val canIncrease = speed < 1.99f
        speedMinusButton?.isEnabled = canDecrease
        speedMinusButton?.alpha = if (canDecrease) 1.0f else 0.35f
        speedPlusButton?.isEnabled = canIncrease
        speedPlusButton?.alpha = if (canIncrease) 1.0f else 0.35f

        val isDark = currentPrefs.overlayTheme == OverlayTheme.DARK
        val fgPrimary = if (isDark) Color.parseColor("#F4F3EF") else Color.parseColor("#141619")
        val accent = Color.parseColor("#E84A27")
        val neutralRipple = if (isDark) Color.parseColor("#2AFFFFFF") else Color.parseColor("#1A000000")
        val chipBg = if (isDark) Color.parseColor("#1EFFFFFF") else Color.parseColor("#0F141619")
        val chipStroke = if (isDark) Color.parseColor("#24FFFFFF") else Color.parseColor("#18000000")

        val isAtNormal = abs(speed - 1.0f) < 0.04f
        val hasSavedCustom = abs(lastCustomSpeed - 1.0f) >= 0.04f

        normalSpeedToggleButton?.apply {
            when {
                // Currently dipped to 1.0x from a custom speed -> highlight in accent & show speed to jump back to
                isAtNormal && hasSavedCustom -> {
                    text = TimeFormatter.formatSpeed(lastCustomSpeed)
                    isEnabled = true
                    alpha = 1.0f
                    setTextColor(accent)
                    background = RippleDrawable(
                        ColorStateList.valueOf(ColorUtils.setAlphaComponent(accent, 45)),
                        GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(12).toFloat()
                            setColor(ColorUtils.setAlphaComponent(accent, 28))
                            setStroke(dp(1), ColorUtils.setAlphaComponent(accent, 110))
                        },
                        null
                    )
                }
                // Currently on custom speed (e.g. 1.3x) -> offer quick dip to 1.0x
                !isAtNormal -> {
                    text = "1.0×"
                    isEnabled = true
                    alpha = 1.0f
                    setTextColor(fgPrimary)
                    background = RippleDrawable(
                        ColorStateList.valueOf(neutralRipple),
                        GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(12).toFloat()
                            setColor(chipBg)
                            setStroke(dp(1), chipStroke)
                        },
                        null
                    )
                }
                // At 1.0x with no custom speed set yet
                else -> {
                    text = "1.0×"
                    isEnabled = false
                    alpha = 0.42f
                    setTextColor(fgPrimary)
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(12).toFloat()
                        setColor(chipBg)
                        setStroke(dp(1), chipStroke)
                    }
                }
            }
        }
    }

    private fun createSkipControl(iconRes: Int, label: String, onClick: () -> Unit): LinearLayout {
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }

            val icon = ImageView(context).apply {
                setImageResource(iconRes)
                scaleType = ImageView.ScaleType.FIT_CENTER
            }
            val text = TextView(context).apply {
                this.text = label
                typeface = Typeface.MONOSPACE
                gravity = Gravity.CENTER
                includeFontPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            addView(icon)
            addView(text)
        }
    }

    private fun createIconButton(iconRes: Int, contentDesc: String, onClick: (View) -> Unit): ImageButton {
        return ImageButton(context).apply {
            setImageResource(iconRes)
            contentDescription = contentDesc
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            setOnClickListener { onClick(it) }
        }
    }

    private fun circularRipple(color: Int): RippleDrawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(color), null, mask)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachSpeedTouchListener(button: TextView) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var longPressFired = false
        var cancelledByMove = false

        button.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    longPressFired = false
                    cancelledByMove = false
                    view.drawableHotspotChanged(event.x, event.y)
                    view.isPressed = true
                    cancelPendingSpeedReset()
                    val runnable = Runnable {
                        if (!cancelledByMove) {
                            longPressFired = true
                            view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                            onResetSpeed()
                        }
                    }
                    pendingSpeedReset = runnable
                    mainHandler.postDelayed(runnable, currentPrefs.speedLongPressMs.toLong().coerceIn(100L, 1000L))
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!cancelledByMove && (abs(event.x - downX) > touchSlop || abs(event.y - downY) > touchSlop)) {
                        cancelledByMove = true
                        cancelPendingSpeedReset()
                        view.isPressed = false
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    cancelPendingSpeedReset()
                    view.isPressed = false
                    if (!longPressFired && !cancelledByMove) {
                        view.performClick()
                        onCycleSpeed()
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    cancelPendingSpeedReset()
                    view.isPressed = false
                    true
                }
                else -> false
            }
        }
    }

    private fun cancelPendingSpeedReset() {
        pendingSpeedReset?.let { mainHandler.removeCallbacks(it) }
        pendingSpeedReset = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachResizeListener(handle: View, lp: WindowManager.LayoutParams) {
        var startRawX = 0f
        var startWidthPx = 0

        handle.setOnTouchListener { view, event ->
            val root = rootView ?: return@setOnTouchListener false
            val content = contentColumn ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    isResizing = true
                    startRawX = event.rawX
                    startWidthPx = root.width.takeIf { it > 0 } ?: computeBaseWidthPx()
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - startRawX
                    val metrics = context.resources.displayMetrics
                    val minW = computeMinWidthPx()
                    val maxW = (metrics.widthPixels - dp(8)).coerceAtLeast(minW)
                    val targetW = (startWidthPx + dx).roundToInt().coerceIn(minW, maxW)

                    if (targetW != lp.width) {
                        lp.width = targetW
                        lp.height = WindowManager.LayoutParams.WRAP_CONTENT
                        content.layoutParams = FrameLayout.LayoutParams(
                            FrameLayout.LayoutParams.MATCH_PARENT,
                            FrameLayout.LayoutParams.WRAP_CONTENT
                        )
                        transportRow?.layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        )
                        val maxX = (metrics.widthPixels - targetW).coerceAtLeast(0)
                        lp.x = lp.x.coerceIn(0, maxX)
                        runCatching { windowManager.updateViewLayout(root, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    isResizing = false
                    val newWScale = if (lp.width > 0) {
                        val baseW = computeBaseWidthPx().toFloat().coerceAtLeast(1f)
                        ((lp.width / baseW) * 100f).roundToInt() / 100f
                    } else {
                        currentWidthScale
                    }.coerceIn(MIN_WIDTH_SCALE, MAX_WIDTH_SCALE)

                    currentWidthScale = newWScale
                    currentPrefs = currentPrefs.copy(overlayWidthScale = newWScale)
                    applyWindowWidth(newWScale)
                    onWidthScaleChanged(newWScale)
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragListener(target: View, lp: WindowManager.LayoutParams) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        var startX = 0
        var startY = 0
        var touchStartX = 0f
        var touchStartY = 0f
        var dragging = false

        target.setOnTouchListener { _, event ->
            val root = rootView ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = lp.x
                    startY = lp.y
                    touchStartX = event.rawX
                    touchStartY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchStartX).toInt()
                    val dy = (event.rawY - touchStartY).toInt()
                    if (!dragging && (abs(dx) > touchSlop || abs(dy) > touchSlop)) {
                        dragging = true
                    }
                    if (dragging) {
                        val metrics = context.resources.displayMetrics
                        val maxX = (metrics.widthPixels - root.width).coerceAtLeast(0)
                        val maxY = (metrics.heightPixels - root.height - dp(24)).coerceAtLeast(0)
                        lp.x = (startX + dx).coerceIn(0, maxX)
                        lp.y = (startY + dy).coerceIn(dp(20), maxY)
                        runCatching { windowManager.updateViewLayout(root, lp) }
                    }
                    dragging
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) {
                        onPositionChanged(lp.x, lp.y)
                        true
                    } else {
                        false
                    }
                }
                else -> false
            }
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }

    companion object {
        const val MIN_WIDTH_SCALE = 0.85f
        const val MAX_WIDTH_SCALE = 1.85f
    }
}
