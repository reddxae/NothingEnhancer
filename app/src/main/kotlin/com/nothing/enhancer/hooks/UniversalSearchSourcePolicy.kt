package com.nothing.enhancer.hooks

internal enum class SearchSource(
    val prefKey: String,
    val stockPackage: String,
    val requiredProvider: String? = null,
) {
    CALENDAR("pref_search_calendar", "com.google.android.calendar"),
    CONTACTS("pref_search_contacts", "com.google.android.contacts"),
    FILES("pref_search_files", "com.google.android.apps.nbu.files"),
    MESSAGES("pref_search_messages", "com.google.android.apps.messaging"),
    SETTINGS("pref_search_settings", "com.android.settings"),
    GALLERY("pref_search_gallery", "com.nothing.gallery", "com.nothing.gallery.globalsearch"),
    RECORDER("pref_search_recorder", "com.nothing.soundrecorder", "com.android.soundrecorder.provider"),
    WIDGETS("pref_search_widgets", "com.nothing.hearthstone"),
    ;

    companion object {
        const val LAUNCHER_PACKAGE = "com.nothing.launcher"
        val byPrefKey: Map<String, SearchSource> = entries.associateBy { it.prefKey }
    }
}

internal data class SourceProbe(
    val stockPackageEnabled: Boolean,
    val providerAvailable: Boolean = true,
    val fallbackPackage: String? = null,
    val preferredPackage: String? = null,
)

internal data class SourceDecision(
    val visible: Boolean,
    val iconPackage: String?,
)

internal sealed interface DetailLaunchAction {
    data object Stock : DetailLaunchAction
    data object Implicit : DetailLaunchAction
    data class ExplicitPackage(val packageName: String) : DetailLaunchAction
}

internal object UniversalSearchSourcePolicy {
    private val NON_APP_PACKAGES = setOf(
        "android",
        "com.android.intentresolver",
        "com.nothing.universal.search",
    )

    fun isUsableResolvedPackage(packageName: String?): Boolean =
        !packageName.isNullOrBlank() && packageName !in NON_APP_PACKAGES

    fun evaluate(source: SearchSource, probe: SourceProbe): SourceDecision {
        val preferred = probe.preferredPackage?.takeIf(::isUsableResolvedPackage)
        val fallback = probe.fallbackPackage?.takeIf(::isUsableResolvedPackage)
        return when (source) {
            SearchSource.GALLERY, SearchSource.RECORDER -> {
                val visible = probe.stockPackageEnabled && probe.providerAvailable
                SourceDecision(visible = visible, iconPackage = if (visible) source.stockPackage else null)
            }
            SearchSource.SETTINGS -> {
                SourceDecision(
                    visible = probe.stockPackageEnabled,
                    iconPackage = if (probe.stockPackageEnabled) source.stockPackage else null,
                )
            }
            SearchSource.FILES -> {
                val iconPkg = if (probe.stockPackageEnabled) source.stockPackage else (preferred ?: fallback)
                SourceDecision(visible = true, iconPackage = iconPkg)
            }
            SearchSource.WIDGETS -> {
                val visible = probe.stockPackageEnabled || fallback != null
                val iconPkg = if (probe.stockPackageEnabled) source.stockPackage else fallback
                SourceDecision(visible = visible, iconPackage = iconPkg)
            }
            SearchSource.CALENDAR, SearchSource.CONTACTS -> {
                val iconPkg = if (probe.stockPackageEnabled) source.stockPackage else (preferred ?: fallback)
                SourceDecision(visible = iconPkg != null, iconPackage = iconPkg)
            }
            SearchSource.MESSAGES -> {
                val iconPkg = preferred
                    ?: (if (probe.stockPackageEnabled) source.stockPackage else null)
                    ?: fallback
                SourceDecision(visible = iconPkg != null, iconPackage = iconPkg)
            }
        }
    }

    fun shouldReplaceIcon(
        currentIconBlank: Boolean,
        resolvedIconPackage: String?,
        stockPackage: String,
    ): Boolean {
        if (resolvedIconPackage.isNullOrBlank()) return false
        return currentIconBlank || resolvedIconPackage != stockPackage
    }

    fun detailLaunchAction(
        source: SearchSource,
        stockPackageEnabled: Boolean,
        defaultSmsPackage: String? = null,
    ): DetailLaunchAction = when (source) {
        SearchSource.CALENDAR, SearchSource.CONTACTS -> {
            if (stockPackageEnabled) DetailLaunchAction.Stock else DetailLaunchAction.Implicit
        }
        SearchSource.MESSAGES -> {
            val defaultPkg = defaultSmsPackage?.takeIf(::isUsableResolvedPackage)
            when {
                defaultPkg != null && defaultPkg != source.stockPackage -> DetailLaunchAction.ExplicitPackage(defaultPkg)
                stockPackageEnabled -> DetailLaunchAction.Stock
                defaultPkg != null -> DetailLaunchAction.ExplicitPackage(defaultPkg)
                else -> DetailLaunchAction.Implicit
            }
        }
        else -> DetailLaunchAction.Stock
    }
}
