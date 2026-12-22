package com.sajjad.skypilot.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.view.HapticFeedbackConstants
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.sin

class DynamicIslandPillView(
    context: Context,
    private val onTapStop: () -> Unit,
    private val onTapSpeak: () -> Unit,
    private val onTapDismiss: () -> Unit,
    private val onDragMove: (Int, Int) -> Unit
) : View(context) {
    private var downRawX = 0f
    private var downRawY = 0f
    private var moved = false
    private var isDoneState = false

    private var statusText: String = "Jarvis ready"
    private var stepBadge: String = ""
    private var activeAgentsCount: Int = 0
    private var isActive: Boolean = false
    private var pulsePhase: Float = 0f

    private val density = context.resources.displayMetrics.density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#EA0A0F1A")
        style = Paint.Style.FILL
    }

    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF22D3EE")
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        strokeCap = Paint.Cap.ROUND
    }

    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF22D3EE")
        style = Paint.Style.FILL
    }

    private val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF22D3EE")
        textSize = 11f * density
        isFakeBoldText = true
    }

    private val countBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF0E7490")
        style = Paint.Style.FILL
    }

    private val countTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFFFFFFF")
        textSize = 10f * density
        isFakeBoldText = true
        textAlign = Paint.Align.CENTER
    }

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFF1F5F9")
        textSize = 12.5f * density
    }

    private val stopPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFEF4444")
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        strokeCap = Paint.Cap.ROUND
    }

    private val pillRect = RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = true
    }

    fun updateState(text: String, badge: String, active: Boolean, agentCount: Int = 0) {
        statusText = text.ifBlank { if (active) "Working..." else "Tap pill to speak" }
        stepBadge = badge
        isDoneState = !active && (badge == "✓" || badge.equals("DONE", ignoreCase = true))
        activeAgentsCount = agentCount.coerceAtLeast(0)
        isActive = active
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = 4f * density
        pillRect.set(pad, pad, width - pad, height - pad)
        val radius = pillRect.height() / 2f

        canvas.drawRoundRect(pillRect, radius, radius, bgPaint)
        borderPaint.alpha = if (isActive) 225 else 110
        canvas.drawRoundRect(pillRect, radius, radius, borderPaint)

        val cy = pillRect.centerY()
        val dotX = pillRect.left + 16f * density
        pulsePhase = (pulsePhase + 0.14f) % 6.283f
        val dotRadius = if (isActive) (4.5f + abs(sin(pulsePhase)) * 1.8f) * density else 4f * density
        dotPaint.color = when {
            isDoneState -> Color.parseColor("#FF34D399")
            isActive -> Color.parseColor("#FF22D3EE")
            else -> Color.parseColor("#FF64748B")
        }
        canvas.drawCircle(dotX, cy, dotRadius, dotPaint)

        var textStartX = dotX + 12f * density
        if (stepBadge.isNotBlank()) {
            canvas.drawText(stepBadge, textStartX, cy + 4f * density, badgePaint)
            textStartX += badgePaint.measureText(stepBadge) + 8f * density
        }

        val countBadgeSpace = if (activeAgentsCount > 0) 24f * density else 0f
        val rightReserved = (if (isActive) 34f * density else 14f * density) + countBadgeSpace
        val maxTextWidth = (pillRect.right - rightReserved - textStartX).coerceAtLeast(24f * density)
        val clipped = clipText(statusText, textPaint, maxTextWidth)
        canvas.drawText(clipped, textStartX, cy + 4.5f * density, textPaint)

        if (activeAgentsCount > 0) {
            val badgeX = pillRect.right - (if (isActive) 44f else 22f) * density
            canvas.drawCircle(badgeX, cy, 9f * density, countBgPaint)
            canvas.drawText("$activeAgentsCount", badgeX, cy + 3.5f * density, countTextPaint)
        }

        if (isActive) {
            val stopX = pillRect.right - 18f * density
            val r = 5f * density
            canvas.drawLine(stopX - r, cy - r, stopX + r, cy + r, stopPaint)
            canvas.drawLine(stopX + r, cy - r, stopX - r, cy + r, stopPaint)
            postInvalidateDelayed(80L)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                moved = false
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - downRawX).toInt()
                val dy = (event.rawY - downRawY).toInt()
                if (abs(dx) > 6 || abs(dy) > 6) {
                    moved = true
                    onDragMove(dx, dy)
                    downRawX = event.rawX
                    downRawY = event.rawY
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (!moved) {
                    when {
                        isActive -> onTapStop()
                        isDoneState -> onTapDismiss()
                        else -> onTapSpeak()
                    }
                }
                return true
            }
        }
        return true
    }

    private fun clipText(text: String, paint: Paint, maxWidth: Float): String {
        if (paint.measureText(text) <= maxWidth) return text
        val ellipsis = "..."
        val target = (maxWidth - paint.measureText(ellipsis)).coerceAtLeast(0f)
        var end = text.length
        while (end > 0 && paint.measureText(text, 0, end) > target) {
            end--
        }
        return text.substring(0, end) + ellipsis
    }
}

