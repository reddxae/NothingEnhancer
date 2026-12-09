package com.nothing.enhancer.hooks

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class BatteryPercentOpticsTest {
    private fun rectContour(x0: Float, y0: Float, x1: Float, y1: Float, f0: Float, f1: Float): FloatArray {
        val step = (f1 - f0) / 4f
        return floatArrayOf(
            f0, x0, y0,
            f0 + step, x1, y0,
            f0 + 2 * step, x1, y1,
            f0 + 3 * step, x0, y1,
            f1, x0, y0,
        )
    }

    private fun makeBuffer(w: Int, h: Int, draw: (Int, Int) -> Int): IntArray {
        val out = IntArray(w * h)
        for (y in 0 until h) {
            for (x in 0 until w) {
                val a = draw(x, y).coerceIn(0, 255)
                out[y * w + x] = (a shl 24) or 0x00FFFFFF
            }
        }
        return out
    }

    @Test fun presetsAreDistinctForRobotoAndInterAndTrackNtFont() {
        assertEquals(BatteryPercentPreset.ROBOTO, BatteryPercentPreset.forNtFont(1))
        assertEquals(BatteryPercentPreset.INTER, BatteryPercentPreset.forNtFont(2))
        assertEquals(BatteryPercentPreset.ROBOTO, BatteryPercentPreset.forNtFont(0))
        assertEquals(BatteryFontKind.INTER, BatteryFontKind.fromFamilyName("inter-regular-fixed"))
        assertEquals(BatteryFontKind.INTER, BatteryFontKind.fromFamilyName("Inter"))
        assertEquals(BatteryFontKind.ROBOTO, BatteryFontKind.fromFamilyName("sans-serif"))
        assertEquals(BatteryFontKind.ROBOTO, BatteryFontKind.fromFamilyName(null))

        val r = BatteryPercentPreset.ROBOTO
        val i = BatteryPercentPreset.INTER
        assertNotEquals(r, i)
        assertTrue(i.chargingSizeScale < r.chargingSizeScale)
        assertEquals(0.95f, i.chargingSizeScale, 1e-6f)
        assertTrue(i.threeDigitSizeScale < r.threeDigitSizeScale)
        assertTrue(i.chargingLetterSpacing < r.chargingLetterSpacing)
        assertTrue(i.threeDigitLetterSpacing < r.threeDigitLetterSpacing)
        assertEquals(0.00f, i.normalLetterSpacing, 1e-6f)
        assertEquals(0.01f, r.normalLetterSpacing, 1e-6f)
        assertTrue(r.fontFeatures.contains("pnum"))
        assertTrue(r.fontFeatures.contains("tnum 0"))
        assertTrue(i.fontFeatures.contains("tnum"))
        assertTrue(i.fontFeatures.contains("pnum 0"))

        // Four independent optical profiles across (Inter/Roboto x normal/charging).
        assertNotSame(i.normalOptics, i.chargingOptics)
        assertNotSame(r.normalOptics, r.chargingOptics)
        assertNotSame(i.normalOptics, r.normalOptics)
        assertNotSame(i.chargingOptics, r.chargingOptics)
        assertSame(i.normalOptics, i.optics(charging = false))
        assertSame(i.chargingOptics, i.optics(charging = true))
        assertSame(r.normalOptics, r.optics(charging = false))
        assertSame(r.chargingOptics, r.optics(charging = true))
    }

    @Test fun bodyBoundsSelectsMainCapsuleAndExcludesCap() {
        val body = rectContour(0f, 2.2f, 20f, 13.8f, 0f, 0.8f)
        val cap = rectContour(21f, 5.801f, 22f, 10.2f, 0.8f, 1f)
        val combined = body + cap
        val result = BatteryPercentOptics.bodyBounds(combined)
        assertNotNull(result)
        assertEquals(0f, result!!.left, 1e-4f)
        assertEquals(2.2f, result.top, 1e-4f)
        assertEquals(20f, result.right, 1e-4f)
        assertEquals(13.8f, result.bottom, 1e-4f)
        assertEquals(10f, result.centerX, 1e-4f)
        assertEquals(8f, result.centerY, 1e-4f)
    }

    @Test fun bodyBoundsRejectsMalformedInput() {
        assertNull(BatteryPercentOptics.bodyBounds(FloatArray(0)))
        assertNull(BatteryPercentOptics.bodyBounds(floatArrayOf(0f, 1f, 2f, 0.5f, 3f, 4f)))
        assertNull(BatteryPercentOptics.bodyBounds(floatArrayOf(0.5f, 0f, 0f, 0.2f, 10f, 0f, 1f, 10f, 10f)))
        assertNull(BatteryPercentOptics.bodyBounds(floatArrayOf(0f, Float.NaN, 0f, 0.5f, 10f, 0f, 1f, 10f, 10f)))
    }

    @Test fun visibleAlphaBoundsFindsSmallBoltInsideMostlyEmptyViewport() {
        val w = 66
        val h = 48
        val pixels = makeBuffer(w, h) { x, y ->
            if (x in 42 until 57 && y in 15 until 33) 255 else 0
        }
        val box = BatteryPercentOptics.visibleAlphaBounds(pixels, w, h)
        assertNotNull(box)
        assertEquals(42f, box!!.left, 1e-4f)
        assertEquals(15f, box.top, 1e-4f)
        assertEquals(57f, box.right, 1e-4f)
        assertEquals(33f, box.bottom, 1e-4f)
    }

    @Test fun placementCentersExactBoundsHorizontallyAndLocksCanonicalBaseline() {
        val body = BatteryPercentOptics.Box(0f, 6.6f, 60f, 41.4f)
        val canonicalCy = -10.5f
        val bounds88 = BatteryPercentOptics.Box(1.5f, -21.3f, 33.5f, 0.3f)
        val bounds39 = BatteryPercentOptics.Box(1.2f, -21.0f, 35.2f, 0.0f)
        val bounds100 = BatteryPercentOptics.Box(1.0f, -21.0f, 51.0f, 0.0f)

        val p88 = BatteryPercentOptics.place(bounds88, body, canonicalCy)!!
        val p39 = BatteryPercentOptics.place(bounds39, body, canonicalCy)!!
        val p100 = BatteryPercentOptics.place(bounds100, body, canonicalCy)!!

        val expectedY = body.centerY - canonicalCy
        assertEquals(expectedY, p88.y, 1e-4f)
        assertEquals(expectedY, p39.y, 1e-4f)
        assertEquals(expectedY, p100.y, 1e-4f)

        assertEquals(body.centerX, p88.x + bounds88.centerX, 1e-4f)
        assertEquals(body.centerX, p39.x + bounds39.centerX, 1e-4f)
        assertEquals(body.centerX, p100.x + bounds100.centerX, 1e-4f)
        assertEquals(p39.x + bounds39.left - body.left, body.right - (p39.x + bounds39.right), 1e-4f)
    }

    @Test fun opticalModelIsDpiIndependentSmoothAndDistinctAcrossAllFourModes() {
        val bodyW = 60f
        val textSize = 29f
        val presets = listOf(BatteryPercentPreset.INTER, BatteryPercentPreset.ROBOTO)

        for (preset in presets) {
            for (charging in listOf(false, true)) {
                val profile = preset.optics(charging)
                val ts = if (charging) textSize * preset.chargingSizeScale else textSize
                val offsets = FloatArray(101) { n ->
                    val dx = BatteryPercentOptics.opticalOffsetX(n.toString(), profile, ts, bodyW, rtl = false)
                    assertTrue("Non-finite offset for ${preset.kind}/chg=$charging/$n", dx.isFinite())
                    assertTrue(
                        "Offset exceeds max shift ratio for ${preset.kind}/chg=$charging/$n: $dx",
                        abs(dx) <= bodyW * BatteryPercentOptics.MAX_OPTICAL_SHIFT_RATIO + 1e-4f,
                    )
                    // DPI invariance: scaling both bodyW and textSize by 2x scales offset by exactly 2x.
                    val dx2x = BatteryPercentOptics.opticalOffsetX(n.toString(), profile, ts * 2f, bodyW * 2f, rtl = false)
                    assertEquals(dx * 2f, dx2x, 1e-4f)
                    dx
                }

                // Smoothness invariant across consecutive two-digit steps 10..99 (<= 1.25% of bodyWidth).
                for (n in 11..99) {
                    val jump = abs(offsets[n] - offsets[n - 1])
                    assertTrue(
                        "Abrupt jump ${n - 1}->$n in ${preset.kind}/chg=$charging: $jump px",
                        jump <= bodyW * 0.0125f,
                    )
                }

                // Normal mode gently counterbalances right '+' cap (< 1.2% of bodyWidth on symmetric 88);
                // Charging mode gently shifts right toward the slanted bolt contour.
                val dx88 = offsets[88]
                if (!charging) {
                    assertTrue("Expected gentle leftward cap counterbalance on 88, got $dx88", dx88 < 0f)
                    assertTrue("Cap counterbalance too aggressive on 88: $dx88", abs(dx88) < bodyW * 0.012f)
                } else {
                    assertTrue("Expected rightward bolt balance on 88⚡, got $dx88", dx88 > 0f)
                }
            }
        }

        // Roboto's narrow serifless '1' shifts single '1' and '41'/'61' further left than Inter's bottom-serif '1'.
        val roboto1 = BatteryPercentOptics.opticalOffsetX("1", BatteryPercentPreset.ROBOTO.normalOptics, textSize, bodyW)
        val inter1 = BatteryPercentOptics.opticalOffsetX("1", BatteryPercentPreset.INTER.normalOptics, textSize, bodyW)
        assertTrue("Roboto '1' ($roboto1) should shift further left than Inter tnum '1' ($inter1)", roboto1 < inter1 - 0.5f)

        val roboto41 = BatteryPercentOptics.opticalOffsetX("41", BatteryPercentPreset.ROBOTO.normalOptics, textSize, bodyW)
        val inter41 = BatteryPercentOptics.opticalOffsetX("41", BatteryPercentPreset.INTER.normalOptics, textSize, bodyW)
        assertTrue("Roboto '41' ($roboto41) should shift further left than Inter tnum '41' ($inter41)", roboto41 < inter41 - 0.3f)
    }

    @Test fun opticalPlacementClampsSafelyAndNeverClipsAcrossZeroToHundred() {
        val bodyLtr = BatteryPercentOptics.Box(0f, 6.6f, 60f, 41.4f)
        val zoneChgLtr = BatteryPercentOptics.targetZone(bodyLtr, charging = true, boltInnerEdge = 43.5f, rtl = false)!!
        val canonicalCy = -10.5f

        for (preset in listOf(BatteryPercentPreset.INTER, BatteryPercentPreset.ROBOTO)) {
            for (charging in listOf(false, true)) {
                val zone = if (charging) zoneChgLtr else bodyLtr
                val marginX = bodyLtr.width * if (charging) {
                    BatteryPercentPreset.MIN_CHARGING_MARGIN_RATIO
                } else {
                    BatteryPercentPreset.MIN_NORMAL_MARGIN_RATIO
                }
                val profile = preset.optics(charging)
                for (n in 0..100) {
                    val s = n.toString()
                    val width = when (s.length) {
                        1 -> 16f
                        2 -> if (charging) 33f else 35.5f
                        else -> if (charging) zone.width - 2f * marginX else 50.5f
                    }
                    val bounds = BatteryPercentOptics.Box(1f, -21f, 1f + width, 0f)
                    val dx = BatteryPercentOptics.opticalOffsetX(s, profile, 29f, bodyLtr.width, rtl = false)
                    val p = BatteryPercentOptics.place(bounds, zone, canonicalCy, dx, bodyLtr.width, charging)!!
                    assertTrue(p.x + bounds.left >= zone.left + marginX - 1e-4f)
                    assertTrue(p.x + bounds.right <= zone.right - marginX + 1e-4f)
                    assertTrue(p.y + bounds.top >= zone.top)
                    assertTrue(p.y + bounds.bottom <= zone.bottom)
                }
            }
        }

        // Extreme optical offsets clamp safely to MAX_OPTICAL_SHIFT_RATIO * bodyWidth.
        val bounds31 = BatteryPercentOptics.Box(0f, -21f, 28f, 0f)
        val geometric = BatteryPercentOptics.place(bounds31, bodyLtr, canonicalCy)!!
        val clamped = BatteryPercentOptics.place(
            bounds = bounds31,
            zone = bodyLtr,
            canonicalCenterY = canonicalCy,
            opticalOffsetX = -20f,
            bodyWidth = bodyLtr.width,
            charging = false,
        )!!
        assertEquals(-bodyLtr.width * BatteryPercentOptics.MAX_OPTICAL_SHIFT_RATIO, clamped.x - geometric.x, 1e-4f)
    }

    @Test fun rtlMirrorsContainerBiasWithoutFlippingLtrDigitAsymmetry() {
        val bodyW = 60f
        val textSize = 29f

        for (preset in listOf(BatteryPercentPreset.INTER, BatteryPercentPreset.ROBOTO)) {
            for (charging in listOf(false, true)) {
                val profile = preset.optics(charging)
                // Symmetric '88' has zero glyph asymmetry -> RTL offset is exact negation of LTR offset.
                val dx88Ltr = BatteryPercentOptics.opticalOffsetX("88", profile, textSize, bodyW, rtl = false)
                val dx88Rtl = BatteryPercentOptics.opticalOffsetX("88", profile, textSize, bodyW, rtl = true)
                assertEquals(-dx88Ltr, dx88Rtl, 1e-4f)

                // Asymmetric '41' keeps the same glyph-intrinsic delta relative to '88' in both LTR and RTL.
                val dx41Ltr = BatteryPercentOptics.opticalOffsetX("41", profile, textSize, bodyW, rtl = false)
                val dx41Rtl = BatteryPercentOptics.opticalOffsetX("41", profile, textSize, bodyW, rtl = true)
                assertEquals(dx41Ltr - dx88Ltr, dx41Rtl - dx88Rtl, 1e-4f)
            }
        }

        // Non-digit and invalid inputs degrade safely without crashing.
        assertEquals(
            BatteryPercentOptics.opticalOffsetX("88", BatteryPercentPreset.INTER.normalOptics, textSize, bodyW),
            BatteryPercentOptics.opticalOffsetX("?", BatteryPercentPreset.INTER.normalOptics, textSize, bodyW),
            1e-4f,
        )
        assertEquals(0f, BatteryPercentOptics.opticalOffsetX("88", BatteryPercentPreset.INTER.normalOptics, Float.NaN, bodyW), 1e-6f)
        assertEquals(0f, BatteryPercentOptics.opticalOffsetX("88", BatteryPercentPreset.INTER.normalOptics, textSize, 0f), 1e-6f)
    }

    @Test fun rtlMirroringAndChargingZonesAreExactReflections() {
        val bodyLtr = BatteryPercentOptics.Box(0f, 6.6f, 60f, 41.4f)
        val canvasW = 66f
        val canvasH = 48f
        val boltLeftLtr = 42f

        val bodyRtl = BatteryPercentOptics.mirrorBox(bodyLtr, canvasW, canvasH, mirrorX = true, mirrorY = false)
        assertEquals(6f, bodyRtl.left, 1e-4f)
        assertEquals(66f, bodyRtl.right, 1e-4f)

        val zoneLtr = BatteryPercentOptics.targetZone(bodyLtr, charging = true, boltInnerEdge = boltLeftLtr, rtl = false)!!
        val zoneRtl = BatteryPercentOptics.targetZone(bodyRtl, charging = true, boltInnerEdge = canvasW - boltLeftLtr, rtl = true)!!

        assertEquals(zoneLtr.width, zoneRtl.width, 1e-4f)
        assertEquals(canvasW - zoneLtr.right, zoneRtl.left, 1e-4f)
        assertEquals(canvasW - zoneLtr.left, zoneRtl.right, 1e-4f)
    }
}
