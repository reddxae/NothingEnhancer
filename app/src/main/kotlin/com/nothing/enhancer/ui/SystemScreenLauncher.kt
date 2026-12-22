package com.nothing.enhancer.ui

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import com.nothing.enhancer.MainHook
import com.nothing.enhancer.hooks.SystemFrameworkHooks
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

internal object SystemScreenLauncher {
    const val GLYPH_TOY_AOD_PACKAGE = "com.nothing.thirdparty"
    const val GLYPH_TOY_AOD_ACTIVITY = "com.nothing.thirdparty.matrix.toys.manager.AodToySelectActivity"
    const val SEARCH_ENGINE_ROOT_COMMAND =
        "am start --user current -n ${MainHook.PKG_UNIVERSAL_SEARCH}/${SystemFrameworkHooks.SEARCH_ENGINE_SETTINGS_ACTIVITY}"
    const val GLYPH_PROGRESS_ROOT_COMMAND =
        "am start --user current -a ${SystemFrameworkHooks.GLYPH_PROGRESS_SETTINGS_ACTION}"
    const val SCREENSHOT_GESTURE_ROOT_COMMAND =
        "am start --user current -a ${SystemFrameworkHooks.SCREENSHOT_GESTURE_SETTINGS_ACTION}"

    fun glyphToyAodIntent(): Intent = Intent().setComponent(
        ComponentName(GLYPH_TOY_AOD_PACKAGE, GLYPH_TOY_AOD_ACTIVITY),
    )

    fun openAlwaysOnGlyphToy(context: Context): Boolean = runCatching {
        context.startActivity(glyphToyAodIntent())
        true
    }.getOrDefault(false)

    fun openGlyphProgressSettings(context: Context): Boolean =
        openViaSystemFramework(context, SystemFrameworkHooks.ACTION_OPEN_GLYPH_PROGRESS_SETTINGS) ||
            openViaRoot(GLYPH_PROGRESS_ROOT_COMMAND)

    fun openScreenshotGestureSettings(context: Context): Boolean =
        openViaSystemFramework(context, SystemFrameworkHooks.ACTION_OPEN_SCREENSHOT_GESTURE_SETTINGS) ||
            openViaRoot(SCREENSHOT_GESTURE_ROOT_COMMAND)

    fun openSearchEngineSettings(context: Context): Boolean =
        openViaSystemFramework(context, SystemFrameworkHooks.ACTION_OPEN_SEARCH_ENGINE_SETTINGS) ||
            openViaRoot(SEARCH_ENGINE_ROOT_COMMAND)

    private fun openViaSystemFramework(context: Context, action: String): Boolean {
        val latch = CountDownLatch(1)
        val launched = AtomicBoolean(false)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context?, intent: Intent?) {
                launched.set(resultCode == Activity.RESULT_OK)
                latch.countDown()
            }
        }
        return runCatching {
            val intent = Intent(action).setPackage("android")
            context.sendOrderedBroadcast(intent, null, receiver, null, Activity.RESULT_CANCELED, null, null)
            latch.await(1_500L, TimeUnit.MILLISECONDS) && launched.get()
        }.getOrDefault(false)
    }

    private fun openViaRoot(command: String): Boolean = try {
        SystemUiRestart.finish(
            ProcessBuilder("su", "-c", command)
                .redirectOutput(File("/dev/null"))
                .redirectError(File("/dev/null"))
                .start(),
        )
    } catch (_: Exception) {
        false
    }
}
