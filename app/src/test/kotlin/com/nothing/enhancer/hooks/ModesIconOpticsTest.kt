package com.nothing.enhancer.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ModesIconOpticsTest {
    @Test fun findsOpaqueBoundsAndIgnoresTransparentMargins() {
        val pixels = IntArray(16 * 16)
        for (y in 3..12) for (x in 5..10) {
            pixels[y * 16 + x] = (0xff shl 24) or 0xffffff
        }
        val bounds = ModesIconOptics.findOpaqueBounds(pixels, 16, 16)
        assertEquals(ModesIconOptics.Bounds(5, 3, 10, 12), bounds)
    }

    @Test fun returnsNullForFullyTransparentIcon() {
        assertNull(ModesIconOptics.findOpaqueBounds(IntArray(16 * 16), 16, 16))
    }

    @Test fun squareIconNormalizesTo36pxHeightAnd38pxWidthAt46pxCanvas() {
        val bounds = ModesIconOptics.Bounds(10, 10, 85, 85) // 76x76
        val placement = ModesIconOptics.computePlacement(bounds, 46)
        assertEquals(38, placement.width)
        assertEquals(46, placement.height)
        assertEquals(36f / 76f, placement.scale, 0.0001f)
        // Mapped center lands on (width/2, 22.5) -> screen cy=85.0
        val mappedCenterX = ((bounds.minX + bounds.maxX + 1) / 2f) * placement.scale + placement.translateX
        val mappedCenterY = ((bounds.minY + bounds.maxY + 1) / 2f) * placement.scale + placement.translateY
        assertEquals(19f, mappedCenterX, 0.001f)
        assertEquals(22.5f, mappedCenterY, 0.001f)
    }

    @Test fun wideIconCapsVisualWidthAt44pxAndKeeps1pxSideGuards() {
        val bounds = ModesIconOptics.Bounds(4, 24, 91, 71) // 88x48 wide icon
        val placement = ModesIconOptics.computePlacement(bounds, 46)
        assertEquals(46, placement.width)
        assertEquals(46, placement.height)
        assertEquals(44f / 88f, placement.scale, 0.0001f)
        val mappedLeft = bounds.minX * placement.scale + placement.translateX
        val mappedRight = (bounds.maxX + 1) * placement.scale + placement.translateX
        assertEquals(1f, mappedLeft, 0.001f)
        assertEquals(45f, mappedRight, 0.001f)
        assertNotNull(placement)
    }

    @Test fun probeSizePreservesNonSquareAspectRatio() {
        assertEquals(ModesIconOptics.ProbeSize(96, 96), ModesIconOptics.computeProbeSize(24, 24))
        assertEquals(ModesIconOptics.ProbeSize(96, 96), ModesIconOptics.computeProbeSize(-1, -1))
        assertEquals(ModesIconOptics.ProbeSize(69, 96), ModesIconOptics.computeProbeSize(33, 46))
        assertEquals(ModesIconOptics.ProbeSize(96, 64), ModesIconOptics.computeProbeSize(24, 16))
    }
}
