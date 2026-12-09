package com.nothing.enhancer.hooks

import org.junit.Assert.*
import org.junit.Test

class UniversalSearchSourcePolicyTest {
    @Test fun hidesCalendarWithoutGoogleOrThirdPartyCalendarApp() {
        val hidden = UniversalSearchSourcePolicy.evaluate(
            SearchSource.CALENDAR,
            SourceProbe(stockPackageEnabled = false, fallbackPackage = null),
        )
        assertFalse(hidden.visible)
        assertNull(hidden.iconPackage)

        val thirdParty = UniversalSearchSourcePolicy.evaluate(
            SearchSource.CALENDAR,
            SourceProbe(stockPackageEnabled = false, fallbackPackage = "org.fossify.calendar"),
        )
        assertTrue(thirdParty.visible)
        assertEquals("org.fossify.calendar", thirdParty.iconPackage)

        val stock = UniversalSearchSourcePolicy.evaluate(
            SearchSource.CALENDAR,
            SourceProbe(stockPackageEnabled = true, fallbackPackage = "org.fossify.calendar"),
        )
        assertTrue(stock.visible)
        assertEquals("com.google.android.calendar", stock.iconPackage)
    }

    @Test fun keepsFilesVisibleWithoutGoogleFilesAndResolvesFallbackIcon() {
        val withMaterialFiles = UniversalSearchSourcePolicy.evaluate(
            SearchSource.FILES,
            SourceProbe(stockPackageEnabled = false, fallbackPackage = "me.zhanghai.android.files"),
        )
        assertTrue(withMaterialFiles.visible)
        assertEquals("me.zhanghai.android.files", withMaterialFiles.iconPackage)

        val withoutAnyFileManager = UniversalSearchSourcePolicy.evaluate(
            SearchSource.FILES,
            SourceProbe(stockPackageEnabled = false, fallbackPackage = null),
        )
        assertTrue(withoutAnyFileManager.visible)
        assertNull(withoutAnyFileManager.iconPackage)
    }

    @Test fun hidesDisabledOrProviderMissingRecorderAndGallery() {
        for (source in listOf(SearchSource.RECORDER, SearchSource.GALLERY)) {
            assertFalse(
                UniversalSearchSourcePolicy.evaluate(
                    source,
                    SourceProbe(stockPackageEnabled = false, providerAvailable = true),
                ).visible,
            )
            assertFalse(
                UniversalSearchSourcePolicy.evaluate(
                    source,
                    SourceProbe(stockPackageEnabled = true, providerAvailable = false),
                ).visible,
            )
            val ok = UniversalSearchSourcePolicy.evaluate(
                source,
                SourceProbe(stockPackageEnabled = true, providerAvailable = true),
            )
            assertTrue(ok.visible)
            assertEquals(source.stockPackage, ok.iconPackage)
        }
    }

    @Test fun widgetsFallbackToLauncherWhenHearthStoneIsMissing() {
        val fallback = UniversalSearchSourcePolicy.evaluate(
            SearchSource.WIDGETS,
            SourceProbe(stockPackageEnabled = false, fallbackPackage = SearchSource.LAUNCHER_PACKAGE),
        )
        assertTrue(fallback.visible)
        assertEquals(SearchSource.LAUNCHER_PACKAGE, fallback.iconPackage)

        val stock = UniversalSearchSourcePolicy.evaluate(
            SearchSource.WIDGETS,
            SourceProbe(stockPackageEnabled = true, fallbackPackage = SearchSource.LAUNCHER_PACKAGE),
        )
        assertTrue(stock.visible)
        assertEquals("com.nothing.hearthstone", stock.iconPackage)
    }

    @Test fun messagesPreferDefaultSmsAppOverStockGoogleMessages() {
        val customDefault = UniversalSearchSourcePolicy.evaluate(
            SearchSource.MESSAGES,
            SourceProbe(stockPackageEnabled = true, preferredPackage = "org.fossify.messages"),
        )
        assertTrue(customDefault.visible)
        assertEquals("org.fossify.messages", customDefault.iconPackage)

        val noSmsApp = UniversalSearchSourcePolicy.evaluate(
            SearchSource.MESSAGES,
            SourceProbe(stockPackageEnabled = false, preferredPackage = null, fallbackPackage = null),
        )
        assertFalse(noSmsApp.visible)
        assertNull(noSmsApp.iconPackage)
    }

    @Test fun filtersOutSystemResolverAndSelfPackages() {
        for (bad in listOf(null, "", "android", "com.android.intentresolver", "com.nothing.universal.search")) {
            assertFalse(UniversalSearchSourcePolicy.isUsableResolvedPackage(bad))
        }
        assertTrue(UniversalSearchSourcePolicy.isUsableResolvedPackage("me.zhanghai.android.files"))

        val ignored = UniversalSearchSourcePolicy.evaluate(
            SearchSource.CALENDAR,
            SourceProbe(stockPackageEnabled = false, fallbackPackage = "android"),
        )
        assertFalse(ignored.visible)
        assertNull(ignored.iconPackage)
    }

    @Test fun iconReplacementOnlyTriggersForBlankOrAlternativeIcons() {
        assertFalse(UniversalSearchSourcePolicy.shouldReplaceIcon(false, "com.google.android.contacts", "com.google.android.contacts"))
        assertTrue(UniversalSearchSourcePolicy.shouldReplaceIcon(true, "me.zhanghai.android.files", "com.google.android.apps.nbu.files"))
        assertTrue(UniversalSearchSourcePolicy.shouldReplaceIcon(false, "org.fossify.messages", "com.google.android.apps.messaging"))
        assertFalse(UniversalSearchSourcePolicy.shouldReplaceIcon(true, null, "com.google.android.apps.nbu.files"))
    }

    @Test fun detailLaunchActionAvoidsHardcodedGooglePackagesWhenMissingOrOverridden() {
        assertEquals(
            DetailLaunchAction.Stock,
            UniversalSearchSourcePolicy.detailLaunchAction(SearchSource.CALENDAR, stockPackageEnabled = true),
        )
        assertEquals(
            DetailLaunchAction.Implicit,
            UniversalSearchSourcePolicy.detailLaunchAction(SearchSource.CALENDAR, stockPackageEnabled = false),
        )
        assertEquals(
            DetailLaunchAction.Implicit,
            UniversalSearchSourcePolicy.detailLaunchAction(SearchSource.CONTACTS, stockPackageEnabled = false),
        )
        assertEquals(
            DetailLaunchAction.ExplicitPackage("org.fossify.messages"),
            UniversalSearchSourcePolicy.detailLaunchAction(
                SearchSource.MESSAGES,
                stockPackageEnabled = true,
                defaultSmsPackage = "org.fossify.messages",
            ),
        )
        assertEquals(
            DetailLaunchAction.Stock,
            UniversalSearchSourcePolicy.detailLaunchAction(
                SearchSource.MESSAGES,
                stockPackageEnabled = true,
                defaultSmsPackage = "com.google.android.apps.messaging",
            ),
        )
        assertEquals(
            DetailLaunchAction.Implicit,
            UniversalSearchSourcePolicy.detailLaunchAction(
                SearchSource.MESSAGES,
                stockPackageEnabled = false,
                defaultSmsPackage = null,
            ),
        )
    }
}
