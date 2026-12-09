package com.nothing.enhancer.hooks

import org.junit.Assert.*
import org.junit.Test

class PrivilegedTargetsTest {
    @Test fun rejectsCorePackagesSystemUidsAndInvalidProfiles() {
        for (name in listOf("android", "com.android.systemui", "com.nothing.launcher", "com.nothing.enhancer"))
            assertFalse(PrivilegedTargets.mayForceStop(name, 0, 10001))
        assertFalse(PrivilegedTargets.mayForceStop("org.example.app", -1, 10001))
        assertFalse(PrivilegedTargets.mayForceStop("org.example.app", 0, 9999))
    }

    @Test fun validatesPackageNamesWithoutPassingThemToAShell() {
        for (name in listOf("", "app", "../data", "org.example; reboot", "org.example\napp", "a." + "b".repeat(254)))
            assertFalse(PrivilegedTargets.mayForceStop(name, 0, 10001))
        assertTrue(PrivilegedTargets.mayForceStop("org.example.app", 10, 10001))
        assertTrue(PrivilegedTargets.mayForceStop("com.example_app", 0, 10001))
    }

    @Test fun allowsOnlySettingsAmongSystemUidTargets() {
        assertTrue(PrivilegedTargets.mayForceStop("com.android.settings", 0, 1000))
        assertTrue(PrivilegedTargets.mayForceStop("com.android.settings", 10, 1000))
        assertFalse(PrivilegedTargets.mayForceStop("com.android.settings", -1, 1000))
        assertFalse(PrivilegedTargets.mayForceStop("com.android.settings", 0, 9999))
        for (name in listOf("android", "com.android.systemui", "com.android.server.telecom",
            "com.android.bluetooth", "com.android.phone", "org.example.app"))
            assertFalse(PrivilegedTargets.mayForceStop(name, 0, 1000))
    }
}
