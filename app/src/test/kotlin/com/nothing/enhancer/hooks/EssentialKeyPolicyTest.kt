package com.nothing.enhancer.hooks

import org.junit.Assert.*
import org.junit.Test

class EssentialKeyPolicyTest {
    @Test fun actionValuesAreStrictAndAppSelectionIsAtomic() {
        assertEquals(12, EssentialAction.entries.size)
        for (action in EssentialAction.entries.filter { it != EssentialAction.LAUNCH })
            assertEquals(action, EssentialBinding.parse(action.value).action)
        for (invalid in listOf(
            null, "", "launch", "launch:", "launch:com.example/a", "launch:com.example?x",
            "launch:com.example\n", "launch:com.example@0", "launch:com.example@-1",
            "launch:com.example@abc", "launch:com.example@10@20", "launch:com.example@1000000", "unknown",
        )) {
            assertEquals(EssentialAction.NONE, EssentialBinding.parse(invalid).action)
        }
        val app = EssentialBinding.parse(EssentialBinding.launch("com.example.player"))
        assertEquals(EssentialAction.LAUNCH, app.action)
        assertEquals("com.example.player", app.packageName)
        assertNull(app.userId)
        assertEquals(0, app.profileUserId)
        assertEquals("launch:com.example.player", app.value())
        assertEquals("launch:com.example.player", EssentialBinding.launch("com.example.player", 0))

        val workApp = EssentialBinding.parse(EssentialBinding.launch("com.example.player", 10))
        assertEquals(EssentialAction.LAUNCH, workApp.action)
        assertEquals("com.example.player", workApp.packageName)
        assertEquals(10, workApp.userId)
        assertEquals(10, workApp.profileUserId)
        assertEquals("launch:com.example.player@10", workApp.value())
        assertTrue(workApp.matchesApp("com.example.player", 10))
        assertFalse(workApp.matchesApp("com.example.player", 0))
        assertTrue(app.matchesApp("com.example.player", 0))
        assertFalse(app.matchesApp("com.example.player", 10))
    }

    @Test fun staleBindingCleanerPrunesOnlyRemovedAppsAcrossAllGesturesAndProfiles() {
        val stored = mapOf(
            SettingKeys.ESSENTIAL_KEY_SINGLE to "launch:com.example.personal",
            SettingKeys.ESSENTIAL_KEY_DOUBLE to "launch:com.example.removed",
            SettingKeys.ESSENTIAL_KEY_TRIPLE to "launch:com.example.personal@10",
            SettingKeys.ESSENTIAL_KEY_LONG to "flashlight",
        )
        assertEquals(
            listOf(SettingKeys.ESSENTIAL_KEY_DOUBLE),
            EssentialBindingCleaner.staleGestureKeys(stored, "com.example.removed", 0) { _, _ -> false },
        )
        assertEquals(
            listOf(SettingKeys.ESSENTIAL_KEY_TRIPLE),
            EssentialBindingCleaner.staleGestureKeys(stored, "com.example.personal", 10) { pkg, uid ->
                !(pkg == "com.example.personal" && uid == 10)
            },
        )
        assertEquals(
            listOf(SettingKeys.ESSENTIAL_KEY_DOUBLE, SettingKeys.ESSENTIAL_KEY_TRIPLE),
            EssentialBindingCleaner.staleGestureKeys(stored) { pkg, uid ->
                pkg == "com.example.personal" && uid == 0
            },
        )
    }

