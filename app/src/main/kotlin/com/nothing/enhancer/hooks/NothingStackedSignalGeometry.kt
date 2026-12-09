package com.nothing.enhancer.hooks

import kotlin.math.max
import kotlin.math.roundToInt

internal object NothingStackedSignalGeometry {
    data class Profile(val width: Float, val contentWidth: Float, val horizontalGap: Float, val verticalGap: Float,
        val secondaryHeight: Float, val increment: Float)
    data class Signal(val bars: Int, val level: Int)
    data class Bar(val left: Float, val top: Float, val right: Float, val bottom: Float,
        val active: Boolean)
    data class Exclamation(val cutout: Bar, val stem: Bar, val x: Float, val y: Float,
        val radius: Float)
    data class Layout(val bars: List<Bar>, val exclamation: Exclamation?)

    fun profile(bars: Int): Profile = when (bars) {
        4 -> Profile(16f, 15.65f, 2.4f, 1.6f, 2.2f, 1.65f)
        5 -> Profile(18f, 17.65f, 2f, 1.4f, 2f, 1.35f)
        else -> error("Unsupported signal scale")
    }

    fun layout(primary: Signal, secondary: Signal, height: Float, showExclamation: Boolean,
        px: (Float) -> Float): Layout {
        val count = max(primary.bars, secondary.bars)
        val profile = profile(count)
        val contentWidth = px(profile.contentWidth)
        val horizontalGap = px(profile.horizontalGap).roundToInt()
        val verticalGap = px(profile.verticalGap).roundToInt()
        val barWidth = (contentWidth - (count - 1) * horizontalGap) / count
        require(barWidth > 0f && height > 0f)
        val secondaryHeight = px(profile.secondaryHeight)
        val secondaryBottom = height - px(0.6f)
        val secondaryTop = secondaryBottom - secondaryHeight
        val primaryBottom = secondaryTop - verticalGap
        val bars = buildList {
            for (column in 1..count) {
                val left = (column - 1) * (barWidth + horizontalGap)
                if (column <= secondary.bars) add(Bar(left, secondaryTop, left + barWidth,
                    secondaryBottom, column <= secondary.level))
                if (column <= primary.bars) {
                    val barHeight = px(2.4f) + px(profile.increment) * (column - 1)
                    add(Bar(left, (primaryBottom - barHeight).coerceAtLeast(0f), left + barWidth,
                        primaryBottom, column <= primary.level))
                }
            }
        }
        val exclamation = if (showExclamation) {
            val lastLeft = (count - 1) * (barWidth + horizontalGap)
            val diameter = minOf(barWidth, px(1.5f))
            val radius = diameter / 2f
            val centerX = lastLeft + barWidth / 2f
            val dotY = secondaryBottom - radius
            val stemBottom = dotY - radius - px(0.9f)
            val stemTop = stemBottom - px(3f)
            val cutoutTop = (stemTop - px(1.2f)).coerceAtLeast(0f)
            val bleed = (horizontalGap / 4f).coerceAtMost(1f)
            Exclamation(
                Bar(lastLeft - bleed, cutoutTop, contentWidth + bleed, height, false),
                Bar(centerX - radius, stemTop, centerX + radius, stemBottom, true),
                centerX, dotY, radius,
            )
        } else null
        return Layout(bars, exclamation)
    }
}
