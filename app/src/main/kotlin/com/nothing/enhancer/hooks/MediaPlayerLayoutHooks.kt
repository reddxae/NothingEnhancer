package com.nothing.enhancer.hooks

import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import com.nothing.enhancer.MainHook
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

class MediaPlayerLayoutHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.MEDIA_HIDE_EXPLICIT
        const val ALIGN_KEY = SettingKeys.MEDIA_CENTER_TEXT
    }

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        fun native(name: String) = Reflect.findClass(name, scope.classLoader)
        val holder = native("com.android.systemui.media.controls.ui.view.MediaViewHolder")
        val layout = native("com.android.systemui.util.animation.TransitionLayout")
        val constructor = holder.getDeclaredConstructor(View::class.java)
        val apply = layout.getDeclaredMethod("applyCurrentState")
        val explicitId = native("com.android.systemui.res.R\$id").getField("media_explicit_indicator").getInt(null)
        val setters = listOf("com.android.systemui.media.controls.ui.controller.MediaControlPanel",
            "com.android.systemui.media.controls.ui.binder.MediaControlViewBinder").map { name ->
            native(name).declaredMethods.single { it.name == "setVisibleAndAlpha" && it.parameterCount == 3 }
        }
        val controller = native("com.android.systemui.media.controls.ui.controller.MediaViewController")
        val attach = controller.getDeclaredMethod("attach", layout)
        val refresh = controller.getMethod("refreshState")
        val main = Handler(Looper.getMainLooper())
        val getters = listOf("getArtistText", "getTitleText", "getActionPlayPause")
            .map { holder.getMethod(it) }
        val players = Collections.synchronizedMap(WeakHashMap<View, WeakReference<Any>>())
        val controllers = Collections.synchronizedMap(WeakHashMap<View, WeakReference<Any>>())
        val requested = Collections.synchronizedMap(WeakHashMap<Any, Triple<WeakReference<Any>, Method, Boolean>>())
        val warned = AtomicBoolean(false)
        fun warn() {
            if (warned.compareAndSet(false, true)) Hooks.log("NothingEnhancer: Media layout unavailable")
        }
        Hooks.hook(constructor, intercept(after = after@{ param ->
                if (param.hasThrowable()) return@after
                val root = param.args[0] as View
                players[root] = WeakReference(requireNotNull(param.thisObject))
                prefs.init(root.context)
            }))
        Hooks.hook(attach, intercept(after = { param ->
                if (!param.hasThrowable()) controllers[param.args[0] as View] = WeakReference(requireNotNull(param.thisObject))
            }))
        for (setter in setters) Hooks.hook(setter, intercept(before = before@{ param ->
                if (param.args[1] != explicitId) return@before
                val visible = param.args[2] as Boolean
                requested[requireNotNull(param.args[0])] = Triple(WeakReference(requireNotNull(param.thisObject)), setter, visible)
                if (prefs.getBoolean(PREF_KEY, false)) param.args[2] = false
            }))
        Hooks.hook(apply, intercept(after = after@{ param ->
                if (param.hasThrowable()) return@after
                val viewHolder = players[param.thisObject]?.get() ?: return@after
                try {
                    if (!prefs.getBoolean(ALIGN_KEY, false)) return@after
                    val artist = getters[0].invoke(viewHolder) as TextView
                    val title = getters[1].invoke(viewHolder) as TextView
                    val button = getters[2].invoke(viewHolder) as ImageView
                    val ink = Rect()
                    fun bounds(text: TextView): Pair<Int, Int>? {
                        val value = text.text.toString()
                        if (text.height <= 0 || text.baseline < 0 || value.isEmpty()) return null
                        text.paint.getTextBounds(value, 0, value.length, ink)
                        if (ink.isEmpty) return null
                        val baseline = text.top + text.baseline
                        return baseline + ink.top to baseline + ink.bottom
                    }
                    val lines = listOfNotNull(bounds(title), bounds(artist))
                    if (button.height > 0 && lines.isNotEmpty()) {
                        val delta = (button.top + button.height / 2f -
                            (lines.minOf { it.first } + lines.maxOf { it.second }) / 2f).roundToInt()
                        title.offsetTopAndBottom(delta)
                        artist.offsetTopAndBottom(delta)
                    }
                } catch (_: Throwable) { warn() }
            }))
        prefs.addListener {
            val roots = synchronized(players) { players.keys.toList() }
            main.post {
                try {
                    val hide = prefs.getBoolean(PREF_KEY, false)
                    val requests = synchronized(requested) { requested.toList() }
                    for ((set, request) in requests) request.first.get()?.let { owner ->
                        try { Hooks.original(request.second, owner,
                            arrayOf(set, explicitId, request.third && !hide)) }
                        catch (_: Throwable) { warn() }
                    }
                    for (root in roots) if (root.isLaidOut) {
                        try { controllers[root]?.get()?.let { refresh.invoke(it) }
                            ?: Reflect.callMethod(root, "applyCurrentState") }
                        catch (_: Throwable) { warn() }
                    }
                } catch (_: Throwable) { warn() }
            }
        }
    }
}
