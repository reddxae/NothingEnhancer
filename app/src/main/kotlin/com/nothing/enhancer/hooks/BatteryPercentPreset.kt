package com.nothing.enhancer.hooks

internal enum class BatteryFontKind(val ntFontId: Int) {
    ROBOTO(1),
    INTER(2);

    companion object {
        fun fromNtFont(ntFont: Int): BatteryFontKind = if (ntFont == INTER.ntFontId) INTER else ROBOTO

        fun fromFamilyName(familyName: String?): BatteryFontKind =
            if (familyName != null && familyName.contains("inter", ignoreCase = true)) INTER else ROBOTO
    }
}

/**
 * DPI-independent horizontal optical centering profile for a single (font, charging) mode.
 *
 * - Container biases (`*BiasBodyRatio`) are fractions of the capsule body width and mirror
 *   horizontally in RTL (counterbalancing the `+` terminal cap in normal mode, or the
 *   slanted lightning bolt contour in charging mode).
 * - Glyph offsets (`singleGlyphOffsets`, `leftGlyphOffsets`, `rightGlyphOffsets`,
 *   `threeDigitGlyphOffset`) are fractions of the active `textSize`, derived from the
 *   firmware font's exact glyph widths, individual centers of mass, and outer contours.
 *   Because Western digits are always laid out LTR, glyph offsets do not flip in RTL.
 */
internal class OpticalProfile(
    val singleBiasBodyRatio: Float,
    val doubleBiasBodyRatio: Float,
    val threeDigitBiasBodyRatio: Float,
    val singleGlyphOffsets: FloatArray,
    val leftGlyphOffsets: FloatArray,
    val rightGlyphOffsets: FloatArray,
    val threeDigitGlyphOffset: Float,
) {
    init {
        require(singleGlyphOffsets.size == 10) { "singleGlyphOffsets must have 10 entries" }
        require(leftGlyphOffsets.size == 10) { "leftGlyphOffsets must have 10 entries" }
        require(rightGlyphOffsets.size == 10) { "rightGlyphOffsets must have 10 entries" }
    }
}

