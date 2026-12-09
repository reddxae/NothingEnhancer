package com.nothing.enhancer.hooks

internal object ScreenRecordPreference {
    const val ONE_APP = "one_app"
    const val THIS_SCREEN = "this_screen"
    const val REMEMBER = "remember"
    const val MODE_ONE_APP = 0
    const val MODE_SCREEN = 1

    fun normalize(value: String?) = when (value) {
        THIS_SCREEN, REMEMBER -> value
        else -> ONE_APP
    }

    fun initialMode(value: String?, lastMode: Int): Int = when (normalize(value)) {
        THIS_SCREEN -> MODE_SCREEN
        REMEMBER -> if (lastMode == MODE_SCREEN) MODE_SCREEN else MODE_ONE_APP
        else -> MODE_ONE_APP
    }
}
