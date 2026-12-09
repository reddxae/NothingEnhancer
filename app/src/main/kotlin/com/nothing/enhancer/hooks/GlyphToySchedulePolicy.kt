package com.nothing.enhancer.hooks

import java.util.Calendar
import java.util.TimeZone

internal object GlyphToySchedulePolicy {
    const val DEFAULT_START_MINUTE = 8 * 60
    const val DEFAULT_END_MINUTE = 22 * 60
    const val MINUTES_PER_DAY = 24 * 60
    const val SELF_OFF_GUARD_MS = 2_000L
    const val LOW_BATTERY_DEBOUNCE_MS = 300L

    fun normalizeMinute(value: Int, fallback: Int): Int =
        if (value in 0 until MINUTES_PER_DAY) value else fallback

    fun minuteOfDay(nowMillis: Long, timeZone: TimeZone = TimeZone.getDefault()): Int {
        val calendar = Calendar.getInstance(timeZone).apply { timeInMillis = nowMillis }
        return calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)
    }

    fun isActive(nowMinute: Int, startMinute: Int, endMinute: Int): Boolean {
        val now = nowMinute.coerceIn(0, MINUTES_PER_DAY - 1)
        val start = normalizeMinute(startMinute, DEFAULT_START_MINUTE)
        val end = normalizeMinute(endMinute, DEFAULT_END_MINUTE)
        return when {
            start == end -> false
            start < end -> now in start until end
            else -> now >= start || now < end
        }
    }

    fun shouldNotifyAutoEnabled(
        nowMinute: Int,
        startMinute: Int,
        endMinute: Int,
        systemSwitchEnabled: Boolean,
        forcedOffByBattery: Boolean = false,
    ): Boolean = !systemSwitchEnabled && !forcedOffByBattery && isActive(nowMinute, startMinute, endMinute)

    fun shouldDisableScheduleOnSystemSwitchChange(
        scheduleEnabled: Boolean,
        systemSwitchEnabled: Boolean,
        forcedOffByBattery: Boolean,
        isSelfOffWrite: Boolean,
    ): Boolean = scheduleEnabled && !systemSwitchEnabled && !forcedOffByBattery && !isSelfOffWrite

    fun nextBoundaryMillis(
        nowMillis: Long,
        startMinute: Int,
        endMinute: Int,
        timeZone: TimeZone = TimeZone.getDefault(),
    ): Long? {
        val start = normalizeMinute(startMinute, DEFAULT_START_MINUTE)
        val end = normalizeMinute(endMinute, DEFAULT_END_MINUTE)
        if (start == end) return null

        var earliest = Long.MAX_VALUE
        for (target in intArrayOf(start, end)) {
            val hour = target / 60
            val minute = target % 60
            for (dayOffset in 0..2) {
                val candidate = Calendar.getInstance(timeZone).apply {
                    timeInMillis = nowMillis
                    add(Calendar.DAY_OF_YEAR, dayOffset)
                    set(Calendar.HOUR_OF_DAY, hour)
                    set(Calendar.MINUTE, minute)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                if (candidate > nowMillis && candidate < earliest) {
                    earliest = candidate
                    break
                }
            }
        }
        return if (earliest == Long.MAX_VALUE) null else earliest
    }
}
