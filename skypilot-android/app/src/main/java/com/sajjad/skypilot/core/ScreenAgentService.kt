package com.sajjad.skypilot.core

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

data class ScreenNodeSnapshot(
    val text: String,
    val contentDesc: String,
    val className: String,
    val x: Int,
    val y: Int,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val clickable: Boolean,
    val scrollable: Boolean,
    val editable: Boolean
)

class ScreenAgentService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screen state is read on-demand when AgentLoop asks.
    }

    override fun onInterrupt() {
        // No continuous stream to stop.
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance === this) {
            instance = null
        }
    }

    fun screenCenter(): Pair<Float, Float> {
        val m = resources.displayMetrics
        return Pair(m.widthPixels * 0.5f, m.heightPixels * 0.5f)
    }

    fun captureScreenJson(maxNodes: Int = 90): String {
        val metrics = resources.displayMetrics
        val width = metrics.widthPixels
        val height = metrics.heightPixels

        val root = rootInActiveWindow
        val pkg = root?.packageName?.toString().orEmpty()
        val appLabel = resolveAppLabel(pkg)

        val nodes = mutableListOf<ScreenNodeSnapshot>()
        if (root != null) {
            collectNodes(root, nodes, maxNodes)
        }

        val nodesArray = JSONArray()
        for (n in nodes) {
            nodesArray.put(JSONObject().apply {
                if (n.text.isNotBlank()) put("text", SafetyGuard.redact(n.text))
                if (n.contentDesc.isNotBlank()) put("desc", SafetyGuard.redact(n.contentDesc))
                put("cls", n.className.substringAfterLast('.'))
                put("x", n.x)
                put("y", n.y)
                put("bounds", "[${n.left},${n.top},${n.right},${n.bottom}]")
                if (n.clickable) put("click", true)
                if (n.scrollable) put("scroll", true)
                if (n.editable) put("edit", true)
            })
        }

        return JSONObject().apply {
            put("pkg", pkg)
            put("app", appLabel)
            put("width", width)
            put("height", height)
            put("nodes", nodesArray)
        }.toString()
    }

    /**
     * Captures a live JPEG screenshot (max width 720px, quality 65%) ONLY when the
     * Accessibility tree is sparse (< 6 labeled nodes) or the user asks a visual question.
     * Requires Android 11+ (API 30+) and `android:canTakeScreenshot="true"`.
     */
    suspend fun captureScreenBase64IfSparse(
        screenJson: String,
        userGoal: String,
        maxWidth: Int = 720,
        jpegQuality: Int = 65
    ): String? {
        if (!shouldAttachScreenshot(screenJson, userGoal)) return null
        return captureScreenBase64(maxWidth = maxWidth, jpegQuality = jpegQuality)
    }

    suspend fun captureScreenBase64(maxWidth: Int = 720, jpegQuality: Int = 65): String? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        return suspendCancellableCoroutine { cont ->
            try {
                takeScreenshot(
                    Display.DEFAULT_DISPLAY,
                    mainExecutor,
                    object : TakeScreenshotCallback {
                        override fun onSuccess(result: ScreenshotResult) {
                            var hwBitmap: Bitmap? = null
                            var softBitmap: Bitmap? = null
                            var scaledBitmap: Bitmap? = null
                            try {
                                val buffer = result.hardwareBuffer
                                val colorSpace = result.colorSpace
                                hwBitmap = Bitmap.wrapHardwareBuffer(buffer, colorSpace)
                                buffer.close()
                                if (hwBitmap == null) {
                                    if (cont.isActive) cont.resume(null)
                                    return
                                }
                                softBitmap = hwBitmap.copy(Bitmap.Config.ARGB_8888, false)
                                val target = if (softBitmap.width > maxWidth && maxWidth > 0) {
                                    val ratio = maxWidth.toFloat() / softBitmap.width.toFloat()
                                    val newHeight = (softBitmap.height * ratio).toInt().coerceAtLeast(1)
                                    scaledBitmap = Bitmap.createScaledBitmap(softBitmap, maxWidth, newHeight, true)
                                    scaledBitmap
                                } else {
                                    softBitmap
                                }
                                val baos = ByteArrayOutputStream()
                                target.compress(Bitmap.CompressFormat.JPEG, jpegQuality.coerceIn(35, 90), baos)
                                val encoded = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                                if (cont.isActive) cont.resume(encoded)
                            } catch (_: Exception) {
                                if (cont.isActive) cont.resume(null)
                            } finally {
                                if (scaledBitmap != null && scaledBitmap !== softBitmap) scaledBitmap.recycle()
                                softBitmap?.recycle()
                                hwBitmap?.recycle()
                            }
                        }

                        override fun onFailure(errorCode: Int) {
                            if (cont.isActive) cont.resume(null)
                        }
                    }
                )
            } catch (_: Exception) {
                if (cont.isActive) cont.resume(null)
            }
        }
    }

    private fun resolveAppLabel(pkg: String): String {
        if (pkg.isBlank()) return ""
        return try {
            val pm = packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(pkg, PackageManager.ApplicationInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(pkg, 0)
            }
            pm.getApplicationLabel(info).toString()
        } catch (_: Exception) {
            pkg.substringAfterLast('.')
        }
    }

    private fun collectNodes(
        node: AccessibilityNodeInfo?,
        out: MutableList<ScreenNodeSnapshot>,
        maxNodes: Int
    ) {
        if (node == null || out.size >= maxNodes) return

        val rect = Rect()
        node.getBoundsInScreen(rect)
        val text = node.text?.toString()?.trim().orEmpty()
        val desc = node.contentDescription?.toString()?.trim().orEmpty()
        val visible = node.isVisibleToUser && rect.width() > 0 && rect.height() > 0
        val interactive = node.isClickable || node.isScrollable || node.isEditable

        if (visible && (text.isNotEmpty() || desc.isNotEmpty() || interactive)) {
            out.add(
                ScreenNodeSnapshot(
                    text = text.take(80),
                    contentDesc = desc.take(80),
                    className = node.className?.toString().orEmpty(),
                    x = rect.centerX(),
                    y = rect.centerY(),
                    left = rect.left,
                    top = rect.top,
                    right = rect.right,
                    bottom = rect.bottom,
                    clickable = node.isClickable,
                    scrollable = node.isScrollable,
                    editable = node.isEditable
                )
            )
        }

        for (i in 0 until node.childCount) {
            if (out.size >= maxNodes) break
            collectNodes(node.getChild(i), out, maxNodes)
        }
    }

    fun findNodeBoundsByLabel(label: String): RectF? {
        val target = label.trim()
        if (target.isEmpty()) return null
        val root = rootInActiveWindow ?: return null
        val nodes = mutableListOf<ScreenNodeSnapshot>()
        collectNodes(root, nodes, 120)
        val lower = target.lowercase()
        val match = nodes.firstOrNull {
            it.text.equals(target, ignoreCase = true) || it.contentDesc.equals(target, ignoreCase = true)
        } ?: nodes.firstOrNull {
            it.text.lowercase().contains(lower) || it.contentDesc.lowercase().contains(lower)
        } ?: return null
        return RectF(match.left.toFloat(), match.top.toFloat(), match.right.toFloat(), match.bottom.toFloat())
    }

    suspend fun tap(x: Float, y: Float, onVisual: ((Float, Float) -> Unit)? = null): Boolean {
        onVisual?.invoke(x, y)
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, 65L))
            .build()
        return dispatchGestureAwait(gesture)
    }

    suspend fun longPress(
        x: Float,
        y: Float,
        durationMs: Long = 650L,
        onVisual: ((Float, Float) -> Unit)? = null
    ): Boolean {
        onVisual?.invoke(x, y)
        val path = Path().apply { moveTo(x, y) }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(450L, 1800L)))
            .build()
        return dispatchGestureAwait(gesture)
    }

    suspend fun doubleTap(x: Float, y: Float, onVisual: ((Float, Float) -> Unit)? = null): Boolean {
        val first = tap(x, y, onVisual)
        delay(85L)
        val second = tap(x, y, onVisual)
        return first && second
    }

    suspend fun tapLabel(label: String, onVisual: ((Float, Float) -> Unit)? = null): Boolean {
        val target = label.trim()
        if (target.isEmpty()) return false
        val root = rootInActiveWindow ?: return false
        val nodes = mutableListOf<ScreenNodeSnapshot>()
        collectNodes(root, nodes, 120)

        val lower = target.lowercase()
        val match = nodes.firstOrNull {
            it.text.equals(target, ignoreCase = true) || it.contentDesc.equals(target, ignoreCase = true)
        } ?: nodes.firstOrNull {
            it.text.lowercase().contains(lower) || it.contentDesc.lowercase().contains(lower)
        } ?: return false

        return tap(match.x.toFloat(), match.y.toFloat(), onVisual)
    }

    suspend fun tapAnyMatchingLabel(
        candidates: List<String>,
        onVisual: ((Float, Float) -> Unit)? = null
    ): Boolean {
        val root = rootInActiveWindow ?: return false
        val nodes = mutableListOf<ScreenNodeSnapshot>()
        collectNodes(root, nodes, 140)
        for (candidate in candidates) {
            val lower = candidate.lowercase()
            val match = nodes.firstOrNull {
                it.text.lowercase().contains(lower) || it.contentDesc.lowercase().contains(lower)
            }
            if (match != null) {
                return tap(match.x.toFloat(), match.y.toFloat(), onVisual)
            }
        }
        return false
    }

    suspend fun takePhoto(onVisual: ((Float, Float) -> Unit)? = null): Boolean {
        val shutterHints = listOf(
            "shutter", "take photo", "capture", "take picture", "photo button",
            "دکمه شاتر", "شاتر", "عکس بگیر", "گرفتن عکس", "ثبت عکس"
        )
        return tapAnyMatchingLabel(shutterHints, onVisual)
    }

    suspend fun switchCamera(onVisual: ((Float, Float) -> Unit)? = null): Boolean {
        val flipHints = listOf(
            "switch camera", "flip camera", "front camera", "rear camera", "switch", "flip",
            "تغییر دوربین", "دوربین جلو", "دوربین عقب", "برعکس"
        )
        return tapAnyMatchingLabel(flipHints, onVisual)
    }

    suspend fun swipe(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long = 280L,
        onVisual: ((Float, Float, Float, Float) -> Unit)? = null
    ): Boolean {
        onVisual?.invoke(x1, y1, x2, y2)
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(120L, 1200L)))
            .build()
        return dispatchGestureAwait(gesture)
    }

    suspend fun drag(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        durationMs: Long = 650L,
        onVisual: ((Float, Float, Float, Float) -> Unit)? = null
    ): Boolean = swipe(x1, y1, x2, y2, durationMs.coerceIn(450L, 1600L), onVisual)

    suspend fun swipe(
        direction: String,
        onVisual: ((Float, Float, Float, Float) -> Unit)? = null
    ): Boolean {
        val metrics = resources.displayMetrics
        val w = metrics.widthPixels.toFloat()
        val h = metrics.heightPixels.toFloat()
        val cx = w * 0.5f
        val cy = h * 0.55f

        return when (direction.trim().lowercase()) {
            "left" -> swipe(w * 0.82f, cy, w * 0.18f, cy, 280L, onVisual)
            "right" -> swipe(w * 0.18f, cy, w * 0.82f, cy, 280L, onVisual)
            "up" -> swipe(cx, h * 0.78f, cx, h * 0.24f, 300L, onVisual)
            "down" -> swipe(cx, h * 0.26f, cx, h * 0.78f, 300L, onVisual)
            else -> false
        }
    }

    suspend fun drawShape(
        shape: String,
        cx: Float,
        cy: Float,
        radius: Float = 160f,
        durationMs: Long = 750L,
        onVisual: ((Float, Float) -> Unit)? = null
    ): Boolean {
        onVisual?.invoke(cx, cy)
        val path = DrawShapes.buildPath(shape, cx, cy, radius)
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(300L, 2000L)))
            .build()
        return dispatchGestureAwait(gesture)
    }

    suspend fun dismissBenignBlocker(onVisual: ((Float, Float) -> Unit)? = null): String? {
        val root = rootInActiveWindow ?: return null
        val nodes = mutableListOf<ScreenNodeSnapshot>()
        collectNodes(root, nodes, 120)

        for (node in nodes) {
            val candidate = node.text.ifBlank { node.contentDesc }.trim()
            if (node.clickable && SafetyGuard.isBenignDismissLabel(candidate)) {
                val tapped = tap(node.x.toFloat(), node.y.toFloat(), onVisual)
                if (tapped) return candidate
            }
        }
        return null
    }

    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findEditableNode(root, preferFocused = true)
            ?: findEditableNode(root, preferFocused = false)
            ?: return false

        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        if (target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) {
            return true
        }

        return try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(ClipData.newPlainText("SkyPilot", text))
            target.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        } catch (_: Exception) {
            false
        }
    }

    fun pressEnter(): Boolean {
        val root = rootInActiveWindow ?: return false
        val focused = findEditableNode(root, preferFocused = true)
            ?: findEditableNode(root, preferFocused = false)

        if (focused != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (focused.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)) {
                return true
            }
        }

        val nodes = mutableListOf<AccessibilityNodeInfo>()
        collectRawNodes(root, nodes, 120)
        val submitWords = listOf("send", "submit", "search", "done", "go", "save", "run", "ارسال", "جستجو", "ثبت", "ذخیره")
        val submitNode = nodes.firstOrNull { node ->
            if (!node.isClickable) return@firstOrNull false
            val t = node.text?.toString()?.lowercase().orEmpty()
            val d = node.contentDescription?.toString()?.lowercase().orEmpty()
            submitWords.any { w -> t == w || d == w || t.contains(w) || d.contains(w) }
        }
        return submitNode?.performAction(AccessibilityNodeInfo.ACTION_CLICK) ?: false
    }

    fun performGlobalBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)

    fun performGlobalHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)

    fun performGlobalRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    private fun findEditableNode(
        node: AccessibilityNodeInfo?,
        preferFocused: Boolean
    ): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isEditable && (!preferFocused || node.isFocused)) {
            return node
        }
        for (i in 0 until node.childCount) {
            val found = findEditableNode(node.getChild(i), preferFocused)
            if (found != null) return found
        }
        return null
    }

    private fun collectRawNodes(
        node: AccessibilityNodeInfo?,
        out: MutableList<AccessibilityNodeInfo>,
        maxNodes: Int
    ) {
        if (node == null || out.size >= maxNodes) return
        out.add(node)
        for (i in 0 until node.childCount) {
            if (out.size >= maxNodes) break
            collectRawNodes(node.getChild(i), out, maxNodes)
        }
    }

    private suspend fun dispatchGestureAwait(gesture: GestureDescription): Boolean {
        return suspendCancellableCoroutine { cont ->
            val dispatched = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!dispatched && cont.isActive) {
                cont.resume(false)
            }
        }
    }

    companion object {
        const val SPARSE_NODE_THRESHOLD = 6

        private val VISUAL_QUESTION_KEYWORDS = listOf(
            "what do you see", "what is this", "this", "look at", "on screen", "screenshot",
            "این چیه", "چی میبینی", "چی می‌بینی", "این صفحه", "ببین"
        )

        @Volatile
        var instance: ScreenAgentService? = null
            private set

        fun isConnected(): Boolean = instance != null

        fun countLabeledNodes(screenJson: String): Int {
            return try {
                val arr = JSONObject(screenJson).optJSONArray("nodes") ?: return 0
                var count = 0
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    if (obj.optString("text", "").isNotBlank() || obj.optString("desc", "").isNotBlank()) {
                        count++
                    }
                }
                count
            } catch (_: Exception) {
                0
            }
        }

        fun isVisualQuestion(userGoal: String): Boolean {
            val lower = userGoal.trim().lowercase()
            return VISUAL_QUESTION_KEYWORDS.any { lower.contains(it) }
        }

        fun shouldAttachScreenshot(
            screenJson: String,
            userGoal: String,
            threshold: Int = SPARSE_NODE_THRESHOLD
        ): Boolean {
            return countLabeledNodes(screenJson) < threshold || isVisualQuestion(userGoal)
        }
    }
}
