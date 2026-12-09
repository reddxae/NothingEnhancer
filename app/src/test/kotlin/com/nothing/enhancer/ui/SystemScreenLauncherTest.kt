package com.nothing.enhancer.ui

import com.nothing.enhancer.MainHook
import com.nothing.enhancer.hooks.SystemFrameworkHooks
import org.junit.Assert.assertEquals
import org.junit.Test

class SystemScreenLauncherTest {
    @Test fun glyphToyAodTargetMatchesFirmwareActivity() {
        assertEquals("com.nothing.thirdparty", SystemScreenLauncher.GLYPH_TOY_AOD_PACKAGE)
        assertEquals(
            "com.nothing.thirdparty.matrix.toys.manager.AodToySelectActivity",
            SystemScreenLauncher.GLYPH_TOY_AOD_ACTIVITY,
        )
    }

    @Test fun searchEngineRootFallbackTargetsExactActivityForCurrentUser() {
        assertEquals(
            "am start --user current -n ${MainHook.PKG_UNIVERSAL_SEARCH}/${SystemFrameworkHooks.SEARCH_ENGINE_SETTINGS_ACTIVITY}",
            SystemScreenLauncher.SEARCH_ENGINE_ROOT_COMMAND,
        )
    }
}
