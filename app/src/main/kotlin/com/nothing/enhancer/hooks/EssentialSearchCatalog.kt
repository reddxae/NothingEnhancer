package com.nothing.enhancer.hooks

import org.json.JSONArray
import org.json.JSONObject

internal data class SearchEntry(
    val key: String,
    val label: String,
    val packageName: String? = null,
)

internal data class ParsedSearchCatalog(
    val categories: List<SearchEntry>,
    val apps: List<SearchEntry>,
) {
    val isEmpty: Boolean get() = categories.isEmpty() && apps.isEmpty()
    val totalCount: Int get() = categories.size + apps.size
}

internal data class SearchWithSpec(
    val packageName: String?,
    val action: String,
    val uri: String? = null,
)

internal object EssentialSearchCatalog {
    const val MAX_JSON_LENGTH = 65_536
    const val MAX_ENTRIES_PER_GROUP = 512
    const val MAX_HIDDEN_ENTRIES = 1024
    const val MAX_ENTRY_LENGTH = 256
    const val MAX_PACKAGE_LENGTH = 252
    const val TYPE_PREFIX = "type:"
    const val APP_PREFIX = "app:"
    const val SEARCH_WITH_TYPE_KEY = "type:SEARCH_WITH"
    const val FALLBACK_BROWSER_PACKAGE = "com.android.chrome"

    val SEARCH_WITH_SPECS: List<SearchWithSpec> = listOf(
        SearchWithSpec(null, "android.intent.action.VIEW", "https://www.google.com/search?q="),
        SearchWithSpec("com.google.android.googlequicksearchbox", "android.intent.action.WEB_SEARCH"),
        SearchWithSpec("com.google.android.youtube", "android.intent.action.VIEW", "https://www.youtube.com/results?search_query="),
        SearchWithSpec("com.google.android.apps.maps", "android.intent.action.VIEW", "geo:?q="),
        SearchWithSpec("com.android.vending", "android.intent.action.VIEW", "market://search?q="),
        SearchWithSpec("com.google.android.apps.youtube.music", "android.intent.action.VIEW", "https://music.youtube.com/search?q="),
        SearchWithSpec("com.google.android.gm", "android.intent.action.VIEW", "https://mail.google.com/mail/u/0/#search/"),
        SearchWithSpec("com.google.android.apps.docs", "android.intent.action.VIEW", "https://drive.google.com/drive/search?q="),
    )

    fun parseHidden(raw: String?): Set<String> {
        if (raw.isNullOrEmpty() || raw.length > MAX_JSON_LENGTH) return emptySet()
        return try {
            val values = JSONArray(raw)
            (0 until values.length().coerceAtMost(MAX_HIDDEN_ENTRIES))
                .mapNotNull { values.opt(it) as? String }
                .filter { it.isNotEmpty() && it.length <= MAX_ENTRY_LENGTH }
                .toSet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    fun encodeHidden(keys: Set<String>): String = JSONArray(
        keys.filter { it.isNotEmpty() && it.length <= MAX_ENTRY_LENGTH }
            .sorted()
            .take(MAX_HIDDEN_ENTRIES),
    ).toString()

    fun parseCatalog(raw: String?): ParsedSearchCatalog {
        val root = try {
            if (raw.isNullOrEmpty() || raw.length > MAX_JSON_LENGTH) JSONObject() else JSONObject(raw)
        } catch (_: Exception) {
            JSONObject()
        }
        val categories = parseGroup(root.optJSONObject("types"), isApps = false)
        val apps = parseGroup(root.optJSONObject("apps"), isApps = true)
        return ParsedSearchCatalog(categories = categories, apps = apps)
    }

    private fun parseGroup(entries: JSONObject?, isApps: Boolean): List<SearchEntry> {
        if (entries == null) return emptyList()
        val result = ArrayList<SearchEntry>(entries.length().coerceAtMost(MAX_ENTRIES_PER_GROUP))
        val keys = entries.keys()
        while (keys.hasNext() && result.size < MAX_ENTRIES_PER_GROUP) {
            val key = keys.next()
            if (key.isEmpty() || key.length > MAX_ENTRY_LENGTH) continue
            val rawLabel = entries.opt(key) as? String ?: continue
            val label = rawLabel.trim().take(MAX_ENTRY_LENGTH)
            if (label.isEmpty()) continue
            val pkg = if (isApps && key.startsWith(APP_PREFIX)) key.removePrefix(APP_PREFIX).takeIf { it.isNotEmpty() } else null
            result.add(SearchEntry(key = key, label = label, packageName = pkg))
        }
        return result.sortedWith(compareBy<SearchEntry>({ it.label.lowercase() }, { it.packageName ?: it.key }))
    }

    fun buildCatalogJson(types: Map<String, String>, apps: Map<String, String>): String {
        val typesJson = JSONObject()
        for ((key, value) in types) {
            if (typesJson.length() >= MAX_ENTRIES_PER_GROUP) break
            if (key.isEmpty() || key.length > MAX_ENTRY_LENGTH) continue
            typesJson.put(key, value.take(MAX_ENTRY_LENGTH))
        }
        val appsJson = JSONObject()
        val root = JSONObject().put("types", typesJson).put("apps", appsJson)
        for ((pkg, label) in apps) {
            if (appsJson.length() >= MAX_ENTRIES_PER_GROUP) break
            if (pkg.isEmpty() || pkg.length > MAX_PACKAGE_LENGTH) continue
            val key = "$APP_PREFIX$pkg"
            appsJson.put(key, label.take(MAX_ENTRY_LENGTH))
            if (root.toString().length > MAX_JSON_LENGTH) {
                appsJson.remove(key)
                break
            }
        }
        return root.toString()
    }
}
