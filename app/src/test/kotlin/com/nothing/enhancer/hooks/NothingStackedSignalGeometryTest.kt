package com.nothing.enhancer.hooks

import com.nothing.enhancer.hooks.NothingStackedSignalGeometry.Signal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.max
import kotlin.math.roundToInt

class NothingStackedSignalGeometryTest {
    @Test fun phone4aReferenceHasAscendingTopAndFlatBottom() {
        val layout = NothingStackedSignalGeometry.layout(Signal(4, 3), Signal(4, 2), 14f, false) { it * 1.2f }
        val bottom = layout.bars.filterIndexed { index, _ -> index % 2 == 0 }
        val top = layout.bars.filterIndexed { index, _ -> index % 2 == 1 }
        assertEquals(4, top.size)
        assertEquals(4, bottom.size)
        assertEquals(listOf(true, true, true, false), top.map { it.active })
        assertEquals(listOf(true, true, false, false), bottom.map { it.active })
        assertEquals(5.76f, top[0].top, 0.001f)
        assertEquals(3.78f, top[1].top, 0.001f)
        assertEquals(1.80f, top[2].top, 0.001f)
        assertEquals(0f, top[3].top, 0.001f)
        assertEquals(10.64f, bottom[0].top, 0.001f)
        assertEquals(13.28f, bottom[0].bottom, 0.001f)
        assertEquals(2.445f, top[0].right, 0.001f)
        bottom.forEachIndexed { index, bar ->
            assertEquals(bottom[0].top, bar.top, 0f)
            assertEquals(bottom[0].bottom, bar.bottom, 0f)
            assertEquals(top[index].left, bar.left, 0f)
        }
    }

    @Test fun allLevelsAndMixedScalesKeepEachSimsOwnColumns() {
        for (primary in 4..5) for (secondary in 4..5)
            for (pLevel in 0..primary) for (sLevel in 0..secondary)
                for (density in listOf(1f, 1.2f, 2.625f, 2.75f, 3f, 4f)) {
                    val height = (12f * density).roundToInt().toFloat()
                    val layout = NothingStackedSignalGeometry.layout(Signal(primary, pLevel),
                        Signal(secondary, sLevel), height, false) { it * density }
                    assertEquals(primary + secondary, layout.bars.size)
                    assertEquals(pLevel + sLevel, layout.bars.count { it.active })
                    val width = NothingStackedSignalGeometry.profile(max(primary, secondary)).width * density
                    layout.bars.forEach { bar ->
                        assertTrue(bar.left >= 0f && bar.right <= width + 0.001f)
                        assertTrue(bar.right > bar.left && bar.bottom > bar.top)
                        assertTrue(bar.top >= 0f && bar.bottom <= height)
                    }
                }
    }

    @Test fun primaryErrorMarkerFitsInsideLastColumnWithoutExpandingWidth() {
        for (bars in 4..5) for (density in listOf(1f, 1.2f, 2.75f, 4f)) {
            val height = 12f * density
            val layout = NothingStackedSignalGeometry.layout(Signal(bars, 0), Signal(bars, 2),
                height, true) { it * density }
            val marker = requireNotNull(layout.exclamation)
            val profile = NothingStackedSignalGeometry.profile(bars)
            val contentWidth = profile.contentWidth * density
            val totalWidth = profile.width * density
            val lastTopBar = layout.bars.last()
            val prevTopBar = layout.bars[layout.bars.size - 3]
            // Exclamation mark stays strictly inside the last bar's column (no overflow past contentWidth/totalWidth)
            assertTrue(marker.stem.left >= lastTopBar.left - 0.001f)
            assertTrue(marker.stem.right <= lastTopBar.right + 0.001f)
            assertTrue(marker.stem.right <= contentWidth + 0.001f)
            assertTrue(contentWidth < totalWidth)
            // Cutout clears the full width of the last column without touching the previous column
            assertTrue(marker.cutout.left <= lastTopBar.left)
            assertTrue(marker.cutout.left > prevTopBar.right)
            assertTrue(marker.cutout.right >= lastTopBar.right)
            assertTrue(marker.cutout.top < marker.stem.top)
            assertTrue(marker.stem.bottom < marker.y - marker.radius)
            assertEquals(lastTopBar.left + (lastTopBar.right - lastTopBar.left) / 2f, marker.x, 0.001f)
        }
    }
}
