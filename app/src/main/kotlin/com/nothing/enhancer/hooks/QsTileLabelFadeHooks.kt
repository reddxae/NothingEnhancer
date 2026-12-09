package com.nothing.enhancer.hooks

import android.text.TextUtils
import android.view.View
import android.widget.TextView
import com.nothing.enhancer.MainHook
import java.lang.reflect.Field
import java.util.Collections
import java.util.WeakHashMap

class QsTileLabelFadeHooks : HookModule {
    companion object { const val PREF_KEY = SettingKeys.QS_TILE_FADE }
    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        val tile = Reflect.findClass("com.android.systemui.qs.tileimpl.QSTileViewImpl", scope.classLoader)
        val tileSizeField: Field? = runCatching {
            var cur: Class<*>? = tile
            var found: Field? = null
            while (cur != null && found == null) {
                found = runCatching { cur.getDeclaredField("mSize").apply { isAccessible = true } }.getOrNull()
                cur = cur.superclass
            }
            found
        }.getOrNull()
        val originals = Collections.synchronizedMap(WeakHashMap<TextView, Boolean>())
        val marqueeField = TextView::class.java.getDeclaredField("mMarquee").apply { isAccessible = true }
        val isRunning = marqueeField.type.getDeclaredMethod("isRunning").apply { isAccessible = true }
        val marqueeView = marqueeField.type.getDeclaredField("mView").apply { isAccessible = true }
        val fadeMode = TextView::class.java.getDeclaredField("mMarqueeFadeMode").apply { isAccessible = true }
        val layout = TextView::class.java.getDeclaredField("mLayout").apply { isAccessible = true }
        val savedLayout = TextView::class.java.getDeclaredField("mSavedMarqueeModeLayout").apply { isAccessible = true }
        val savedFade = "NothingEnhancer:qsFadeLayout"

        fun running(text: TextView) = marqueeField.get(text)?.let { isRunning.invoke(it) == true } == true

        fun overflow(view: TextView): Boolean {
            if (view.ellipsize != TextUtils.TruncateAt.MARQUEE || view.lineCount != 1) return false
            var parent = view.parent
            while (parent is View && !tile.isInstance(parent)) parent = parent.parent
            // mSize: 0 = icon-only, 1 = wide, 2 = large.
            if (!tile.isInstance(parent)) return false
            val size = tileSizeField?.getInt(parent) ?: Reflect.getIntField(parent, "mSize")
            if (size == 0) return false
            val width = view.width - view.compoundPaddingLeft - view.compoundPaddingRight
            val cs = view.text
            return width > 0 && cs != null && cs.isNotEmpty() && view.paint.measureText(cs.toString()) > width
        }

        Hooks.hook(marqueeField.type.getDeclaredMethod("stop"), intercept(after = after@{ param ->
            if (param.hasThrowable()) return@after
            val text = (marqueeView.get(param.thisObject) as java.lang.ref.WeakReference<*>).get() as? TextView ?: return@after
            if (overflow(text)) {
                originals.putIfAbsent(text, text.isHorizontalFadingEdgeEnabled)
                if (prefs.getBoolean(PREF_KEY, false)) text.isHorizontalFadingEdgeEnabled = true
            }
        }))

        val stopMarqueeAccepts: (Any?) -> Boolean = { receiver ->
            receiver is TextView && (overflow(receiver) || originals.containsKey(receiver))
        }
        Hooks.method(TextView::class.java, "stopMarquee", intercept(
            accepts = stopMarqueeAccepts,
            before = { param ->
                val text = param.thisObject as TextView
                if (prefs.getBoolean(PREF_KEY, false) && overflow(text) && fadeMode.getInt(text) == 2)
                    param.setObjectExtra(savedFade, layout.get(text))
            },
            after = after@{ param ->
                if (param.hasThrowable()) return@after
                val text = param.thisObject as TextView
                if (overflow(text)) {
                    val original = text.isHorizontalFadingEdgeEnabled
                    originals[text] = original
                    // Keep the scrolling layout (without running marquee) so fade-mode tiles don't hard-clip.
                    param.getObjectExtra(savedFade)?.let { fadeLayout ->
                        savedLayout.set(text, layout.get(text))
                        layout.set(text, fadeLayout)
                        fadeMode.setInt(text, 2)
                    }
                    text.isHorizontalFadingEdgeEnabled = prefs.getBoolean(PREF_KEY, false) || original
                } else originals[text]?.let { text.isHorizontalFadingEdgeEnabled = it }
            },
        ))

        // Hot draw path: short-circuit immediately when disabled, non-marquee, or running; avoid duplicate overflow() & lock.
        val fadeEdgeAccepts: (Any?) -> Boolean = { receiver ->
            prefs.getBoolean(PREF_KEY, false) &&
                receiver is TextView &&
                receiver.ellipsize == TextUtils.TruncateAt.MARQUEE &&
                receiver.lineCount == 1 &&
                !running(receiver) &&
                overflow(receiver)
        }
        for (right in booleanArrayOf(true, false)) {
            Hooks.hook(
                TextView::class.java.getDeclaredMethod(
                    if (right) "getRightFadingEdgeStrength" else "getLeftFadingEdgeStrength"
                ),
                intercept(accepts = fadeEdgeAccepts, after = after@{ param ->
                    val text = param.thisObject as TextView
                    val rtlText = text.layout?.getParagraphDirection(0) == -1
                    if (right != rtlText) param.result = 1f
                }),
            )
        }

        prefs.addListener {
            synchronized(originals) { originals.keys.toList() }.forEach { text ->
                text.post {
                    runCatching {
                        if (!running(text)) {
                            if (!prefs.getBoolean(PREF_KEY, false)) Reflect.callMethod(text, "stopMarquee")
                            text.isHorizontalFadingEdgeEnabled = (prefs.getBoolean(PREF_KEY, false) && overflow(text)) || originals[text] == true
                            text.invalidate()
                        }
                    }
                }
            }
        }
    }
}
