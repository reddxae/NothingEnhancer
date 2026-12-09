package com.nothing.enhancer.hooks

import android.content.Context
import android.content.res.ColorStateList
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import com.nothing.enhancer.MainHook
import java.util.concurrent.atomic.AtomicBoolean

class MediaPlayerLegacyGlowHooks : HookModule {
    companion object { const val PREF_KEY = SettingKeys.MEDIA_LEGACY_GLOW }

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        fun native(name: String) = Reflect.findClass(name, scope.classLoader)
        val prefix = "com.android.systemui.media.controls.ui.animation."
        val transition = native(prefix + "ColorSchemeTransition")
        val animator = native(prefix + "AnimatingColorTransition")
        val scheme = native("com.android.systemui.monet.ColorScheme")
        for (name in listOf("getSurfaceColor", "getColorSeamless", "getAccentPrimary", "getAccentSecondary",
            "getTextPrimary", "getTextPrimaryInverse", "getTextSecondary", "getTextTertiary")) {
            require(transition.getDeclaredMethod(name).returnType == animator)
        }
        val channels = transition.getDeclaredMethod("getColorTransitions").returnType
        require(channels.isArray && channels.componentType == animator)
        val colors = native(prefix + "MediaColorSchemesKt")
        for (name in listOf("surfaceFromScheme", "accentPrimaryFromScheme", "accentSecondaryFromScheme",
            "textPrimaryFromScheme", "textPrimaryInverseFromScheme", "textSecondaryFromScheme",
            "textTertiaryFromScheme", "backgroundStartFromScheme", "backgroundEndFromScheme")) {
            require(colors.getDeclaredMethod(name, scheme).returnType == Integer.TYPE)
        }
        val primaryColor = colors.getDeclaredMethod("accentPrimaryFromScheme", scheme).apply { isAccessible = true }
        val outputColor = native(prefix + "ColorSchemeTransition\$colorSeamless\$2\$1")
            .getDeclaredMethod("invoke", Any::class.java).also { require(it.returnType == Any::class.java) }
        val accent2 = scheme.getDeclaredMethod("getAccent2").apply { isAccessible = true }
        val artistColor = native(prefix + "ColorSchemeTransition\$textSecondary\$2\$1")
            .getDeclaredMethod("invoke", Any::class.java).also { require(it.returnType == Any::class.java) }
        val artistTone = accent2.returnType.getDeclaredMethod("getAtTone", java.lang.Float.TYPE).apply {
            require(returnType == Integer.TYPE)
            isAccessible = true
        }
        val holder = native("com.android.systemui.media.controls.ui.view.MediaViewHolder")
        val holderField = transition.getDeclaredField("mediaViewHolder").apply { isAccessible = true }
        require(holderField.type == holder)
        val seekBar = holder.getMethod("getSeekBar").also { require(it.returnType == SeekBar::class.java) }
        val playPause = holder.getMethod("getActionPlayPause").also {
            require(ImageView::class.java.isAssignableFrom(it.returnType))
        }
        val outputText = holder.getMethod("getSeamlessText").also { require(it.returnType == TextView::class.java) }
        val textViews = listOf("getScrubbingElapsedTimeView", "getScrubbingTotalTimeView").map { name ->
            holder.getMethod(name).also { require(TextView::class.java.isAssignableFrom(it.returnType)) }
        }
        val callbacks = listOf("textPrimary", "textTertiary", "surfaceColor", "textPrimaryInverse").map { role ->
            val callback = native(prefix + "ColorSchemeTransition\$$role\$2\$2")
            val owner = callback.declaredFields.single { it.type == transition }.apply { isAccessible = true }
            val invoke = callback.getDeclaredMethod("invoke", Integer.TYPE)
                .also { require(it.returnType == Void.TYPE) }
            Triple(role, owner, invoke)
        }
        val flags = listOf("com.android.systemui.Flags", "com.android.systemui.FeatureFlagsImpl").map {
            native(it).getDeclaredMethod("mediaControlsA11yColors").also {
                require(it.returnType == java.lang.Boolean.TYPE && it.parameterCount == 0)
            }
        }

        // Latch mode on first player instance to avoid mixing palettes; requires SystemUI restart.
        val mode = Mode()
        fun legacy() = mode.value ?: prefs.getBoolean(PREF_KEY, false)
        val warned = AtomicBoolean(false)
        val chooseMode = intercept(before = before@{ param ->
                val context = param.args.firstOrNull() as? Context ?: return@before
                synchronized(mode) {
                    if (mode.value == null) {
                        prefs.init(context)
                        mode.value = prefs.getBoolean(PREF_KEY, false)
                    }
                }
            }, after = after@{ param ->
                if (param.hasThrowable() || !legacy()) return@after
                try {
                    val view = holderField.get(param.thisObject)
                    for (getter in textViews) {
                        val text = getter.invoke(view) as? TextView ?: continue
                        val density = text.resources.displayMetrics.density
                        text.setShadowLayer(1.5f * density, 0f, 0.5f * density, 0x66000000)
                    }
                } catch (_: Throwable) {
                    if (warned.compareAndSet(false, true))
                        Hooks.log("NothingEnhancer: Media text shadow unavailable")
                }
            })
        transition.declaredConstructors.forEach { Hooks.hook(it, chooseMode) }
        val oldPalette = intercept(before = { param ->
                if (legacy()) param.result = false
            })
        flags.forEach { Hooks.hook(it, oldPalette) }
        Hooks.hook(outputColor, intercept(before = before@{ param ->
                if (!legacy()) return@before
                try { param.result = primaryColor.invoke(null, param.args[0]) }
                catch (_: Throwable) {
                    if (warned.compareAndSet(false, true))
                        Hooks.log("NothingEnhancer: Media output color unavailable")
                }
            }))
        Hooks.hook(artistColor, intercept(before = before@{ param ->
                if (!legacy()) return@before
                try { param.result = artistTone.invoke(accent2.invoke(param.args[0]), 100f) }
                catch (_: Throwable) {
                    if (warned.compareAndSet(false, true))
                        Hooks.log("NothingEnhancer: Media accent tint unavailable")
                }
            }))
        for ((role, owner, invoke) in callbacks) {
            Hooks.hook(invoke, intercept(after = after@{ param ->
                    if (param.hasThrowable() || !legacy()) return@after
                    try {
                        val view = holderField.get(owner.get(param.thisObject))
                        if (role == "surfaceColor" || role == "textPrimaryInverse") {
                            (playPause.invoke(view) as ImageView).imageTintList =
                                (outputText.invoke(view) as TextView).textColors
                            return@after
                        }
                        val color = param.args[0] as Int
                        val tint = ColorStateList.valueOf(if (role == "textTertiary")
                            0x00ffffff or ((((color ushr 24) + 1) / 2) shl 24) else color)
                        val seek = seekBar.invoke(view) as SeekBar
                        if (role == "textPrimary") {
                            seek.thumb?.mutate()?.setTintList(tint)
                            seek.progressTintList = tint
                        } else seek.progressBackgroundTintList = tint
                    } catch (_: Throwable) {
                        if (warned.compareAndSet(false, true))
                            Hooks.log("NothingEnhancer: Media color override unavailable")
                    }
                }))
        }
    }

    private class Mode { @Volatile var value: Boolean? = null }
}
