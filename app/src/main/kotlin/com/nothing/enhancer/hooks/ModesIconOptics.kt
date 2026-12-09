package com.nothing.enhancer.hooks

import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import kotlin.math.min
import kotlin.math.roundToInt

internal object ModesIconOptics {
    const val PROBE_SIZE = 96
    const val REFERENCE_CANVAS_HEIGHT = 46f
    const val REFERENCE_TARGET_HEIGHT = 36f
    const val REFERENCE_MAX_WIDTH = 44f
    const val ALPHA_THRESHOLD = 16

    data class Bounds(val minX: Int, val minY: Int, val maxX: Int, val maxY: Int) {
        val width: Int get() = maxX - minX + 1
        val height: Int get() = maxY - minY + 1
    }

    data class ProbeSize(val width: Int, val height: Int)

    data class Placement(
        val width: Int,
        val height: Int,
        val scale: Float,
        val translateX: Float,
        val translateY: Float,
    )

    fun computeProbeSize(intrinsicWidth: Int, intrinsicHeight: Int): ProbeSize {
        if (intrinsicWidth <= 0 || intrinsicHeight <= 0 || intrinsicWidth == intrinsicHeight) {
            return ProbeSize(PROBE_SIZE, PROBE_SIZE)
        }
        return if (intrinsicWidth > intrinsicHeight) {
            ProbeSize(
                width = PROBE_SIZE,
                height = (PROBE_SIZE.toFloat() * intrinsicHeight / intrinsicWidth).roundToInt().coerceAtLeast(1),
            )
        } else {
            ProbeSize(
                width = (PROBE_SIZE.toFloat() * intrinsicWidth / intrinsicHeight).roundToInt().coerceAtLeast(1),
                height = PROBE_SIZE,
            )
        }
    }

    fun findOpaqueBounds(pixels: IntArray, width: Int, height: Int, alphaThreshold: Int = ALPHA_THRESHOLD): Bounds? {
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in 0 until height) {
            val row = y * width
            for (x in 0 until width) {
                if ((pixels[row + x] ushr 24) >= alphaThreshold) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        return if (maxX >= minX && maxY >= minY) Bounds(minX, minY, maxX, maxY) else null
    }

    fun computePlacement(bounds: Bounds, canvasHeightPx: Int, sidePadPx: Float = 1f): Placement {
        require(canvasHeightPx > 0)
        val ratio = canvasHeightPx / REFERENCE_CANVAS_HEIGHT
        val targetHeight = REFERENCE_TARGET_HEIGHT * ratio
        val maxWidth = REFERENCE_MAX_WIDTH * ratio
        val scale = min(targetHeight / bounds.height.toFloat(), maxWidth / bounds.width.toFloat())
        val visWidth = bounds.width * scale
        val outWidth = (visWidth + 2f * sidePadPx).roundToInt().coerceAtLeast(1)
        val targetCenterY = (canvasHeightPx / 2f) - 0.5f
        val rawCenterX = (bounds.minX + bounds.maxX + 1) / 2f
        val rawCenterY = (bounds.minY + bounds.maxY + 1) / 2f
        return Placement(
            width = outWidth,
            height = canvasHeightPx,
            scale = scale,
            translateX = (outWidth / 2f) - rawCenterX * scale,
            translateY = targetCenterY - rawCenterY * scale,
        )
    }

    fun normalize(drawable: Drawable, resources: Resources, canvasHeightPx: Int): Bitmap? {
        if (canvasHeightPx <= 0) return null
        val copy = (drawable.constantState?.newDrawable(resources) ?: drawable).mutate()
        copy.setTint(Color.WHITE)
        val probeSize = computeProbeSize(copy.intrinsicWidth, copy.intrinsicHeight)
        copy.setBounds(0, 0, probeSize.width, probeSize.height)
        val probe = Bitmap.createBitmap(probeSize.width, probeSize.height, Bitmap.Config.ARGB_8888)
        val bounds = try {
            copy.draw(Canvas(probe))
            val pixels = IntArray(probeSize.width * probeSize.height)
            probe.getPixels(pixels, 0, probeSize.width, 0, 0, probeSize.width, probeSize.height)
            findOpaqueBounds(pixels, probeSize.width, probeSize.height)
        } finally {
            probe.recycle()
        } ?: return null

        val placement = computePlacement(bounds, canvasHeightPx)
        val out = Bitmap.createBitmap(placement.width, placement.height, Bitmap.Config.ARGB_8888)
        out.density = resources.displayMetrics.densityDpi
        val canvas = Canvas(out)
        canvas.translate(placement.translateX, placement.translateY)
        canvas.scale(placement.scale, placement.scale)
        copy.draw(canvas)
        return out
    }
}