    @Test fun assistantPolicyAndCleanerResetAssistBindingsWhenAssistantRemoved() {
        assertFalse(EssentialAssistantPolicy.hasConfiguredComponent(null))
        assertFalse(EssentialAssistantPolicy.hasConfiguredComponent(""))
        assertFalse(EssentialAssistantPolicy.hasConfiguredComponent("   "))
        assertFalse(EssentialAssistantPolicy.hasConfiguredComponent("com.google.android.googlequicksearchbox"))
        assertFalse(EssentialAssistantPolicy.hasConfiguredComponent("/.AssistActivity"))
        assertFalse(EssentialAssistantPolicy.hasConfiguredComponent("com.example/"))
        assertFalse(EssentialAssistantPolicy.hasConfiguredComponent("com.example/a/b"))
        assertTrue(
            EssentialAssistantPolicy.hasConfiguredComponent(
                "com.google.android.googlequicksearchbox/com.google.android.voiceinteraction.GsaVoiceInteractionService",
            ),
        )
        assertTrue(EssentialAssistantPolicy.hasConfiguredComponent("com.example/.AssistActivity"))

        val stored = mapOf(
            SettingKeys.ESSENTIAL_KEY_SINGLE to "assist",
            SettingKeys.ESSENTIAL_KEY_DOUBLE to "launch:com.example.personal",
            SettingKeys.ESSENTIAL_KEY_LONG to "assist",
        )
        assertEquals(
            emptyList<String>(),
            EssentialBindingCleaner.staleGestureKeys(stored, isAssistantAvailable = { true }) { _, _ -> true },
        )
        assertEquals(
            listOf(SettingKeys.ESSENTIAL_KEY_SINGLE, SettingKeys.ESSENTIAL_KEY_LONG),
            EssentialBindingCleaner.staleGestureKeys(stored, isAssistantAvailable = { false }) { _, _ -> true },
        )
        assertEquals(
            listOf(SettingKeys.ESSENTIAL_KEY_SINGLE, SettingKeys.ESSENTIAL_KEY_LONG),
            EssentialBindingCleaner.staleGestureKeys(
                stored = stored,
                targetAction = EssentialAction.ASSIST,
                isAssistantAvailable = { false },
            ) { _, _ -> false },
        )
    }
    @Test fun onlyVerifiedEssentialKeyMatchesAndRingerHasAllThreeModes() {
        for (key in listOf(0, 24, 25, 26, 85, 120, 264, 265)) for (scan in listOf(0, 143, 249, 250, 251))
            assertEquals((key == 0 || key == 265) && scan == 250, EssentialKeyPolicy.matches(key, scan))
        assertEquals(1, EssentialKeyPolicy.nextRingerMode(2))
        assertEquals(0, EssentialKeyPolicy.nextRingerMode(1))
        assertEquals(2, EssentialKeyPolicy.nextRingerMode(0))
    }
    @Test fun stockAndDebloatedEssentialKeyUseTheSamePhysicalButton() {
        assertTrue(EssentialKeyPolicy.matches(0, 250))
        assertTrue(EssentialKeyPolicy.matches(265, 250))
        assertFalse(EssentialKeyPolicy.matches(265, 0))
        assertFalse(EssentialKeyPolicy.matches(265, 251))
        assertFalse(EssentialKeyPolicy.matches(26, 250))
    }
    @Test fun releaseStaysOwnedWhenDisabledMidPress() {
        val owner = EssentialKeyOwnership()
        assertTrue(owner.capture(0, 100, 0, true))
        assertTrue(owner.capture(0, 100, 1, false))
        assertTrue(owner.capture(1, 100, 0, false))
        assertFalse(owner.capture(1, 100, 0, true))
        assertFalse(owner.capture(0, 200, 0, false))
        assertFalse(owner.capture(0, 200, 1, true))
        assertFalse(owner.capture(1, 200, 0, true))
        assertTrue(owner.capture(0, 300, 0, true))
        assertTrue(owner.capture(1, 300, 0, true))
    }
    @Test fun callFeedbackIsFirstActiveAndFinalDisconnectOnly() {
        for (waiting in listOf(1, 2, 3, 4, 10, 11, 12, 13)) {
            val call = CallHapticSession(0)
            assertEquals(0, call.update(waiting))
            assertEquals(1, call.update(5))
            assertEquals(0, call.update(5))
            assertEquals(0, call.update(6))
            assertEquals(0, call.update(5))
            assertEquals(0, call.update(9))
            assertEquals(2, call.update(7))
            assertEquals(0, call.update(7))
        }
        for (start in listOf(0, 1, 2, 3, 4, 9)) assertEquals(0, CallHapticSession(start).update(7))
        for (start in listOf(5, 6)) {
            assertEquals(0, CallHapticSession(start).update(5))
            assertEquals(2, CallHapticSession(start).update(7))
        }
    }

    @Test fun mediaActionClassificationAndHapticNoticeFollowToggleAndGestures() {
        val mediaActions = setOf(
            EssentialAction.PLAY_PAUSE,
            EssentialAction.NEXT,
            EssentialAction.PREVIOUS,
            EssentialAction.SKIP_PREVIOUS,
        )
        for (action in EssentialAction.entries) {
            assertEquals(action in mediaActions, action.isMediaAction)
        }

        assertFalse(EssentialKeyPolicy.shouldShowMediaHapticNotice(emptyMap<String, Any>()))
        assertFalse(EssentialKeyPolicy.shouldShowMediaHapticNotice(mapOf(
            SettingKeys.ESSENTIAL_KEY_HAPTIC to false,
            SettingKeys.ESSENTIAL_KEY_SINGLE to "play_pause",
        )))

        assertFalse(EssentialKeyPolicy.shouldShowMediaHapticNotice(mapOf(
            SettingKeys.ESSENTIAL_KEY_HAPTIC to true,
            SettingKeys.ESSENTIAL_KEY_SINGLE to "flashlight",
            SettingKeys.ESSENTIAL_KEY_DOUBLE to "screenshot",
            SettingKeys.ESSENTIAL_KEY_TRIPLE to "launch:com.example.music",
            SettingKeys.ESSENTIAL_KEY_LONG to "ringer",
        )))

        for (gesture in EssentialGesture.entries) {
            for (action in mediaActions) {
                assertTrue(EssentialKeyPolicy.shouldShowMediaHapticNotice(mapOf(
                    SettingKeys.ESSENTIAL_KEY_HAPTIC to true,
                    gesture.key to action.value,
                )))
            }
        }

        val twoMedia = mutableMapOf<String, Any>(
            SettingKeys.ESSENTIAL_KEY_HAPTIC to true,
            SettingKeys.ESSENTIAL_KEY_DOUBLE to "next",
            SettingKeys.ESSENTIAL_KEY_LONG to "skip_previous",
        )
        assertTrue(EssentialKeyPolicy.shouldShowMediaHapticNotice(twoMedia))
        twoMedia[SettingKeys.ESSENTIAL_KEY_DOUBLE] = "none"
        assertTrue(EssentialKeyPolicy.shouldShowMediaHapticNotice(twoMedia))
        twoMedia[SettingKeys.ESSENTIAL_KEY_LONG] = "flashlight"
        assertFalse(EssentialKeyPolicy.shouldShowMediaHapticNotice(twoMedia))

        twoMedia[SettingKeys.ESSENTIAL_KEY_SINGLE] = "previous"
        twoMedia[SettingKeys.ESSENTIAL_KEY_HAPTIC] = false
        assertFalse(EssentialKeyPolicy.shouldShowMediaHapticNotice(twoMedia))
        twoMedia[SettingKeys.ESSENTIAL_KEY_HAPTIC] = true
        assertTrue(EssentialKeyPolicy.shouldShowMediaHapticNotice(twoMedia))
    }
}
