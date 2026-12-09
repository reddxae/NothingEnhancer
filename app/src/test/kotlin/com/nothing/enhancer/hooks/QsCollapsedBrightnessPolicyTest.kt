package com.nothing.enhancer.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QsCollapsedBrightnessPolicyTest {
    @Test fun activatesOnlyInPortraitNonSplitShadeNonHorizontalLayout() {
        assertTrue(
            QsCollapsedBrightnessPolicy.shouldActivate(
                enabled = true,
                orientation = QsCollapsedBrightnessPolicy.ORIENTATION_PORTRAIT,
                inSplitShade = false,
                usingHorizontalLayout = false,
            ),
        )
        assertFalse(
            QsCollapsedBrightnessPolicy.shouldActivate(
                enabled = false,
                orientation = QsCollapsedBrightnessPolicy.ORIENTATION_PORTRAIT,
                inSplitShade = false,
                usingHorizontalLayout = false,
            ),
        )
        assertFalse(
            QsCollapsedBrightnessPolicy.shouldActivate(
                enabled = true,
                orientation = 2, // ORIENTATION_LANDSCAPE
                inSplitShade = false,
                usingHorizontalLayout = false,
            ),
        )
        assertFalse(
            QsCollapsedBrightnessPolicy.shouldActivate(
                enabled = true,
                orientation = QsCollapsedBrightnessPolicy.ORIENTATION_PORTRAIT,
                inSplitShade = true,
                usingHorizontalLayout = false,
            ),
        )
        assertFalse(
            QsCollapsedBrightnessPolicy.shouldActivate(
                enabled = true,
                orientation = QsCollapsedBrightnessPolicy.ORIENTATION_PORTRAIT,
                inSplitShade = false,
                usingHorizontalLayout = true,
            ),
        )
    }

    @Test fun tileRowGapAndExtraQqsHeightMatchNothingOsSw410Geometry() {
        // sw410dp at 3x density: cell_size=94dp (282px), cell_padding=11dp (33px),
        // brightness_mirror_height=56dp (168px), qqs_layout_padding_top=197dp (591px),
        // qs_panel_padding_top=17dp (51px).
        val cellSize = 282
        val cellPadding = 33
        val sliderHeight = 168
        val stockQqsPaddingTop = 591
        val tileLayoutTop = 51

        // Gap between Row 0 bottom (51+282-33=300) and Row 1 top (51+282+33=366) == 66px (22dp).
        val rowGap = QsCollapsedBrightnessPolicy.tileRowGapPx(cellPadding)
        assertEquals(66, rowGap)

        // Row 1 visual bottom = 51 + 2*282 - 33 = 582px.
        // Collapsed slider top = 582 + 66 = 648px == Row 2 top (51 + 2*282 + 33).
        val collapsedTop = QsCollapsedBrightnessPolicy.collapsedSliderTopInQsPanelPx(
            tileLayoutTopPx = tileLayoutTop,
            cellSizePx = cellSize,
            cellPaddingPx = cellPadding,
        )
        assertEquals(648, collapsedTop)
        assertEquals(rowGap, collapsedTop - (tileLayoutTop + cellSize * 2 - cellPadding))

        // Extra QQS paddingTop == rowGap + sliderHeight == 66 + 168 == 234px (78dp).
        assertEquals(234, QsCollapsedBrightnessPolicy.extraQqsPaddingTopPx(cellPadding, sliderHeight))
        assertEquals(
            825,
            QsCollapsedBrightnessPolicy.targetQqsPaddingTopPx(
                stockPaddingTopPx = stockQqsPaddingTop,
                cellPaddingPx = cellPadding,
                sliderHeightPx = sliderHeight,
                active = true,
            ),
        )
        // Stock gap between Row 1 bottom (582) and stock QQS paddingTop (591) is 9px (3dp).
        // New gap between collapsed slider bottom (648+168=816) and new QQS paddingTop (825) is also 9px!
        val collapsedBottom = collapsedTop + sliderHeight
        assertEquals(stockQqsPaddingTop - (tileLayoutTop + cellSize * 2 - cellPadding), 825 - collapsedBottom)

        // Inactive restores exact stock paddingTop.
        assertEquals(
            stockQqsPaddingTop,
            QsCollapsedBrightnessPolicy.targetQqsPaddingTopPx(
                stockPaddingTopPx = stockQqsPaddingTop,
                cellPaddingPx = cellPadding,
                sliderHeightPx = sliderHeight,
                active = false,
            ),
        )
    }

    @Test fun translationInterpolatesLinearlyFromCollapsedToExactZeroWhenExpanded() {
        // Expanded slider layout top inside QSPanel (~472.5dp * 3 = 1418px).
        val collapsedY = QsCollapsedBrightnessPolicy.collapsedTranslationY(
            tileLayoutTopPx = 51,
            cellSizePx = 282,
            cellPaddingPx = 33,
            sliderLayoutTopPx = 1418,
        )
        assertEquals(-770f, collapsedY, 0.001f)

        assertEquals(-770f, QsCollapsedBrightnessPolicy.translationYForExpansion(collapsedY, 0f), 0.001f)
        assertEquals(-577.5f, QsCollapsedBrightnessPolicy.translationYForExpansion(collapsedY, 0.25f), 0.001f)
        assertEquals(-385f, QsCollapsedBrightnessPolicy.translationYForExpansion(collapsedY, 0.5f), 0.001f)
        assertEquals(0f, QsCollapsedBrightnessPolicy.translationYForExpansion(collapsedY, 1f), 0.001f)

        // Clamps out-of-range overscroll / negative fractions safely.
        assertEquals(-770f, QsCollapsedBrightnessPolicy.translationYForExpansion(collapsedY, -0.2f), 0.001f)
        assertEquals(0f, QsCollapsedBrightnessPolicy.translationYForExpansion(collapsedY, 1.3f), 0.001f)
    }

    @Test fun guardsUnlaidOutViewsAndInvalidMetrics() {
        assertEquals(0f, QsCollapsedBrightnessPolicy.collapsedTranslationY(51, 282, 33, 0), 0.001f)
        assertEquals(0f, QsCollapsedBrightnessPolicy.collapsedTranslationY(51, 0, 33, 1418), 0.001f)
        assertEquals(0f, QsCollapsedBrightnessPolicy.collapsedTranslationY(51, 282, 33, 500), 0.001f)
        assertEquals(0, QsCollapsedBrightnessPolicy.extraQqsPaddingTopPx(33, 0))
        assertEquals(0, QsCollapsedBrightnessPolicy.tileRowGapPx(-5))
    }

    @Test fun respectsCustomizerEditModeAndTunerGoneVisibility() {
        assertTrue(
            QsCollapsedBrightnessPolicy.shouldControlSlider(
                active = true,
                isCustomizing = false,
                currentVisibility = QsCollapsedBrightnessPolicy.VISIBILITY_VISIBLE,
            ),
        )
        assertTrue(
            QsCollapsedBrightnessPolicy.shouldControlSlider(
                active = true,
                isCustomizing = false,
                currentVisibility = 4, // View.INVISIBLE set by QSImplEx
            ),
        )
        assertFalse(
            QsCollapsedBrightnessPolicy.shouldControlSlider(
                active = true,
                isCustomizing = true,
                currentVisibility = QsCollapsedBrightnessPolicy.VISIBILITY_VISIBLE,
            ),
        )
        assertFalse(
            QsCollapsedBrightnessPolicy.shouldControlSlider(
                active = true,
                isCustomizing = false,
                currentVisibility = QsCollapsedBrightnessPolicy.VISIBILITY_GONE,
            ),
        )
        assertFalse(
            QsCollapsedBrightnessPolicy.shouldControlSlider(
                active = false,
                isCustomizing = false,
                currentVisibility = QsCollapsedBrightnessPolicy.VISIBILITY_VISIBLE,
            ),
        )
    }

    @Test fun deduplicationHelpersSuppressNoOpMutations() {
        assertFalse(QsCollapsedBrightnessPolicy.floatChanged(1.0f, 1.005f))
        assertTrue(QsCollapsedBrightnessPolicy.floatChanged(1.0f, 0.98f))
        // Unit-range epsilon catches QSImplEx's 0.9901f scale at expansion ~0.40.
        assertTrue(QsCollapsedBrightnessPolicy.unitFloatChanged(0.9901f, 1.0f))
        assertFalse(QsCollapsedBrightnessPolicy.unitFloatChanged(0.99995f, 1.0f))
        assertFalse(QsCollapsedBrightnessPolicy.needsVisible(QsCollapsedBrightnessPolicy.VISIBILITY_VISIBLE))
        assertTrue(QsCollapsedBrightnessPolicy.needsVisible(4))
    }

    @Test fun curtainClipScissorsTileLayoutAndFooterExactlyAtSliderTop() {
        val tileTop = 51
        val tileBottom = 1183 // 51 + 4 * 283
        val footerTop = 1183
        val footerBottom = 1220

        // Collapsed (sliderTop = 650): tileLayout clipped at 599 (Row 0..1 completely above, Row 2..3 below).
        assertEquals(
            599,
            QsCollapsedBrightnessPolicy.clipBottomAboveSliderPx(650f, tileTop, tileBottom, 0f),
        )
        // Footer is completely below sliderTop -> clipped to height 0.
        assertEquals(
            0,
            QsCollapsedBrightnessPolicy.clipBottomAboveSliderPx(650f, footerTop, footerBottom, 0f),
        )

        // Subpixel sliderTop floors down so not even 1 subpixel leaks behind slider top edge.
        assertEquals(
            628,
            QsCollapsedBrightnessPolicy.clipBottomAboveSliderPx(679.9f, tileTop, tileBottom, 0.05f),
        )

        // Once sliderTop reaches/passes tileBottom, tileLayout needs no clip while footer starts peeling.
        assertEquals(
            QsCollapsedBrightnessPolicy.NO_CLIP,
            QsCollapsedBrightnessPolicy.clipBottomAboveSliderPx(1202.7f, tileTop, tileBottom, 0.92f),
        )
        assertEquals(
            19,
            QsCollapsedBrightnessPolicy.clipBottomAboveSliderPx(1202.7f, footerTop, footerBottom, 0.92f),
        )

        // Once sliderTop passes footerBottom or expansion reaches 1f, both clear clip completely.
        assertEquals(
            QsCollapsedBrightnessPolicy.NO_CLIP,
            QsCollapsedBrightnessPolicy.clipBottomAboveSliderPx(1225f, footerTop, footerBottom, 0.96f),
        )
        assertEquals(
            QsCollapsedBrightnessPolicy.NO_CLIP,
            QsCollapsedBrightnessPolicy.clipBottomAboveSliderPx(650f, tileTop, tileBottom, 1f),
        )
        // Guards invalid/unlaid-out views.
        assertEquals(
            QsCollapsedBrightnessPolicy.NO_CLIP,
            QsCollapsedBrightnessPolicy.clipBottomAboveSliderPx(650f, 51, 51, 0.5f),
        )
    }

    @Test fun curtainClipLineContinuouslySitsAt50PercentMidpointWithoutFrameOneJump() {
        val sliderHeight = 168

        // Continuous across [0f, 1f): no +84px step jump between expansion 0f and 0.001f.
        assertEquals(732f, QsCollapsedBrightnessPolicy.curtainClipLinePx(648f, sliderHeight, 0f), 1e-4f)
        assertEquals(732f, QsCollapsedBrightnessPolicy.curtainClipLinePx(648f, sliderHeight, 0.001f), 1e-4f)
        assertEquals(1084f, QsCollapsedBrightnessPolicy.curtainClipLinePx(1000f, sliderHeight, 0.50f), 1e-4f)
        assertEquals(1464f, QsCollapsedBrightnessPolicy.curtainClipLinePx(1380f, sliderHeight, 0.95f), 1e-4f)
        // Guards invalid slider height.
        assertEquals(648f, QsCollapsedBrightnessPolicy.curtainClipLinePx(648f, 0, 0.5f), 1e-4f)
    }

    @Test fun staleMediaAlphaRampsSmoothlyFromVisibilityThresholdWithoutPopIn() {
        assertEquals(0f, QsCollapsedBrightnessPolicy.staleMediaAlphaForExpansion(0f), 1e-4f)
        assertEquals(0f, QsCollapsedBrightnessPolicy.staleMediaAlphaForExpansion(0.30f), 1e-4f)
        // Immediately past QSImplEx's 0.30f INVISIBLE->VISIBLE flip, alpha is near-zero (zero pop-in).
        val justPast = QsCollapsedBrightnessPolicy.staleMediaAlphaForExpansion(0.31f)
        assertTrue("Expected near-zero alpha right after 0.30f, got $justPast", justPast in 0f..0.01f)
        // Midpoint of [0.30, 0.72] = 0.51 -> smoothstep(0.5) == 0.5.
        assertEquals(0.5f, QsCollapsedBrightnessPolicy.staleMediaAlphaForExpansion(0.51f), 1e-4f)
        assertEquals(1f, QsCollapsedBrightnessPolicy.staleMediaAlphaForExpansion(0.72f), 1e-4f)
        assertEquals(1f, QsCollapsedBrightnessPolicy.staleMediaAlphaForExpansion(1f), 1e-4f)
    }
}
