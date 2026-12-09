package com.nothing.enhancer.hooks

import kotlin.math.abs
import kotlin.math.floor

/**
 * Pure geometry and activation policy for showing Nothing OS's existing QSPanel brightness slider
 * as the 3rd row in collapsed Quick Settings (QQS) with a smooth native transition to expanded QS.
 */
internal object QsCollapsedBrightnessPolicy {
    const val ORIENTATION_PORTRAIT = 1
    const val VISIBILITY_VISIBLE = 0
    const val VISIBILITY_GONE = 8
    const val NO_CLIP = -1
    private const val FLOAT_EPSILON = 0.01f
    private const val UNIT_FLOAT_EPSILON = 0.0001f
    private const val SLIDER_MIDPOINT_FRACTION = 0.50f
    internal const val STALE_MEDIA_FADE_START = 0.30f
    internal const val STALE_MEDIA_FADE_END = 0.72f

    /**
     * Activates only in portrait, outside split-shade and horizontal QS media layout.
     */
    fun shouldActivate(
        enabled: Boolean,
        orientation: Int,
        inSplitShade: Boolean,
        usingHorizontalLayout: Boolean,
    ): Boolean = enabled && orientation == ORIENTATION_PORTRAIT && !inSplitShade && !usingHorizontalLayout

    /**
     * Exact native vertical gap between adjacent rows in Nothing OS's Launcher3 CellLayout QS grid.
     * In CellLayout$LayoutParams.setup: tile height = cellSize - 2 * cellPadding and
     * tile top = cellY * cellSize + cellPadding, so gap between rows = 2 * cellPadding.
     */
    fun tileRowGapPx(cellPaddingPx: Int): Int =
        if (cellPaddingPx > 0) cellPaddingPx * 2 else 0

    /**
     * Extra top padding added to QuickQSPanel so QuickStatusBarHeader grows by exactly one tile-row
     * gap plus the brightness slider height while keeping stock paddingBottom (and QQS media top
     * margin) untouched.
     */
    fun extraQqsPaddingTopPx(cellPaddingPx: Int, sliderHeightPx: Int): Int {
        if (sliderHeightPx <= 0) return 0
        return tileRowGapPx(cellPaddingPx) + sliderHeightPx
    }

    /**
     * Target paddingTop for QuickQSPanel. Restores exact stock paddingTop when inactive.
     */
    fun targetQqsPaddingTopPx(
        stockPaddingTopPx: Int,
        cellPaddingPx: Int,
        sliderHeightPx: Int,
        active: Boolean,
    ): Int = if (active) {
        stockPaddingTopPx + extraQqsPaddingTopPx(cellPaddingPx, sliderHeightPx)
    } else {
        stockPaddingTopPx
    }

    /**
     * Target top Y of the brightness slider inside QSPanel at qsExpansion == 0 (collapsed QS).
     * Row 1 visual bottom = tileLayoutTop + 2 * cellSize - cellPadding.
     * Adding tileRowGap (2 * cellPadding) lands at tileLayoutTop + 2 * cellSize + cellPadding,
     * aligned pixel-exact with the top edge of Row 2 (cellY = 2).
     */
    fun collapsedSliderTopInQsPanelPx(
        tileLayoutTopPx: Int,
        cellSizePx: Int,
        cellPaddingPx: Int,
    ): Int = tileLayoutTopPx + cellSizePx * 2 + cellPaddingPx

    /**
     * Collapsed translationY offset for mBrightnessView inside QSPanel (<= 0f).
     * Returns 0f if layout has not completed yet or if slider is already at/above target.
     */
    fun collapsedTranslationY(
        tileLayoutTopPx: Int,
        cellSizePx: Int,
        cellPaddingPx: Int,
        sliderLayoutTopPx: Int,
    ): Float {
        if (cellSizePx <= 0 || sliderLayoutTopPx <= 0) return 0f
        val targetTop = collapsedSliderTopInQsPanelPx(tileLayoutTopPx, cellSizePx, cellPaddingPx)
        val delta = targetTop - sliderLayoutTopPx
        return if (delta < 0) delta.toFloat() else 0f
    }

