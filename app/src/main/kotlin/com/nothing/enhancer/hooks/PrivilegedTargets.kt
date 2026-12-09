package com.nothing.enhancer.hooks

internal object PrivilegedTargets {
    private val protectedPackages = setOf("android", "com.android.systemui", "com.nothing.launcher", "com.nothing.enhancer")
    private val packageName = Regex("[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z0-9_]+)+")

    fun mayForceStop(name: String, userId: Int, appId: Int): Boolean = userId >= 0 &&
        (appId >= 10_000 || (appId == 1000 && name == "com.android.settings")) &&
        name.length <= 255 && name !in protectedPackages && packageName.matches(name)
}
