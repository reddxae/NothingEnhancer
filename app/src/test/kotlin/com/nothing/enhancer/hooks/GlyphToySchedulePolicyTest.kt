package com.nothing.enhancer.hooks

import org.junit.Assert.*
import org.junit.Test
import java.util.Calendar
import java.util.TimeZone

class GlyphToySchedulePolicyTest {
    @Test fun daytimeWindowIncludesStartAndExcludesEnd() {
        val start = 8 * 60
        val end = 22 * 60
        assertFalse(GlyphToySchedulePolicy.isActive(7 * 60 + 59, start, end))
        assertTrue(GlyphToySchedulePolicy.isActive(8 * 60, start, end))
        assertTrue(GlyphToySchedulePolicy.isActive(15 * 60 + 30, start, end))
        assertTrue(GlyphToySchedulePolicy.isActive(21 * 60 + 59, start, end))
        assertFalse(GlyphToySchedulePolicy.isActive(22 * 60, start, end))
        assertFalse(GlyphToySchedulePolicy.isActive(0, start, end))
    }

    @Test fun overnightWrapWindowSpansMidnightCleanly() {
        val start = 22 * 60
        val end = 7 * 60
        assertFalse(GlyphToySchedulePolicy.isActive(21 * 60 + 59, start, end))
        assertTrue(GlyphToySchedulePolicy.isActive(22 * 60, start, end))
        assertTrue(GlyphToySchedulePolicy.isActive(23 * 60 + 59, start, end))
        assertTrue(GlyphToySchedulePolicy.isActive(0, start, end))
        assertTrue(GlyphToySchedulePolicy.isActive(6 * 60 + 59, start, end))
        assertFalse(GlyphToySchedulePolicy.isActive(7 * 60, start, end))
        assertFalse(GlyphToySchedulePolicy.isActive(12 * 60, start, end))
    }

    @Test fun equalStartAndEndProducesNoWindowAndNoBoundary() {
        assertFalse(GlyphToySchedulePolicy.isActive(8 * 60, 8 * 60, 8 * 60))
        val utc = TimeZone.getTimeZone("UTC")
        assertNull(GlyphToySchedulePolicy.nextBoundaryMillis(1_700_000_000_000L, 480, 480, utc))
    }

    @Test fun normalizeMinuteRejectsOutOfRangeValues() {
        assertEquals(0, GlyphToySchedulePolicy.normalizeMinute(0, 480))
        assertEquals(1439, GlyphToySchedulePolicy.normalizeMinute(1439, 480))
        assertEquals(480, GlyphToySchedulePolicy.normalizeMinute(-1, 480))
        assertEquals(1320, GlyphToySchedulePolicy.normalizeMinute(1440, 1320))
    }

    @Test fun nextBoundaryMillisFindsStrictlyNextBoundaryAndCrossesMidnight() {
        val utc = TimeZone.getTimeZone("UTC")
        fun at(day: Int, hour: Int, min: Int, sec: Int = 0): Long = Calendar.getInstance(utc).apply {
            set(2026, Calendar.NOVEMBER, day, hour, min, sec)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        assertEquals(at(27, 8, 0), GlyphToySchedulePolicy.nextBoundaryMillis(at(27, 7, 30), 8 * 60, 22 * 60, utc))
        assertEquals(at(27, 22, 0), GlyphToySchedulePolicy.nextBoundaryMillis(at(27, 8, 0), 8 * 60, 22 * 60, utc))
        assertEquals(at(28, 8, 0), GlyphToySchedulePolicy.nextBoundaryMillis(at(27, 22, 0), 8 * 60, 22 * 60, utc))
        assertEquals(at(28, 7, 0), GlyphToySchedulePolicy.nextBoundaryMillis(at(27, 23, 15), 22 * 60, 7 * 60, utc))
    }

    @Test fun nextBoundaryMillisHandlesDstTransitionWithoutLooping() {
        val tz = TimeZone.getTimeZone("America/New_York")
        val beforeDst = Calendar.getInstance(tz).apply {
            set(2026, Calendar.MARCH, 8, 1, 30, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val next = GlyphToySchedulePolicy.nextBoundaryMillis(beforeDst, 2 * 60 + 30, 22 * 60, tz)
        assertNotNull(next)
        assertTrue(next!! > beforeDst)
    }

    @Test fun autoEnabledToastNotifiesOnlyWhenSystemSwitchWasOffInsideActiveWindow() {
        val start = 8 * 60
        val end = 22 * 60
        // System switch OFF + inside active window -> auto-enabled -> notify.
        assertTrue(GlyphToySchedulePolicy.shouldNotifyAutoEnabled(12 * 60, start, end, systemSwitchEnabled = false))
        // System switch already ON -> no auto-enable -> do not notify.
        assertFalse(GlyphToySchedulePolicy.shouldNotifyAutoEnabled(12 * 60, start, end, systemSwitchEnabled = true))
        // Outside active window -> schedule keeps it OFF -> do not notify.
        assertFalse(GlyphToySchedulePolicy.shouldNotifyAutoEnabled(2 * 60, start, end, systemSwitchEnabled = false))
        // Forced off by battery -> hook skips turning it ON -> do not notify.
        assertFalse(
            GlyphToySchedulePolicy.shouldNotifyAutoEnabled(
                12 * 60,
                start,
                end,
                systemSwitchEnabled = false,
                forcedOffByBattery = true,
            ),
        )
    }

    @Test fun scheduleAutoDisablesOnlyOnManualUserTurnOff() {
        // User turned off Always-on Glyph Toy while schedule was enabled -> auto-disable schedule.
        assertTrue(
            GlyphToySchedulePolicy.shouldDisableScheduleOnSystemSwitchChange(
                scheduleEnabled = true,
                systemSwitchEnabled = false,
                forcedOffByBattery = false,
                isSelfOffWrite = false,
            ),
        )
        // Schedule itself turned off Always-on Glyph Toy -> keep schedule enabled.
        assertFalse(
            GlyphToySchedulePolicy.shouldDisableScheduleOnSystemSwitchChange(
                scheduleEnabled = true,
                systemSwitchEnabled = false,
                forcedOffByBattery = false,
                isSelfOffWrite = true,
            ),
        )
        // LowBatteryHelper turned off Always-on Glyph Toy -> keep schedule enabled.
        assertFalse(
            GlyphToySchedulePolicy.shouldDisableScheduleOnSystemSwitchChange(
                scheduleEnabled = true,
                systemSwitchEnabled = false,
                forcedOffByBattery = true,
                isSelfOffWrite = false,
            ),
        )
        // System switch is ON -> keep schedule enabled.
        assertFalse(
            GlyphToySchedulePolicy.shouldDisableScheduleOnSystemSwitchChange(
                scheduleEnabled = true,
                systemSwitchEnabled = true,
                forcedOffByBattery = false,
                isSelfOffWrite = false,
            ),
        )
        // Schedule already disabled -> nothing to disable.
        assertFalse(
            GlyphToySchedulePolicy.shouldDisableScheduleOnSystemSwitchChange(
                scheduleEnabled = false,
                systemSwitchEnabled = false,
                forcedOffByBattery = false,
                isSelfOffWrite = false,
            ),
        )
    }
}
