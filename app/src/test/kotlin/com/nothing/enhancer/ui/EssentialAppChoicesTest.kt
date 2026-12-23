package com.nothing.enhancer.ui

import com.nothing.enhancer.hooks.EssentialAction
import com.nothing.enhancer.hooks.EssentialBinding
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EssentialAppChoicesTest {
    @Test
    fun sortPlacesPersonalBeforeWorkProfilesAndSortsByLabel() {
        val sorted = sortAppChoices(
            listOf(
                EssentialAppChoice("com.work.alpha", 10, "Alpha", "Work profile"),
                EssentialAppChoice("com.personal.z", null, "zeta", null),
                EssentialAppChoice("com.clone.a", 999, "App", "Clone"),
                EssentialAppChoice("com.personal.b", null, "Beta", null),
                EssentialAppChoice("com.personal.a", null, "alpha", null),
                EssentialAppChoice("com.work.beta", 10, "beta", "Work profile"),
            ),
        )

        assertEquals(
            listOf(
                "com.personal.a@0",
                "com.personal.b@0",
                "com.personal.z@0",
                "com.work.alpha@10",
                "com.work.beta@10",
                "com.clone.a@999",
            ),
            sorted.map { it.itemKey },
        )
    }

    @Test
    fun groupOmitsHeadersForSingleProfileAndSplitsMultipleProfiles() {
        val personalOnly = listOf(
            EssentialAppChoice("com.a", null, "A", null),
            EssentialAppChoice("com.b", null, "B", null),
        )
        val singleGroups = groupAppChoices(personalOnly)
        assertEquals(1, singleGroups.size)
        assertNull(singleGroups[0].first)
        assertEquals(2, singleGroups[0].second.size)

        val multiProfile = sortAppChoices(
            personalOnly + EssentialAppChoice("com.work.a", 10, "Work A", "Work profile"),
        )
        val multiGroups = groupAppChoices(multiProfile)
        assertEquals(2, multiGroups.size)
        assertEquals(null to null, multiGroups[0].first)
        assertEquals(10 to "Work profile", multiGroups[1].first)
    }

    @Test
    fun initialScrollIndexStartsAtTopUnlessLaunchActionSelected() {
        val grouped = groupAppChoices(
            sortAppChoices(
                listOf(
                    EssentialAppChoice("com.p.a", null, "A", null),
                    EssentialAppChoice("com.p.b", null, "B", null),
                    EssentialAppChoice("com.p.c", null, "C", null),
                    EssentialAppChoice("com.w.a", 10, "WA", "Work profile"),
                    EssentialAppChoice("com.w.b", 10, "WB", "Work profile"),
                ),
            ),
        )

        assertEquals(0, initialAppScrollIndex(grouped, EssentialBinding(EssentialAction.NONE)))
        assertEquals(0, initialAppScrollIndex(grouped, EssentialBinding(EssentialAction.FLASHLIGHT)))
        assertEquals(0, initialAppScrollIndex(grouped, EssentialBinding(EssentialAction.LAUNCH, "com.p.a", null)))
        assertEquals(1, initialAppScrollIndex(grouped, EssentialBinding(EssentialAction.LAUNCH, "com.p.b", null)))
        assertEquals(4, initialAppScrollIndex(grouped, EssentialBinding(EssentialAction.LAUNCH, "com.w.a", 10)))
        assertEquals(5, initialAppScrollIndex(grouped, EssentialBinding(EssentialAction.LAUNCH, "com.w.b", 10)))
        assertEquals(0, initialAppScrollIndex(grouped, EssentialBinding(EssentialAction.LAUNCH, "com.missing", null)))
    }

    @Test
    fun filterMatchesLabelAndPackageCaseInsensitively() {
        val apps = listOf(
            EssentialAppChoice("com.example.camera", null, "Camera", null),
            EssentialAppChoice("org.telegram.messenger", 10, "Telegram", "Work profile"),
            EssentialAppChoice("com.nothing.weather", null, "Weather", null),
        )

        assertNull(filterAppChoices(null, "cam"))
        assertEquals(apps, filterAppChoices(apps, "   "))
        assertEquals(listOf(apps[0]), filterAppChoices(apps, "CAM"))
        assertEquals(listOf(apps[1]), filterAppChoices(apps, "messenger"))
        assertEquals(listOf(apps[2]), filterAppChoices(apps, "nothing"))
        assertEquals(emptyList<EssentialAppChoice>(), filterAppChoices(apps, "nonexistent"))
    }
}
