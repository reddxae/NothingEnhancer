package com.nothing.enhancer.hooks

internal object GlyphProgressPolicy {
    const val SELF_PACKAGE = "com.nothing.glyphnotification"
    const val PERM_POST_PROMOTED_NOTIFICATIONS = "android.permission.POST_PROMOTED_NOTIFICATIONS"
    const val SEE_OTHER_FALLBACK_TITLE = "See other apps"
    const val OTHER_APPS_FALLBACK_TITLE = "Other apps"

    val BUILTIN_PACKAGES = setOf(
        "com.ubercab",
        "com.application.zomato",
        "com.google.android.calendar",
    )

    private val excludedPackages = setOf(
        SELF_PACKAGE,
        "android",
    )

    private val excludedStyleMarkers = listOf(
        "MediaStyle",
        "DecoratedMediaCustomViewStyle",
        "CallStyle",
    )

    private val excludedCategories = setOf(
        "call",
        "transport",
    )

    fun isBuiltinEntry(packageName: String?, userId: Int, currentUserId: Int): Boolean =
        userId == currentUserId && packageName != null && packageName in BUILTIN_PACKAGES

    fun isEligibleOtherApp(
        packageName: String?,
        userId: Int,
        currentUserId: Int,
        requestedPermissions: Array<String>?,
        existingInDb: Boolean,
    ): Boolean {
        if (packageName.isNullOrBlank()) return false
        if (packageName in excludedPackages) return false
        if (isBuiltinEntry(packageName, userId, currentUserId)) return false
        if (existingInDb) return true
        return requestedPermissions?.any { it == PERM_POST_PROMOTED_NOTIFICATIONS } == true
    }

    fun evaluateClassicProgress(
        packageName: String?,
        templateName: String?,
        category: String?,
        hasMediaSession: Boolean,
        rawProgress: Int?,
        rawMax: Int?,
        indeterminate: Boolean,
    ): Int? {
        if (packageName.isNullOrBlank() || packageName == SELF_PACKAGE) return null
        if (hasMediaSession) return null
        if (category != null && category in excludedCategories) return null
        if (templateName != null && excludedStyleMarkers.any { templateName.contains(it) }) return null
        if (indeterminate) return null
        if (rawMax == null || rawMax <= 0) return null
        if (rawProgress == null || rawProgress < 0) return null
        return computePercent(rawProgress, rawMax)
    }

    fun computePercent(progress: Int, max: Int): Int {
        if (max <= 0 || progress <= 0) return 0
        if (progress >= max) return 100
        return ((progress.toLong() * 100L) / max.toLong()).toInt().coerceIn(0, 100)
    }
}