internal data class BatteryPercentPreset(
    val kind: BatteryFontKind,
    val fontFeatures: String,
    val normalLetterSpacing: Float,
    val threeDigitSizeScale: Float,
    val chargingSizeScale: Float,
    val threeDigitLetterSpacing: Float,
    val chargingLetterSpacing: Float,
    val normalOptics: OpticalProfile,
    val chargingOptics: OpticalProfile,
) {
    fun textSize(nativeSize: Float, threeDigits: Boolean, charging: Boolean): Float = nativeSize * when {
        charging -> chargingSizeScale
        threeDigits -> threeDigitSizeScale
        else -> NORMAL_SIZE_SCALE
    }

    fun letterSpacing(threeDigits: Boolean, charging: Boolean): Float = when {
        charging -> chargingLetterSpacing
        threeDigits -> threeDigitLetterSpacing
        else -> normalLetterSpacing
    }

    fun optics(charging: Boolean): OpticalProfile = if (charging) chargingOptics else normalOptics

    companion object {
        const val WEIGHT = 700
        const val PROPORTIONAL_FEATURES = "pnum, tnum 0"
        const val TABULAR_FEATURES = "tnum, pnum 0"
        const val NORMAL_SIZE_SCALE = 1.00f
        const val NORMAL_LETTER_SPACING = 0.01f
        const val MIN_NORMAL_MARGIN_RATIO = 0.045f
        const val MIN_CHARGING_MARGIN_RATIO = 0.038f

        // Roboto (pnum, wght=700): firmware tnum '1' has broken RSB (5.26px @ 29px), so Roboto
        // uses proportional figures with dedicated O(1) optical tables tuned for its narrow
        // serifless '1' (hard right wall) and open-left '3'/'4'/'7' contours.
        private val ROBOTO_NORMAL_OPTICS = OpticalProfile(
            singleBiasBodyRatio = -0.0045f,
            doubleBiasBodyRatio = -0.0045f,
            threeDigitBiasBodyRatio = -0.0045f,
            singleGlyphOffsets = floatArrayOf(
                +0.000f, // 0
                -0.022f, // 1: narrow, solid vertical right wall
                -0.004f, // 2
                -0.013f, // 3: open left contour
                -0.015f, // 4: open top-left diagonal
                +0.000f, // 5
                +0.008f, // 6: open top-right
                +0.007f, // 7: open bottom-right triangle
                +0.000f, // 8
                -0.006f, // 9: open bottom-left
            ),
            leftGlyphOffsets = floatArrayOf(
                +0.000f, // 0_
                +0.000f, // 1_: narrow width balances open lower-left beak
                -0.005f, // 2_
                -0.011f, // 3_: open left contour
                -0.014f, // 4_: open top-left diagonal
                -0.001f, // 5_
                +0.003f, // 6_: solid left curve
                -0.006f, // 7_: open left under top bar
                +0.000f, // 8_
                -0.004f, // 9_: open bottom-left
            ),
            rightGlyphOffsets = floatArrayOf(
                +0.000f, // _0
                -0.022f, // _1: narrow + solid right wall pulls inter-digit gap right
                -0.001f, // _2
                -0.005f, // _3
                -0.002f, // _4
                +0.004f, // _5
                +0.007f, // _6: open top-right
                -0.007f, // _7: narrower + sharp top-right corner
                +0.000f, // _8
                -0.003f, // _9
            ),
            threeDigitGlyphOffset = -0.008f,
        )

        // Roboto (pnum) in charging mode: positive bias balances the slanted left edge of the
        // lightning bolt against the solid left capsule wall, while keeping right-contour
        // corrections softer against the diagonal bolt.
        private val ROBOTO_CHARGING_OPTICS = OpticalProfile(
            singleBiasBodyRatio = +0.0235f,
            doubleBiasBodyRatio = +0.0210f,
            threeDigitBiasBodyRatio = +0.0100f,
            singleGlyphOffsets = floatArrayOf(
                +0.000f, // 0
                -0.019f, // 1
                -0.004f, // 2
                -0.011f, // 3
                -0.013f, // 4
                +0.000f, // 5
                +0.006f, // 6
                +0.003f, // 7
                +0.000f, // 8
                -0.005f, // 9
            ),
            leftGlyphOffsets = floatArrayOf(
                +0.000f, // 0_
                +0.000f, // 1_
                -0.005f, // 2_
                -0.010f, // 3_
                -0.013f, // 4_
                -0.001f, // 5_
                +0.003f, // 6_
                -0.006f, // 7_
                +0.000f, // 8_
                -0.004f, // 9_
            ),
            rightGlyphOffsets = floatArrayOf(
                +0.000f, // _0
                -0.018f, // _1
                -0.001f, // _2
                -0.004f, // _3
                -0.002f, // _4
                +0.004f, // _5
                +0.006f, // _6
                -0.004f, // _7: open bottom-right pairs softly with slanted bolt
                +0.000f, // _8
                -0.002f, // _9
            ),
            threeDigitGlyphOffset = -0.004f,
        )

        // Inter (tnum, wght=700): tabular figures provide a balanced bottom-serif '1' and uniform
        // visual rhythm across 0..100, paired with ink-bounds anchoring and O(1) optical offsets
        // for '3'/'4'/'7'/'1' contour asymmetries and the '+' terminal cap.
        private val INTER_NORMAL_OPTICS = OpticalProfile(
            singleBiasBodyRatio = -0.0045f,
            doubleBiasBodyRatio = -0.0045f,
            threeDigitBiasBodyRatio = -0.0045f,
            singleGlyphOffsets = floatArrayOf(
                +0.000f, // 0
                +0.006f, // 1 (tnum): bottom serif balances stem
                -0.004f, // 2
                -0.012f, // 3: open left contour
                -0.014f, // 4: open top-left diagonal
                +0.002f, // 5
                +0.006f, // 6: open top-right
                +0.008f, // 7: open bottom-right triangle
                +0.000f, // 8
                -0.005f, // 9: open bottom-left
            ),
            leftGlyphOffsets = floatArrayOf(
                +0.000f, // 0_
                +0.006f, // 1_ (tnum): slightly narrower left digit shifts gap left
                -0.005f, // 2_
                -0.010f, // 3_: open left contour
                -0.014f, // 4_: open top-left diagonal
                -0.001f, // 5_
                +0.002f, // 6_: solid left curve
                -0.005f, // 7_: open left under top bar
                +0.000f, // 8_
                -0.003f, // 9_
            ),
            rightGlyphOffsets = floatArrayOf(
                +0.000f, // _0
                -0.005f, // _1 (tnum): slightly narrower than 0/4/6/8/9
                -0.001f, // _2
                -0.004f, // _3
                -0.002f, // _4
                +0.004f, // _5
                +0.005f, // _6
                -0.007f, // _7: narrower + sharp top-right corner
                +0.000f, // _8
                -0.002f, // _9
            ),
            threeDigitGlyphOffset = -0.005f,
        )

        // Inter (tnum) in charging mode: positive bias centers numbers between the solid left wall
        // and the slanted lightning bolt's optical edge.
        private val INTER_CHARGING_OPTICS = OpticalProfile(
            singleBiasBodyRatio = +0.0235f,
            doubleBiasBodyRatio = +0.0210f,
            threeDigitBiasBodyRatio = +0.0100f,
            singleGlyphOffsets = floatArrayOf(
                +0.000f, // 0
                +0.005f, // 1 (tnum)
                -0.004f, // 2
                -0.011f, // 3
                -0.013f, // 4
                +0.002f, // 5
                +0.005f, // 6
                +0.003f, // 7
                +0.000f, // 8
                -0.004f, // 9
            ),
            leftGlyphOffsets = floatArrayOf(
                +0.000f, // 0_
                +0.005f, // 1_
                -0.005f, // 2_
                -0.010f, // 3_
                -0.014f, // 4_
                -0.001f, // 5_
                +0.002f, // 6_
                -0.005f, // 7_
                +0.000f, // 8_
                -0.003f, // 9_
            ),
            rightGlyphOffsets = floatArrayOf(
                +0.000f, // _0
                -0.004f, // _1 (tnum)
                -0.001f, // _2
                -0.003f, // _3
                -0.002f, // _4
                +0.004f, // _5
                +0.004f, // _6
                -0.004f, // _7
                +0.000f, // _8
                -0.002f, // _9
            ),
            threeDigitGlyphOffset = +0.000f,
        )

        val ROBOTO = BatteryPercentPreset(
            kind = BatteryFontKind.ROBOTO,
            fontFeatures = PROPORTIONAL_FEATURES,
            normalLetterSpacing = NORMAL_LETTER_SPACING,
            threeDigitSizeScale = 1.00f,
            chargingSizeScale = 1.00f,
            threeDigitLetterSpacing = -0.01f,
            chargingLetterSpacing = 0.00f,
            normalOptics = ROBOTO_NORMAL_OPTICS,
            chargingOptics = ROBOTO_CHARGING_OPTICS,
        )

        val INTER = BatteryPercentPreset(
            kind = BatteryFontKind.INTER,
            fontFeatures = TABULAR_FEATURES,
            normalLetterSpacing = 0.00f,
            threeDigitSizeScale = 0.98f,
            chargingSizeScale = 0.95f,
            threeDigitLetterSpacing = -0.02f,
            chargingLetterSpacing = -0.01f,
            normalOptics = INTER_NORMAL_OPTICS,
            chargingOptics = INTER_CHARGING_OPTICS,
        )

        fun forKind(kind: BatteryFontKind): BatteryPercentPreset = when (kind) {
            BatteryFontKind.ROBOTO -> ROBOTO
            BatteryFontKind.INTER -> INTER
        }

        fun forNtFont(ntFont: Int): BatteryPercentPreset = forKind(BatteryFontKind.fromNtFont(ntFont))
    }
}
