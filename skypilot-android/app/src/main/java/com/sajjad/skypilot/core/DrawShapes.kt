package com.sajjad.skypilot.core

import android.graphics.Path
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin

data class StrokePoint(val x: Float, val y: Float)

/**
 * Pure-Kotlin stroke geometry generator for drawing shapes inside paint/sketch apps
 * via AccessibilityService.dispatchGesture.
 */
object DrawShapes {

    val SUPPORTED_SHAPES = setOf("circle", "square", "triangle", "heart", "star", "line")

    fun buildPoints(
        shape: String,
        cx: Float,
        cy: Float,
        radius: Float = 160f
    ): List<StrokePoint> {
        val r = radius.coerceIn(24f, 600f)
        return when (shape.trim().lowercase()) {
            "circle" -> circlePoints(cx, cy, r, segments = 36)
            "square", "box", "rect", "rectangle" -> squarePoints(cx, cy, r)
            "triangle" -> trianglePoints(cx, cy, r)
            "heart" -> heartPoints(cx, cy, r, segments = 40)
            "star" -> starPoints(cx, cy, r)
            "line" -> listOf(
                StrokePoint(cx - r, cy),
                StrokePoint(cx + r, cy)
            )
            else -> circlePoints(cx, cy, r, segments = 32)
        }
    }

    fun buildPath(
        shape: String,
        cx: Float,
        cy: Float,
        radius: Float = 160f
    ): Path {
        val pts = buildPoints(shape, cx, cy, radius)
        val path = Path()
        if (pts.isEmpty()) return path
        path.moveTo(pts[0].x, pts[0].y)
        for (i in 1 until pts.size) {
            path.lineTo(pts[i].x, pts[i].y)
        }
        return path
    }

    private fun circlePoints(cx: Float, cy: Float, r: Float, segments: Int): List<StrokePoint> {
        val pts = ArrayList<StrokePoint>(segments + 1)
        for (i in 0..segments) {
            val angle = (2.0 * PI * i) / segments
            pts.add(
                StrokePoint(
                    x = cx + (r * cos(angle)).toFloat(),
                    y = cy + (r * sin(angle)).toFloat()
                )
            )
        }
        return pts
    }

    private fun squarePoints(cx: Float, cy: Float, r: Float): List<StrokePoint> = listOf(
        StrokePoint(cx - r, cy - r),
        StrokePoint(cx + r, cy - r),
        StrokePoint(cx + r, cy + r),
        StrokePoint(cx - r, cy + r),
        StrokePoint(cx - r, cy - r)
    )

    private fun trianglePoints(cx: Float, cy: Float, r: Float): List<StrokePoint> = listOf(
        StrokePoint(cx, cy - r),
        StrokePoint(cx + r * 0.92f, cy + r * 0.75f),
        StrokePoint(cx - r * 0.92f, cy + r * 0.75f),
        StrokePoint(cx, cy - r)
    )

    private fun heartPoints(cx: Float, cy: Float, r: Float, segments: Int): List<StrokePoint> {
        val scale = r / 17f
        val pts = ArrayList<StrokePoint>(segments + 1)
        for (i in 0..segments) {
            val t = (2.0 * PI * i) / segments
            val hx = 16.0 * sin(t).pow(3.0)
            val hy = -(13.0 * cos(t) - 5.0 * cos(2.0 * t) - 2.0 * cos(3.0 * t) - cos(4.0 * t))
            pts.add(
                StrokePoint(
                    x = cx + (hx * scale).toFloat(),
                    y = cy + (hy * scale).toFloat()
                )
            )
        }
        return pts
    }

    private fun starPoints(cx: Float, cy: Float, r: Float): List<StrokePoint> {
        val inner = r * 0.42f
        val pts = ArrayList<StrokePoint>(11)
        for (i in 0..10) {
            val rad = if (i % 2 == 0) r else inner
            val angle = (-PI / 2.0) + (i * PI / 5.0)
            pts.add(
                StrokePoint(
                    x = cx + (rad * cos(angle)).toFloat(),
                    y = cy + (rad * sin(angle)).toFloat()
                )
            )
        }
        return pts
    }
}
