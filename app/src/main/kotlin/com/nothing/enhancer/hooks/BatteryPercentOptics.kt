package com.nothing.enhancer.hooks

import kotlin.math.abs
import kotlin.math.min

internal object BatteryPercentOptics {
    private const val ALPHA_THRESHOLD = 16
    private const val VERTICAL_MARGIN_RATIO = 0.08f
    private const val MIN_VERTICAL_GUARD = 0.5f
    internal const val MAX_OPTICAL_SHIFT_RATIO = 0.040f

    internal data class Box(val left: Float, val top: Float, val right: Float, val bottom: Float) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top
        val centerX: Float get() = (left + right) * 0.5f
        val centerY: Float get() = (top + bottom) * 0.5f
        val valid: Boolean get() =
            left.isFinite() && top.isFinite() && right.isFinite() && bottom.isFinite() &&
                right > left && bottom > top
    }

    internal data class Placement(val x: Float, val y: Float)

    fun bodyBounds(points: FloatArray): Box? {
        if (points.size < 9 || points.size % 3 != 0) return null
        var best: Box? = null
        var bestArea = 0f
        var minX = Float.POSITIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY
        var maxX = Float.NEGATIVE_INFINITY
        var maxY = Float.NEGATIVE_INFINITY
        var prevFraction = Float.NEGATIVE_INFINITY
        var prevX = Float.NaN
        var prevY = Float.NaN
        var contourCount = 0

        fun finishContour() {
            if (contourCount >= 3) {
                val candidate = Box(minX, minY, maxX, maxY)
                if (candidate.valid) {
                    val area = candidate.width * candidate.height
                    if (area > bestArea) {
                        bestArea = area
                        best = candidate
                    }
                }
            }
            minX = Float.POSITIVE_INFINITY
            minY = Float.POSITIVE_INFINITY
            maxX = Float.NEGATIVE_INFINITY
            maxY = Float.NEGATIVE_INFINITY
            contourCount = 0
        }

        var i = 0
        while (i < points.size) {
            val fraction = points[i]
            val x = points[i + 1]
            val y = points[i + 2]
            if (!fraction.isFinite() || !x.isFinite() || !y.isFinite()) return null
            if (contourCount > 0) {
                if (fraction < prevFraction) return null
                val movedAtSameFraction = fraction == prevFraction &&
                    (abs(x - prevX) > 1e-4f || abs(y - prevY) > 1e-4f)
                if (movedAtSameFraction) finishContour()
            }
            if (x < minX) minX = x
            if (x > maxX) maxX = x
            if (y < minY) minY = y
            if (y > maxY) maxY = y
            contourCount++
            prevFraction = fraction
            prevX = x
            prevY = y
            i += 3
        }
        finishContour()
        return best
    }

    fun visibleAlphaBounds(pixels: IntArray, width: Int, height: Int): Box? {
        if (width <= 0 || height <= 0) return null
        if (width.toLong() * height.toLong() != pixels.size.toLong()) return null
        var minX = width
        var minY = height
        var maxX = -1
        var maxY = -1
        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val alpha = (pixels[rowOffset + x] ushr 24) and 0xFF
                if (alpha >= ALPHA_THRESHOLD) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                    if (y < minY) minY = y
                    if (y > maxY) maxY = y
                }
            }
        }
        if (maxX < minX || maxY < minY) return null
        return Box(minX.toFloat(), minY.toFloat(), (maxX + 1).toFloat(), (maxY + 1).toFloat())
    }

    /**
     * O(1), allocation-free horizontal optical offset (positive = shift right).
     *
     * Combines container balance (mirrored in RTL for the `+` cap / charging bolt) with
     * glyph-intrinsic optical balance (additive in left/right digit shapes for 2-digit numbers).
     */
    fun opticalOffsetX(
        text: String,
        profile: OpticalProfile,
        textSize: Float,
        bodyWidth: Float,
        rtl: Boolean = false,
    ): Float {
        if (!textSize.isFinite() || textSize <= 0f || !bodyWidth.isFinite() || bodyWidth <= 0f) {
            return 0f
        }
        val envSign = if (rtl) -1f else 1f
        val biasRatio: Float
        val glyphRatio: Float
        when (text.length) {
            1 -> {
                biasRatio = profile.singleBiasBodyRatio
                val d = asciiDigit(text[0])
                glyphRatio = if (d >= 0) profile.singleGlyphOffsets[d] else 0f
            }
            2 -> {
                biasRatio = profile.doubleBiasBodyRatio
                val a = asciiDigit(text[0])
                val b = asciiDigit(text[1])
                glyphRatio = if (a >= 0 && b >= 0) {
                    profile.leftGlyphOffsets[a] + profile.rightGlyphOffsets[b]
                } else {
                    0f
                }
            }
            else -> {
                if (text.length >= 3) {
                    biasRatio = profile.threeDigitBiasBodyRatio
                    glyphRatio = profile.threeDigitGlyphOffset
                } else {
                    biasRatio = profile.doubleBiasBodyRatio
                    glyphRatio = 0f
                }
            }
        }
        val raw = envSign * biasRatio * bodyWidth + glyphRatio * textSize
        if (!raw.isFinite()) return 0f
        val maxShift = bodyWidth * MAX_OPTICAL_SHIFT_RATIO
        return raw.coerceIn(-maxShift, maxShift)
    }

    private fun asciiDigit(ch: Char): Int = if (ch in '0'..'9') ch - '0' else -1

    fun mirrorBox(
        box: Box,
        canvasWidth: Float,
        canvasHeight: Float,
        mirrorX: Boolean,
        mirrorY: Boolean,
    ): Box {
        val left = if (mirrorX) canvasWidth - box.right else box.left
        val right = if (mirrorX) canvasWidth - box.left else box.right
        val top = if (mirrorY) canvasHeight - box.bottom else box.top
        val bottom = if (mirrorY) canvasHeight - box.top else box.bottom
        return Box(left, top, right, bottom)
    }

    fun targetZone(
        body: Box,
        charging: Boolean,
        boltInnerEdge: Float?,
        rtl: Boolean,
    ): Box? {
        if (!body.valid) return null
        if (!charging) return body
        val edge = boltInnerEdge ?: return null
        if (!edge.isFinite()) return null
        val zone = if (!rtl) {
            Box(body.left, body.top, min(body.right, edge), body.bottom)
        } else {
            Box(maxOf(body.left, edge), body.top, body.right, body.bottom)
        }
        return zone.takeIf { it.valid }
    }

    fun fitScale(
        referenceWidth: Float,
        referenceHeight: Float,
        zone: Box,
        bodyWidth: Float,
        charging: Boolean,
    ): Float {
        if (!zone.valid || !referenceWidth.isFinite() || !referenceHeight.isFinite() ||
            referenceWidth <= 0f || referenceHeight <= 0f || !bodyWidth.isFinite() || bodyWidth <= 0f) {
            return 0f
        }
        val marginX = bodyWidth * if (charging) {
            BatteryPercentPreset.MIN_CHARGING_MARGIN_RATIO
        } else {
            BatteryPercentPreset.MIN_NORMAL_MARGIN_RATIO
        }
        val marginY = maxOf(MIN_VERTICAL_GUARD, zone.height * VERTICAL_MARGIN_RATIO)
        val availW = zone.width - 2f * marginX
        val availH = zone.height - 2f * marginY
        if (availW <= 0f || availH <= 0f) return 0f
        return min(1f, min(availW / referenceWidth, availH / referenceHeight))
    }

    fun place(
        bounds: Box,
        zone: Box,
        canonicalCenterY: Float? = null,
        opticalOffsetX: Float = 0f,
        bodyWidth: Float = zone.width,
        charging: Boolean = false,
    ): Placement? {
        if (!zone.valid || !bounds.valid || !bodyWidth.isFinite() || bodyWidth <= 0f) return null

        val targetCy = if (canonicalCenterY != null && canonicalCenterY.isFinite()) {
            canonicalCenterY
        } else {
            bounds.centerY
        }

        val maxShift = bodyWidth * MAX_OPTICAL_SHIFT_RATIO
        val shiftX = if (opticalOffsetX.isFinite()) {
            opticalOffsetX.coerceIn(-maxShift, maxShift)
        } else {
            0f
        }
        var x = zone.centerX - bounds.centerX + shiftX
        val marginX = bodyWidth * if (charging) {
            BatteryPercentPreset.MIN_CHARGING_MARGIN_RATIO
        } else {
            BatteryPercentPreset.MIN_NORMAL_MARGIN_RATIO
        }
        val minLeft = zone.left + marginX
        val maxRight = zone.right - marginX
        if (maxRight - minLeft >= bounds.width) {
            if (x + bounds.left < minLeft) x = minLeft - bounds.left
            if (x + bounds.right > maxRight) x = maxRight - bounds.right
        } else {
            x = zone.centerX - bounds.centerX
        }

        var y = zone.centerY - targetCy
        val minTop = zone.top + MIN_VERTICAL_GUARD
        val maxBottom = zone.bottom - MIN_VERTICAL_GUARD
        if (maxBottom - minTop >= bounds.height) {
            if (y + bounds.top < minTop) y = minTop - bounds.top
            if (y + bounds.bottom > maxBottom) y = maxBottom - bounds.bottom
        } else {
            y = zone.centerY - bounds.centerY
        }

        if (!x.isFinite() || !y.isFinite()) return null
        return Placement(x, y)
    }
}