    /**
     * Linear interpolation of slider translationY across qsExpansion in [0f, 1f]:
     * - expansion == 0f -> collapsedTranslationY (3rd row of collapsed QS)
     * - expansion == 1f -> 0f (exact stock expanded QS position)
     * Linear progress stays strictly synchronized with NonInterceptingScrollView.translationY,
     * QSContainerImpl.calculateContainerHeight(), and NotificationStackScrollLayout movement.
     */
    fun translationYForExpansion(collapsedTranslationY: Float, expansion: Float): Float {
        val clamped = expansion.coerceIn(0f, 1f)
        if (clamped >= 1f) return 0f
        val value = collapsedTranslationY * (1f - clamped)
        return if (abs(value) < FLOAT_EPSILON) 0f else value
    }

    /**
     * Whether our hook should keep the brightness slider visible (VISIBLE, alpha=1f, scale=1f)
     * and translated across expansion. Always yields to NTQSCustomizerController edit mode and
     * respects SystemUI Tuner hiding the slider (View.GONE).
     */
    fun shouldControlSlider(
        active: Boolean,
        isCustomizing: Boolean,
        currentVisibility: Int,
    ): Boolean = active && !isCustomizing && currentVisibility != VISIBILITY_GONE

    /**
     * Local Y clip bottom for a sibling view (mTileLayout or qs_footer) above the brightness slider
     * so stock Nothing OS tile animations run untouched while every pixel below the slider's top
     * edge is GPU-scissored away (preventing bleed-through behind the translucent light-theme track).
     * Returns [NO_CLIP] when no clipping is needed (expansion >= 1f or slider already cleared viewBottom).
     */
    fun clipBottomAboveSliderPx(
        sliderTopPx: Float,
        viewTopPx: Int,
        viewBottomPx: Int,
        expansion: Float,
    ): Int {
        if (expansion >= 1f) return NO_CLIP
        if (viewBottomPx <= viewTopPx) return NO_CLIP
        if (sliderTopPx >= viewBottomPx.toFloat()) return NO_CLIP
        return floor((sliderTopPx - viewTopPx).toDouble()).toInt().coerceAtLeast(0)
    }

    /**
     * Vertical curtain clip line (in QSPanel coordinates) shared by both mTileLayout and qs_footer:
     * continuously sits at the 50% vertical midpoint of the brightness slider pill
     * (sliderTopPx + 0.5 * sliderHeightPx) across [0f, 1f) so there is zero frame-1 jump when
     * expansion leaves 0f (at expansion == 0f, QSImplEx already marks lower tiles and footer
     * INVISIBLE) and tiles/footer icons glide smoothly behind the top half of the slider.
     */
    fun curtainClipLinePx(
        sliderTopPx: Float,
        sliderHeightPx: Int,
        expansion: Float,
    ): Float {
        if (sliderHeightPx <= 0) return sliderTopPx
        return sliderTopPx + sliderHeightPx * SLIDER_MIDPOINT_FRACTION
    }

    /**
     * Smooth alpha ramp for a stale (QS-only, hidden in QQS) media player during QS expansion.
     * Stock Nothing OS QSImplEx flips mQsMediaHost.hostView from INVISIBLE to VISIBLE at
     * expansion > 0.30f; because collapsed brightness makes QuickStatusBarHeader taller, that
     * visibility flip becomes visible inside QSContainerImpl bounds. Starting a smoothstep fade
     * at 0.30f turns the abrupt pop-in into a seamless glide to full opacity by 0.72f.
     */
    fun staleMediaAlphaForExpansion(expansion: Float): Float {
        if (expansion <= STALE_MEDIA_FADE_START) return 0f
        if (expansion >= STALE_MEDIA_FADE_END) return 1f
        val t = (expansion - STALE_MEDIA_FADE_START) / (STALE_MEDIA_FADE_END - STALE_MEDIA_FADE_START)
        return t * t * (3f - 2f * t)
    }

    fun floatChanged(current: Float, target: Float): Boolean = abs(current - target) >= FLOAT_EPSILON

    /**
     * Tight comparison for unit-range properties (alpha, scaleX, scaleY) so small deviations like
     * QSImplEx's 0.9901f scale never slip past deduplication.
     */
    fun unitFloatChanged(current: Float, target: Float): Boolean = abs(current - target) >= UNIT_FLOAT_EPSILON

    fun needsVisible(currentVisibility: Int): Boolean = currentVisibility != VISIBILITY_VISIBLE
}
