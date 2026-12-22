package com.nothing.enhancer.hooks

internal object WorkProfileScreenshotPolicy {
    fun resolveTargetUserId(userId: Int, isManagedProfile: Boolean, parentUserId: Int?): Int? {
        if (userId <= 0 || !isManagedProfile) return null
        return if (parentUserId != null && parentUserId >= 0 && parentUserId != userId) parentUserId else 0
    }
}
