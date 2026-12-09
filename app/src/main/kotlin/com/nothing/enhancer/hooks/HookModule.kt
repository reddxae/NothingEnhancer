package com.nothing.enhancer.hooks


interface HookModule {
    fun install(scope: HookScope, prefs: Prefs)
}