class GhostCursorView(context: Context) : View(context) {

    private val density = context.resources.displayMetrics.density

    private var startX = 0f
    private var startY = 0f
    private var targetX = 0f
    private var targetY = 0f
    private var animStartMs = 0L
    private var animDurationMs = 460L
    private var showGesture = false

    private var highlightBox: RectF? = null
    private var highlightLabel: String = ""
    private var highlightStepText: String = ""
    private var highlightUntilMs: Long = 0L

    private val trailPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#AA22D3EE")
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
    }

    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF22D3EE")
        style = Paint.Style.STROKE
        strokeWidth = 3f * density
        strokeCap = Paint.Cap.ROUND
    }

    private val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF67E8F9")
        style = Paint.Style.FILL
    }

    private val cueBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E60A0F1A")
        style = Paint.Style.FILL
    }

    private val cueTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF67E8F9")
        textSize = 13f * density
        isFakeBoldText = true
    }

    private val cueStepPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFF1F5F9")
        textSize = 11f * density
    }

    private val bezierPath = Path()
    private val cueRect = RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    fun showTap(x: Float, y: Float) {
        val sx = if (targetX > 0f) targetX else x
        val sy = if (targetY > 0f) targetY else y + 180f * density
        startX = sx
        startY = sy
        targetX = x
        targetY = y
        animStartMs = System.currentTimeMillis()
        animDurationMs = 480L
        showGesture = true
        invalidate()
    }

    fun showSwipe(x1: Float, y1: Float, x2: Float, y2: Float) {
        startX = x1
        startY = y1
        targetX = x2
        targetY = y2
        animStartMs = System.currentTimeMillis()
        animDurationMs = 540L
        showGesture = true
        invalidate()
    }


    fun showFloatingBubble() {
        if (!canDraw()) return
        mainHandler.post {
            if (bubbleView != null) return@post
            val density = appContext.resources.displayMetrics.density
            val screenW = appContext.resources.displayMetrics.widthPixels
            val sizePx = (52 * density).toInt()
            val marginPx = (10 * density).toInt()
            bubbleOnLeftEdge = false
            val params = WindowManager.LayoutParams(
                sizePx,
                sizePx,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = screenW - sizePx - marginPx
                y = (appContext.resources.displayMetrics.heightPixels * 0.44f).toInt()
            }
            val view = FloatingMicBubbleView(
                context = appContext,
                onTap = {
                    hideCommandBarInternal()
                    onTapSpeak()
                },
                onLongPress = { showCommandBar() },
                onDragMove = { dx, dy ->
                    bubbleParams?.let { p ->
                        p.x = (p.x + dx).coerceIn(0, (screenW - sizePx).coerceAtLeast(0))
                        p.y = (p.y + dy).coerceIn(0, (appContext.resources.displayMetrics.heightPixels - sizePx).coerceAtLeast(0))
                        try {
                            windowManager.updateViewLayout(bubbleView, p)
                        } catch (_: Exception) {
                        }
                    }
                },
                onDragEnd = {
                    bubbleParams?.let { p ->
                        val midX = p.x + sizePx / 2
                        bubbleOnLeftEdge = midX < screenW / 2
                        p.x = if (bubbleOnLeftEdge) marginPx else screenW - sizePx - marginPx
                        try {
                            windowManager.updateViewLayout(bubbleView, p)
                        } catch (_: Exception) {
                        }
                    }
                }
            )
            try {
                windowManager.addView(view, params)
                bubbleView = view
                bubbleParams = params
            } catch (_: Exception) {
                bubbleView = null
                bubbleParams = null
            }
        }
    }

    fun showCommandBar() {
        if (!canDraw()) return
        mainHandler.post {
            hideCommandBarInternal()
            val density = appContext.resources.displayMetrics.density
            val bg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 22f * density
                setColor(Color.parseColor("#F00B1221"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#FF22D3EE"))
            }
            val row = LinearLayout(appContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = bg
                setPadding((12 * density).toInt(), (8 * density).toInt(), (10 * density).toInt(), (8 * density).toInt())
            }
            val input = EditText(appContext).apply {
                hint = "Ask Jarvis..."
                setHintTextColor(Color.parseColor("#FF64748B"))
                setTextColor(Color.parseColor("#FFF1F5F9"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                background = null
                isSingleLine = true
                imeOptions = EditorInfo.IME_ACTION_SEND
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val submit = {
                val cmd = input.text?.toString()?.trim().orEmpty()
                if (cmd.isNotEmpty()) {
                    hideCommandBarInternal()
                    onSubmitCommand(cmd)
                }
            }
            input.setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                    submit()
                    true
                } else false
            }
            val sendBtn = buildChipButton("Go") { submit() }
            val micBtn = buildChipButton("Mic") {
                hideCommandBarInternal()
                onTapSpeak()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = (6 * density).toInt() }
            }
            val closeBtn = TextView(appContext).apply {
                text = "×"
                setTextColor(Color.parseColor("#FF94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                setPadding((8 * density).toInt(), 0, (4 * density).toInt(), 0)
                setOnClickListener { hideCommandBarInternal() }
            }

            row.addView(input)
            row.addView(sendBtn)
            row.addView(micBtn)
            row.addView(closeBtn)

            val widthPx = (appContext.resources.displayMetrics.widthPixels - (28 * density).toInt())
                .coerceAtMost((360 * density).toInt())
            val params = WindowManager.LayoutParams(
                widthPx,
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = (88 * density).toInt()
                softInputMode = WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
            }
            try {
                windowManager.addView(row, params)
                commandBarView = row
                input.requestFocus()
            } catch (_: Exception) {
                commandBarView = null
            }
        }
    }

    fun hideCommandBar() {
        mainHandler.post { hideCommandBarInternal() }
    }

    private fun hideCommandBarInternal() {
        commandBarView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        commandBarView = null
    }

    fun hideFloatingBubble() {
        mainHandler.post { hideBubbleInternal() }
    }

    fun setBubbleListening(listening: Boolean) {
        mainHandler.post { bubbleView?.setListening(listening) }
    }

    private fun hideBubbleInternal() {
        bubbleView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        bubbleView = null
        bubbleParams = null
    }

    fun showHighlightRing(box: RectF, label: String, durationMs: Long = 3500L) {
        highlightBox = RectF(box)
        highlightLabel = label.trim()
        highlightStepText = ""
        highlightUntilMs = System.currentTimeMillis() + durationMs
        invalidate()
    }

    fun showCoachingCue(step: Int, total: Int, label: String, box: RectF, durationMs: Long = 4500L) {
        highlightBox = RectF(box)
        highlightLabel = label.trim().ifBlank { "TAP HERE" }
        highlightStepText = if (total > 0) "STEP $step/$total" else ""
        highlightUntilMs = System.currentTimeMillis() + durationMs
        invalidate()
    }

    fun clearHighlight() {
        highlightBox = null
        highlightLabel = ""
        highlightStepText = ""
        highlightUntilMs = 0L
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.currentTimeMillis()
        var keepAnimating = false

        // 1) Holographic Highlight Ring / Live Coaching Cue
        val box = highlightBox
        if (box != null && now < highlightUntilMs) {
            val pulse = (sin(now / 180.0).toFloat() + 1f) * 0.5f
            val pad = (6f + pulse * 6f) * density
            val expanded = RectF(box.left - pad, box.top - pad, box.right + pad, box.bottom + pad)
            ringPaint.alpha = (180 + pulse * 75).toInt()
            ringPaint.strokeWidth = (3f + pulse * 1.5f) * density
            canvas.drawRoundRect(expanded, 16f * density, 16f * density, ringPaint)

            if (highlightLabel.isNotBlank() || highlightStepText.isNotBlank()) {
                val mainText = highlightLabel.ifBlank { highlightStepText }
                val subText = if (highlightLabel.isNotBlank()) highlightStepText else ""
                val textW = maxOf(
                    cueTextPaint.measureText(mainText),
                    if (subText.isNotBlank()) cueStepPaint.measureText(subText) else 0f
                )
                val pillW = textW + 24f * density
                val pillH = (if (subText.isNotBlank()) 42f else 28f) * density
                val pillLeft = (box.centerX() - pillW / 2f).coerceIn(12f * density, (width - pillW - 12f * density).coerceAtLeast(12f * density))
                val pillTop = if (box.top - pillH - 18f * density > 40f * density) {
                    box.top - pillH - 18f * density
                } else {
                    box.bottom + 18f * density
                }
                cueRect.set(pillLeft, pillTop, pillLeft + pillW, pillTop + pillH)
                canvas.drawRoundRect(cueRect, 12f * density, 12f * density, cueBgPaint)
                ringPaint.strokeWidth = 1.5f * density
                canvas.drawRoundRect(cueRect, 12f * density, 12f * density, ringPaint)

                if (subText.isNotBlank()) {
                    canvas.drawText(subText, pillLeft + 12f * density, pillTop + 15f * density, cueStepPaint)
                    canvas.drawText(mainText, pillLeft + 12f * density, pillTop + 32f * density, cueTextPaint)
                } else {
                    canvas.drawText(mainText, pillLeft + 12f * density, pillTop + 19f * density, cueTextPaint)
                }
            }
            keepAnimating = true
        } else if (box != null) {
            highlightBox = null
        }

        // 2) Bezier Ghost Cursor flight
        if (showGesture) {
            val elapsed = now - animStartMs
            val progress = (elapsed.toFloat() / animDurationMs.toFloat()).coerceIn(0f, 1f)
            val fade = (1f - (progress * 0.85f)).coerceIn(0f, 1f)

            val ctrlX = (startX + targetX) / 2f
            val ctrlY = minOf(startY, targetY) - 60f * density

            bezierPath.reset()
            bezierPath.moveTo(startX, startY)
            bezierPath.quadTo(ctrlX, ctrlY, targetX, targetY)
            trailPaint.alpha = (fade * 190).toInt()
            canvas.drawPath(bezierPath, trailPaint)

            val inv = 1f - progress
            val cx = inv * inv * startX + 2f * inv * progress * ctrlX + progress * progress * targetX
            val cy = inv * inv * startY + 2f * inv * progress * ctrlY + progress * progress * targetY

            val rippleRadius = (12f + progress * 26f) * density
            ringPaint.strokeWidth = 3f * density
            ringPaint.alpha = (fade * 255).toInt()
            canvas.drawCircle(targetX, targetY, rippleRadius, ringPaint)

            corePaint.alpha = (fade * 255).toInt()
            canvas.drawCircle(cx, cy, 8f * density, corePaint)

            if (progress < 1f) {
                keepAnimating = true
            } else {
                showGesture = false
            }
        }

        if (keepAnimating) {
            postInvalidateOnAnimation()
        }
    }
}


class FloatingMicBubbleView(
    context: Context,
    private val onTap: () -> Unit,
    private val onLongPress: () -> Unit,
    private val onDragMove: (Int, Int) -> Unit,
    private val onDragEnd: () -> Unit
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val uiHandler = Handler(Looper.getMainLooper())
    private var isListening = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var moved = false
    private var longPressFired = false
    private var pulsePhase = 0f

    private val longPressRunnable = Runnable {
        if (!moved) {
            longPressFired = true
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            onLongPress()
        }
    }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E60A0F1A")
        style = Paint.Style.FILL
    }
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF22D3EE")
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val micPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FFF1F5F9")
        style = Paint.Style.STROKE
        strokeWidth = 2.4f * density
        strokeCap = Paint.Cap.ROUND
    }
    private val fillMicPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#FF22D3EE")
        style = Paint.Style.FILL
    }
    private val micRect = RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        isClickable = true
    }

    fun setListening(active: Boolean) {
        isListening = active
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val cx = width / 2f
        val cy = height / 2f
        val baseR = minOf(width, height) / 2f - 4f * density

        canvas.drawCircle(cx, cy, baseR, bgPaint)
        pulsePhase = (pulsePhase + 0.16f) % 6.283f
        ringPaint.color = if (isListening) Color.parseColor("#FFEF4444") else Color.parseColor("#FF22D3EE")
        val ringR = if (isListening) baseR - (1f + abs(sin(pulsePhase)) * 2.5f) * density else baseR
        canvas.drawCircle(cx, cy, ringR, ringPaint)

        // Minimal crisp mic icon using Paint.Cap.ROUND only
        val bodyW = 6f * density
        val bodyH = 11f * density
        micRect.set(cx - bodyW / 2f, cy - bodyH * 0.72f, cx + bodyW / 2f, cy + bodyH * 0.28f)
        fillMicPaint.color = if (isListening) Color.parseColor("#FFEF4444") else Color.parseColor("#FF22D3EE")
        canvas.drawRoundRect(micRect, bodyW / 2f, bodyW / 2f, fillMicPaint)
        canvas.drawArc(
            cx - 6.5f * density, cy - 3f * density,
            cx + 6.5f * density, cy + 7.5f * density,
            0f, 180f, false, micPaint
        )
        canvas.drawLine(cx, cy + 7.5f * density, cx, cy + 11.5f * density, micPaint)
        canvas.drawLine(cx - 4.5f * density, cy + 11.5f * density, cx + 4.5f * density, cy + 11.5f * density, micPaint)

        if (isListening) {
            postInvalidateDelayed(80L)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.action) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                moved = false
                longPressFired = false
                uiHandler.postDelayed(longPressRunnable, 480L)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = (event.rawX - downRawX).toInt()
                val dy = (event.rawY - downRawY).toInt()
                if (abs(dx) > 8 || abs(dy) > 8) {
                    moved = true
                    uiHandler.removeCallbacks(longPressRunnable)
                    onDragMove(dx, dy)
                    downRawX = event.rawX
                    downRawY = event.rawY
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                uiHandler.removeCallbacks(longPressRunnable)
                if (moved) {
                    onDragEnd()
                } else if (!longPressFired) {
                    performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onTap()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                uiHandler.removeCallbacks(longPressRunnable)
                if (moved) onDragEnd()
                return true
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        uiHandler.removeCallbacks(longPressRunnable)
        super.onDetachedFromWindow()
    }
}

class FloatingHudController(
    context: Context,
    private val onTapStop: () -> Unit,
    private val onTapSpeak: () -> Unit = {},
    private val onFollowUp: (String) -> Unit = {},
    private val onSubmitCommand: (String) -> Unit = {}
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var pillView: DynamicIslandPillView? = null
    private var pillParams: WindowManager.LayoutParams? = null
    private var cursorView: GhostCursorView? = null
    private var spotlightView: View? = null
    private var bubbleView: FloatingMicBubbleView? = null
    private var bubbleParams: WindowManager.LayoutParams? = null
    private var commandBarView: View? = null
    private var bubbleOnLeftEdge: Boolean = false
    @Volatile
    private var appInForeground: Boolean = false

    private val autoDismissRunnable = Runnable {
        pillView?.animate()?.alpha(0f)?.setDuration(260L)?.withEndAction {
            hidePillInternal()
        }?.start() ?: hidePillInternal()
    }

    private val autoDismissSpotlightRunnable = Runnable {
        spotlightView?.animate()?.alpha(0f)?.setDuration(260L)?.withEndAction {
            hideSpotlightInternal()
        }?.start() ?: hideSpotlightInternal()
    }

    fun setAppInForeground(inForeground: Boolean) {
        appInForeground = inForeground
        if (inForeground) {
            hidePill()
        }
    }

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    fun canDraw(): Boolean = Settings.canDrawOverlays(appContext)

    fun showPill(
        text: String,
        badge: String,
        active: Boolean,
        agentCount: Int = 0,
        autoDismissMs: Long = 0L
    ) {
        if (!canDraw()) return
        mainHandler.post {
            mainHandler.removeCallbacks(autoDismissRunnable)
            // Never overlap Jarvis's own Home header/Spotlight buttons when in foreground.
            if (appInForeground) {
                hidePillInternal()
                return@post
            }
            val existing = pillView
            if (existing == null) {
                val density = appContext.resources.displayMetrics.density
                val params = WindowManager.LayoutParams(
                    (296 * density).toInt(),
                    (42 * density).toInt(),
                    overlayWindowType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = (52 * density).toInt()
                }
                val view = DynamicIslandPillView(
                    context = appContext,
                    onTapStop = onTapStop,
                    onTapSpeak = onTapSpeak,
                    onTapDismiss = { hidePill() },
                    onDragMove = { dx, dy ->
                        pillParams?.let { p ->
                            p.x += dx
                            p.y = (p.y + dy).coerceAtLeast((24 * density).toInt())
                            try {
                                windowManager.updateViewLayout(pillView, p)
                            } catch (_: Exception) {
                            }
                        }
                    }
                )
                try {
                    windowManager.addView(view, params)
                    pillView = view
                    pillParams = params
                    view.alpha = 1f
                    view.updateState(text, badge, active, agentCount)
                } catch (_: Exception) {
                    pillView = null
                    pillParams = null
                }
            } else {
                existing.alpha = 1f
                existing.updateState(text, badge, active, agentCount)
            }
            if (autoDismissMs > 0L) {
                mainHandler.postDelayed(autoDismissRunnable, autoDismissMs)
            }
        }
    }

    fun hidePill() {
        mainHandler.post {
            mainHandler.removeCallbacks(autoDismissRunnable)
            hidePillInternal()
        }
    }

    private fun hidePillInternal() {
        pillView?.let { view ->
            try {
                windowManager.removeView(view)
            } catch (_: Exception) {
            }
        }
        pillView = null
        pillParams = null
    }

    private fun ensureCursorAttached(): GhostCursorView? {
        if (!canDraw()) return null
        val existing = cursorView
        if (existing != null) return existing
        val view = GhostCursorView(appContext)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayWindowType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )
        return try {
            windowManager.addView(view, params)
            cursorView = view
            view
        } catch (_: Exception) {
            null
        }
    }

    fun animateTap(x: Float, y: Float) {
        if (!canDraw()) return
        mainHandler.post {
            ensureCursorAttached()?.showTap(x, y)
        }
    }

    fun animateSwipe(x1: Float, y1: Float, x2: Float, y2: Float) {
        if (!canDraw()) return
        mainHandler.post {
            ensureCursorAttached()?.showSwipe(x1, y1, x2, y2)
        }
    }


    fun showFloatingBubble() {
        if (!canDraw()) return
        mainHandler.post {
            if (bubbleView != null) return@post
            val density = appContext.resources.displayMetrics.density
            val sizePx = (52 * density).toInt()
            val params = WindowManager.LayoutParams(
                sizePx,
                sizePx,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                x = (12 * density).toInt()
                y = 0
            }
            val view = FloatingMicBubbleView(
                context = appContext,
                onTap = onTapSpeak,
                onDragMove = { dx, dy ->
                    bubbleParams?.let { p ->
                        p.x -= dx
                        p.y += dy
                        try {
                            windowManager.updateViewLayout(bubbleView, p)
                        } catch (_: Exception) {
                        }
                    }
                }
            )
            try {
                windowManager.addView(view, params)
                bubbleView = view
                bubbleParams = params
            } catch (_: Exception) {
                bubbleView = null
                bubbleParams = null
            }
        }
    }

    fun hideFloatingBubble() {
        mainHandler.post { hideBubbleInternal() }
    }

    fun setBubbleListening(listening: Boolean) {
        mainHandler.post { bubbleView?.setListening(listening) }
    }

    private fun hideBubbleInternal() {
        bubbleView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        bubbleView = null
        bubbleParams = null
    }

    fun showHighlightRing(box: RectF, label: String) {
        if (!canDraw()) return
        mainHandler.post {
            ensureCursorAttached()?.showHighlightRing(box, label)
        }
    }

    fun showCoachingCue(step: Int, total: Int, label: String, box: RectF) {
        if (!canDraw()) return
        mainHandler.post {
            ensureCursorAttached()?.showCoachingCue(step, total, label, box)
        }
    }

    fun clearHighlight() {
        mainHandler.post {
            cursorView?.clearHighlight()
        }
    }

    /**
     * Dark glassmorphic floating Spotlight Answer Card shown over any app.
     */
    fun showSpotlightAnswer(question: String, answer: String, autoDismissMs: Long = 6000L) {
        if (!canDraw()) return
        val cleanAnswer = answer.trim()
        if (cleanAnswer.isEmpty() || cleanAnswer.equals("null", ignoreCase = true)) return
        mainHandler.post {
            mainHandler.removeCallbacks(autoDismissSpotlightRunnable)
            hideSpotlightInternal()
            val density = appContext.resources.displayMetrics.density
            fun dp(v: Int): Int = (v * density).toInt()

            val cardBg = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * density
                setColor(Color.parseColor("#F00A0F1A"))
                setStroke(dp(1), Color.parseColor("#CC22D3EE"))
            }

            val root = LinearLayout(appContext).apply {
                orientation = LinearLayout.VERTICAL
                background = cardBg
                setPadding(dp(16), dp(14), dp(16), dp(12))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }

            // Header row: question echo + close button
            val header = LinearLayout(appContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            val qView = TextView(appContext).apply {
                text = question.ifBlank { "Jarvis" }
                setTextColor(Color.parseColor("#FF22D3EE"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val closeBtn = TextView(appContext).apply {
                text = "×"
                setTextColor(Color.parseColor("#FF94A3B8"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
                setPadding(dp(10), 0, dp(2), 0)
                setOnClickListener { hideSpotlight() }
            }
            header.addView(qView)
            header.addView(closeBtn)
            root.addView(header)

            // Scrollable RTL-aware answer body
            val scroll = ScrollView(appContext).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(6)
                    bottomMargin = dp(10)
                }
            }
            val bodyText = TextView(appContext).apply {
                text = answer.ifBlank { "Done." }
                setTextColor(Color.parseColor("#FFF1F5F9"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                textDirection = View.TEXT_DIRECTION_ANY_RTL
                maxLines = 10
            }
            scroll.addView(bodyText)
            root.addView(scroll)

            // Action row: Copy + Follow-Up
            val actions = LinearLayout(appContext).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.END
            }
            val copyBtn = buildChipButton("Copy") {
                try {
                    val cb = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cb.setPrimaryClip(ClipData.newPlainText("Jarvis Answer", answer))
                    Toast.makeText(appContext, "Copied", Toast.LENGTH_SHORT).show()
                } catch (_: Exception) {
                }
            }
            val followBtn = buildChipButton("Follow-Up") {
                hideSpotlight()
                onFollowUp(question)
            }
            actions.addView(copyBtn)
            val spacer = View(appContext).apply {
                layoutParams = LinearLayout.LayoutParams(dp(8), 1)
            }
            actions.addView(spacer)
            actions.addView(followBtn)
            root.addView(actions)

            val params = WindowManager.LayoutParams(
                (320 * density).toInt(),
                WindowManager.LayoutParams.WRAP_CONTENT,
                overlayWindowType(),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                y = dp(92)
            }

            try {
                windowManager.addView(root, params)
                spotlightView = root
                if (autoDismissMs > 0L) {
                    mainHandler.postDelayed(autoDismissSpotlightRunnable, autoDismissMs)
                }
            } catch (_: Exception) {
                spotlightView = null
            }
        }
    }

    private fun buildChipButton(label: String, onClick: () -> Unit): TextView {
        val density = appContext.resources.displayMetrics.density
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 999f * density
            setColor(Color.parseColor("#FF1A2333"))
            setStroke((1f * density).toInt(), Color.parseColor("#FF22D3EE"))
        }
        return TextView(appContext).apply {
            text = label
            background = bg
            setTextColor(Color.parseColor("#FF22D3EE"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding((14 * density).toInt(), (6 * density).toInt(), (14 * density).toInt(), (6 * density).toInt())
            setOnClickListener { onClick() }
        }
    }

    fun hideSpotlight() {
        mainHandler.post {
            mainHandler.removeCallbacks(autoDismissSpotlightRunnable)
            hideSpotlightInternal()
        }
    }

    private fun hideSpotlightInternal() {
        spotlightView?.let {
            try {
                windowManager.removeView(it)
            } catch (_: Exception) {
            }
        }
        spotlightView = null
    }

    fun release() {
        mainHandler.post {
            mainHandler.removeCallbacks(autoDismissRunnable)
            mainHandler.removeCallbacks(autoDismissSpotlightRunnable)
            hideCommandBarInternal()
            hideSpotlightInternal()
            hidePillInternal()
            hideBubbleInternal()
            cursorView?.let {
                try {
                    windowManager.removeView(it)
                } catch (_: Exception) {
                }
            }
            cursorView = null
        }
    }
}
