package com.nothing.enhancer.hooks

internal object QsCarrierGroupPolicy {
    // Midpoint of combined_qs_header_scene.xml's invisible window (frame 14..58) for shade_header_system_icons.
    const val SLOT_HIDE_THRESHOLD = 0.35f

    // Carrier group starts fading in at frame 58; enable taps once clearly visible.
    const val CLICK_ENABLE_THRESHOLD = 0.65f

    const val ACTION_MOBILE_NETWORK_LIST = "android.settings.MOBILE_NETWORK_LIST"
    const val ACTION_MANAGE_ALL_SIM_PROFILES = "android.settings.MANAGE_ALL_SIM_PROFILES_SETTINGS"
    const val ACTION_WIRELESS_SETTINGS = "android.settings.WIRELESS_SETTINGS"

    val SIM_SETTINGS_ACTIONS = listOf(
        ACTION_MOBILE_NETWORK_LIST,
        ACTION_MANAGE_ALL_SIM_PROFILES,
        ACTION_WIRELESS_SETTINGS,
    )

    fun shouldIgnoreMobileSlots(
        enabled: Boolean,
        largeScreenActive: Boolean,
        qsExpandedFraction: Float,
    ): Boolean = enabled && (largeScreenActive || qsExpandedFraction >= SLOT_HIDE_THRESHOLD)

    fun shouldEnableCarrierClicks(
        enabled: Boolean,
        largeScreenActive: Boolean,
        qsExpandedFraction: Float,
    ): Boolean = enabled && (largeScreenActive || qsExpandedFraction >= CLICK_ENABLE_THRESHOLD)

    fun resolveCarrierIconVisible(
        enabled: Boolean,
        baseVisible: Boolean,
        isSingleCarrier: Boolean,
    ): Boolean = if (enabled) baseVisible else (!isSingleCarrier && baseVisible)

    fun resolveSimSettingsAction(canResolve: (String) -> Boolean): String =
        SIM_SETTINGS_ACTIONS.firstOrNull(canResolve) ?: ACTION_WIRELESS_SETTINGS

    fun computeIgnoredSlotList(
        baseCarrierSlots: List<String>,
        stackedMobileSlot: String?,
    ): List<String> {
        val result = ArrayList<String>(baseCarrierSlots.size + 1)
        for (slot in baseCarrierSlots) {
            if (slot.isNotBlank() && slot !in result) result.add(slot)
        }
        if (result.isEmpty()) result.add("mobile")
        if (!stackedMobileSlot.isNullOrBlank() && stackedMobileSlot !in result) {
            result.add(stackedMobileSlot)
        }
        return result
    }

    fun computeCarrierStartPaddingPx(
        scaledClockWidthPx: Int,
        gapPx: Int,
        containerWidthPx: Int,
        minCarrierWidthPx: Int,
    ): Int {
        val desired = (scaledClockWidthPx + gapPx).coerceAtLeast(0)
        if (containerWidthPx <= 0 || minCarrierWidthPx <= 0) return desired
        val maxAllowed = (containerWidthPx - minCarrierWidthPx).coerceAtLeast(0)
        return desired.coerceAtMost(maxAllowed)
    }

    fun widestClockSample(
        currentText: CharSequence?,
        widestDigit: String,
        showSeconds: Boolean,
    ): String {
        val pair = widestDigit + widestDigit
        val raw = currentText?.toString().orEmpty()
        if (raw.isBlank() || raw.none { it.isDigit() }) {
            return if (showSeconds) "$pair:$pair:$pair" else "$pair:$pair"
        }
        val sb = StringBuilder(raw.length + 4)
        for (ch in raw) {
            if (ch.isDigit()) sb.append(widestDigit) else sb.append(ch)
        }
        // Reserve width for 2-digit hour in 12h format (e.g., "9:05" -> "88:88").
        val firstDigit = sb.indexOfFirst { it.isDigit() }
        if (firstDigit >= 0 && firstDigit + 1 < sb.length && !sb[firstDigit + 1].isDigit()) {
            sb.insert(firstDigit, widestDigit)
        }
        // Normalize seconds segment to match showSeconds even before Clock updates its text.
        val colonCount = sb.count { it == ':' }
        if (showSeconds && colonCount == 1) {
            val lastDigit = sb.indexOfLast { it.isDigit() }
            if (lastDigit >= 0) sb.insert(lastDigit + 1, ":$pair")
        } else if (!showSeconds && colonCount >= 2) {
            val secondColon = sb.indexOf(':', sb.indexOf(':') + 1)
            if (secondColon >= 0) {
                var end = secondColon + 1
                while (end < sb.length && sb[end].isDigit()) end++
                sb.delete(secondColon, end)
            }
        }
        return sb.toString()
    }
}
