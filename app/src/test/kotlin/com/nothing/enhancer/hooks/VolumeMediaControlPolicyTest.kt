package com.nothing.enhancer.hooks

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VolumeMediaControlPolicyTest {
    @Test fun defaultsAndNormalizationMapVolumeUpToNextAndDownToPrevious() {
        assertEquals(VolumeMediaAction.NEXT, VolumeMediaControlPolicy.actionForSetting(SettingKeys.VOLUME_MEDIA_UP, null))
        assertEquals(VolumeMediaAction.NEXT, VolumeMediaControlPolicy.actionForSetting(SettingKeys.VOLUME_MEDIA_UP, "invalid"))
        assertEquals(VolumeMediaAction.PREVIOUS, VolumeMediaControlPolicy.actionForSetting(SettingKeys.VOLUME_MEDIA_UP, "previous"))
        assertEquals(VolumeMediaAction.SKIP_PREVIOUS, VolumeMediaControlPolicy.actionForSetting(SettingKeys.VOLUME_MEDIA_UP, "skip_previous"))
        assertEquals(VolumeMediaAction.PREVIOUS, VolumeMediaControlPolicy.actionForSetting(SettingKeys.VOLUME_MEDIA_DOWN, null))
        assertEquals(VolumeMediaAction.PREVIOUS, VolumeMediaControlPolicy.actionForSetting(SettingKeys.VOLUME_MEDIA_DOWN, "invalid"))
        assertEquals(VolumeMediaAction.NEXT, VolumeMediaControlPolicy.actionForSetting(SettingKeys.VOLUME_MEDIA_DOWN, "next"))
        assertEquals(VolumeMediaAction.SKIP_PREVIOUS, VolumeMediaControlPolicy.actionForSetting(SettingKeys.VOLUME_MEDIA_DOWN, "skip_previous"))
    }

    @Test fun eligibilityChecksScreenOffNormalAudioAndNoAlarm() {
        assertTrue(VolumeMediaControlPolicy.isVolumeKey(VolumeMediaControlPolicy.KEYCODE_VOLUME_UP))
        assertTrue(VolumeMediaControlPolicy.isVolumeKey(VolumeMediaControlPolicy.KEYCODE_VOLUME_DOWN))
        assertFalse(VolumeMediaControlPolicy.isVolumeKey(26))

        assertTrue(VolumeMediaControlPolicy.isMediaControllable(false, 0, true, false, false))
        assertTrue(VolumeMediaControlPolicy.isMediaControllable(false, 0, false, true, false))
        assertFalse(VolumeMediaControlPolicy.isMediaControllable(true, 0, true, false, false))
        assertFalse(VolumeMediaControlPolicy.isMediaControllable(false, 2, true, false, false))
        assertFalse(VolumeMediaControlPolicy.isMediaControllable(false, 1, true, false, false))
        assertFalse(VolumeMediaControlPolicy.isMediaControllable(false, 0, false, false, false))
        assertFalse(VolumeMediaControlPolicy.isMediaControllable(false, 0, true, false, true))

        assertTrue(VolumeMediaControlPolicy.isEligibleEventFlags(0))
        assertFalse(VolumeMediaControlPolicy.isEligibleEventFlags(VolumeMediaControlPolicy.FLAG_FALLBACK))
        assertFalse(VolumeMediaControlPolicy.isEligibleEventFlags(VolumeMediaControlPolicy.FLAG_VIRTUAL_HARD_KEY))
    }
}
