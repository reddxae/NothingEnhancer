package com.nothing.enhancer.hooks

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EssentialSearchCatalogTest {
    @Test
    fun parseAndEncodeHiddenRoundTripAndRejectMalformedInput() {
        assertEquals(emptySet<String>(), EssentialSearchCatalog.parseHidden(null))
        assertEquals(emptySet<String>(), EssentialSearchCatalog.parseHidden(""))
        assertEquals(emptySet<String>(), EssentialSearchCatalog.parseHidden("not-json"))
        assertEquals(emptySet<String>(), EssentialSearchCatalog.parseHidden("[\"\" , 42]"))

        val keys = setOf("type:WEB", "app:com.google.android.apps.docs", "essential")
        val encoded = EssentialSearchCatalog.encodeHidden(keys)
        assertEquals(keys, EssentialSearchCatalog.parseHidden(encoded))
        assertEquals(
            "[\"app:com.google.android.apps.docs\",\"essential\",\"type:WEB\"]",
            encoded,
        )
    }

    @Test
    fun parseCatalogSeparatesAppsAndCategoriesWithPackageMetadata() {
        val raw = EssentialSearchCatalog.buildCatalogJson(
            types = mapOf(
                "type:WEB" to "Web",
                "type:APP" to "Apps",
                "essential" to "Essential answers",
            ),
            apps = mapOf(
                "com.android.vending" to "microG Companion",
                "com.google.android.apps.docs" to "Drive",
                "com.google.android.googlequicksearchbox" to "Google",
            ),
        )
        val parsed = EssentialSearchCatalog.parseCatalog(raw)
        assertFalse(parsed.isEmpty)
        assertEquals(6, parsed.totalCount)

        assertEquals(
            listOf("Apps", "Essential answers", "Web"),
            parsed.categories.map { it.label },
        )
        assertTrue(parsed.categories.all { it.packageName == null })

        assertEquals(
            listOf("Drive", "Google", "microG Companion"),
            parsed.apps.map { it.label },
        )
        assertEquals(
            listOf(
                "com.google.android.apps.docs",
                "com.google.android.googlequicksearchbox",
                "com.android.vending",
            ),
            parsed.apps.map { it.packageName },
        )
    }

    @Test
    fun buildCatalogJsonProducesProviderCompatibleSchema() {
        val raw = EssentialSearchCatalog.buildCatalogJson(
            types = mapOf("type:SEARCH_WITH" to "Search with"),
            apps = mapOf("com.example.browser" to "Browser"),
        )
        val root = JSONObject(raw)
        assertEquals(setOf("types", "apps"), root.keys().asSequence().toSet())
        assertEquals("Search with", root.getJSONObject("types").getString("type:SEARCH_WITH"))
        assertEquals("Browser", root.getJSONObject("apps").getString("app:com.example.browser"))
        assertNull(EssentialSearchCatalog.parseCatalog("invalid").categories.firstOrNull())
    }

    @Test
    fun searchWithSpecsCoverDynamicBrowserAndAllSevenFixedProviders() {
        assertEquals(8, EssentialSearchCatalog.SEARCH_WITH_SPECS.size)
        assertEquals(1, EssentialSearchCatalog.SEARCH_WITH_SPECS.count { it.packageName == null })
        val packages = EssentialSearchCatalog.SEARCH_WITH_SPECS.mapNotNull { it.packageName }.toSet()
        assertEquals(
            setOf(
                "com.google.android.googlequicksearchbox",
                "com.google.android.youtube",
                "com.google.android.apps.maps",
                "com.android.vending",
                "com.google.android.apps.youtube.music",
                "com.google.android.gm",
                "com.google.android.apps.docs",
            ),
            packages,
        )
    }
}
