package com.nothing.enhancer.hooks

internal enum class WorkFlashDisableReason {
    GLOBAL_DISABLED,
    PERSONAL_SAVING_ENABLED,
}

internal object WorkProfileScreenshotPolicy {
    const val TAKE_SCREENSHOT_FULLSCREEN = 1
    const val TAKE_SCREENSHOT_PROVIDED_IMAGE = 3
    const val WINDOWING_MODE_FULLSCREEN = 1
    const val WINDOWING_MODE_PINNED = 2

    fun resolveTargetUserId(userId: Int, isManagedProfile: Boolean, parentUserId: Int?): Int? {
        if (userId <= 0 || !isManagedProfile) return null
        return if (parentUserId != null && parentUserId >= 0 && parentUserId != userId) parentUserId else 0
    }

    fun workFlashDisableReason(disableFlash: Boolean, saveWorkToPrimary: Boolean): WorkFlashDisableReason? = when {
        disableFlash -> WorkFlashDisableReason.GLOBAL_DISABLED
        saveWorkToPrimary -> WorkFlashDisableReason.PERSONAL_SAVING_ENABLED
        else -> null
    }

    fun isWorkFlashEnabled(disableFlash: Boolean, saveWorkToPrimary: Boolean, workFlash: Boolean): Boolean =
        !disableFlash && !saveWorkToPrimary && workFlash

    fun shouldSuppressFullscreenFlash(
        disableFlash: Boolean,
        saveWorkToPrimary: Boolean,
        isTopTaskIsolatedWorkProfile: Boolean,
    ): Boolean {
        if (!disableFlash) return false
        // Stock IsolatedTask for work profiles already omits screenshot flash and saves to work storage.
        if (!saveWorkToPrimary && isTopTaskIsolatedWorkProfile) return false
        return true
    }

    fun resolveFlashlessOwnerUserId(visiblePrivateUserId: Int?, defaultOwnerUserId: Int = 0): Int {
        if (visiblePrivateUserId != null && visiblePrivateUserId > 0) return visiblePrivateUserId
        return if (defaultOwnerUserId >= 0) defaultOwnerUserId else 0
    }
}
