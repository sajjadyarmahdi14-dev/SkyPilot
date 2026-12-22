package com.sajjad.skypilot.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import kotlin.math.abs

class DynamicIslandPillView(
    context: Context,
    private val onTapStop: () -> Unit
) : View(context) {

    private var statusText: String = "SkyPilot ready"
    private var stepBadge: String = ""
    private var isActive: Boolean = false
    private var pulsePhase: Float = 0f

    private val density = context.resources.displayMetrics.density

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#E60A0F1A")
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

    fun updateState(text: String, badge: String, active: Boolean) {
        statusText = text.ifBlank { if (active) "Working..." else "SkyPilot" }
        stepBadge = badge
        isActive = active
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val pad = 4f * density
        pillRect.set(pad, pad, width - pad, height - pad)
        val radius = pillRect.height() / 2f

        canvas.drawRoundRect(pillRect, radius, radius, bgPaint)
        borderPaint.alpha = if (isActive) 220 else 110
        canvas.drawRoundRect(pillRect, radius, radius, borderPaint)

        val cy = pillRect.centerY()
        val dotX = pillRect.left + 16f * density
        pulsePhase = (pulsePhase + 0.12f) % 6.283f
        val dotRadius = if (isActive) (4.5f + abs(kotlin.math.sin(pulsePhase)) * 1.8f) * density else 4f * density
        dotPaint.color = if (isActive) Color.parseColor("#FF22D3EE") else Color.parseColor("#FF64748B")
        canvas.drawCircle(dotX, cy, dotRadius, dotPaint)

        var textStartX = dotX + 12f * density
        if (stepBadge.isNotBlank()) {
            canvas.drawText(stepBadge, textStartX, cy + 4f * density, badgePaint)
            textStartX += badgePaint.measureText(stepBadge) + 8f * density
        }

        val rightReserved = if (isActive) 34f * density else 14f * density
        val maxTextWidth = (pillRect.right - rightReserved - textStartX).coerceAtLeast(24f * density)
        val clipped = clipText(statusText, textPaint, maxTextWidth)
        canvas.drawText(clipped, textStartX, cy + 4.5f * density, textPaint)

        if (isActive) {
            val stopX = pillRect.right - 18f * density
            val r = 5f * density
            canvas.drawLine(stopX - r, cy - r, stopX + r, cy + r, stopPaint)
            canvas.drawLine(stopX + r, cy - r, stopX - r, cy + r, stopPaint)
            postInvalidateDelayed(80L)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.action == MotionEvent.ACTION_UP) {
            onTapStop()
            return true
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
    private var animDurationMs = 420L
    private var showGesture = false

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

    private val bezierPath = Path()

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

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!showGesture) return

        val elapsed = System.currentTimeMillis() - animStartMs
        val progress = (elapsed.toFloat() / animDurationMs.toFloat()).coerceIn(0f, 1f)
        val fade = (1f - (progress * 0.85f)).coerceIn(0f, 1f)

        val ctrlX = (startX + targetX) / 2f
        val ctrlY = minOf(startY, targetY) - 60f * density

        bezierPath.reset()
        bezierPath.moveTo(startX, startY)
        bezierPath.quadTo(ctrlX, ctrlY, targetX, targetY)
        trailPaint.alpha = (fade * 190).toInt()
        canvas.drawPath(bezierPath, trailPaint)

        // Quadratic Bezier point at t = progress
        val inv = 1f - progress
        val cx = inv * inv * startX + 2f * inv * progress * ctrlX + progress * progress * targetX
        val cy = inv * inv * startY + 2f * inv * progress * ctrlY + progress * progress * targetY

        val rippleRadius = (12f + progress * 26f) * density
        ringPaint.alpha = (fade * 255).toInt()
        canvas.drawCircle(targetX, targetY, rippleRadius, ringPaint)

        corePaint.alpha = (fade * 255).toInt()
        canvas.drawCircle(cx, cy, 8f * density, corePaint)

        if (progress < 1f) {
            postInvalidateOnAnimation()
        } else {
            showGesture = false
        }
    }
}

class FloatingHudController(
    context: Context,
    private val onTapStop: () -> Unit
) {
    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager

    private var pillView: DynamicIslandPillView? = null
    private var cursorView: GhostCursorView? = null

    private fun overlayWindowType(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
    }

    fun canDraw(): Boolean = Settings.canDrawOverlays(appContext)

    fun showPill(text: String, badge: String, active: Boolean) {
        if (!canDraw()) return
        mainHandler.post {
            val existing = pillView
            if (existing == null) {
                val density = appContext.resources.displayMetrics.density
                val view = DynamicIslandPillView(appContext, onTapStop)
                val params = WindowManager.LayoutParams(
                    (280 * density).toInt(),
                    (40 * density).toInt(),
                    overlayWindowType(),
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = (36 * density).toInt()
                }
                try {
                    windowManager.addView(view, params)
                    pillView = view
                    view.updateState(text, badge, active)
                } catch (_: Exception) {
                    pillView = null
                }
            } else {
                existing.updateState(text, badge, active)
            }
        }
    }

    fun hidePill() {
        mainHandler.post {
            pillView?.let { view ->
                try {
                    windowManager.removeView(view)
                } catch (_: Exception) {
                }
            }
            pillView = null
        }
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

    fun release() {
        mainHandler.post {
            pillView?.let {
                try {
                    windowManager.removeView(it)
                } catch (_: Exception) {
                }
            }
            pillView = null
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
