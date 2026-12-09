package com.nothing.enhancer.hooks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import com.nothing.enhancer.MainHook
import java.lang.ref.WeakReference
import java.util.concurrent.ConcurrentHashMap

class ModesIconAlignHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.ALIGN_MODES_ICON
        private const val TAG = "NothingEnhancer:ModesIconAlign"
        private const val CONTROLLER_CLASS = "com.android.systemui.statusbar.phone.ui.StatusBarIconControllerImpl"
        private const val MAX_CACHE_ENTRIES = 64
    }

    private data class OriginalIconCall(
        val controller: WeakReference<Any>,
        val slot: String,
        val resPackage: String?,
        val resId: Int,
        val preloaded: WeakReference<Drawable?>,
        val description: CharSequence?,
        val shape: Any,
    )

    private data class CacheKey(
        val resPackage: String?,
        val resId: Int,
        val canvasHeight: Int,
        val densityDpi: Int,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val trackedCalls = ConcurrentHashMap<String, OriginalIconCall>()
    private val bitmapCache = LinkedHashMap<CacheKey, Bitmap>(16, 0.75f, true)
    @Volatile private var applying = false
    @Volatile private var lastEnabled: Boolean? = null

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        val loader = scope.classLoader
        val controllerClass = Reflect.findClass(CONTROLLER_CLASS, loader)
        val shapeClass = Reflect.findClass("com.android.internal.statusbar.StatusBarIcon\$Shape", loader)
        val typeClass = Reflect.findClass("com.android.internal.statusbar.StatusBarIcon\$Type", loader)
        val fixedSpace = Reflect.getStaticObjectField(shapeClass, "FIXED_SPACE")
        val wrapContent = Reflect.getStaticObjectField(shapeClass, "WRAP_CONTENT")
        val systemIconType = Reflect.getStaticObjectField(typeClass, "SystemIcon")

        fun resolveCanvasHeight(context: Context): Int {
            val res = context.resources
            val id = res.getIdentifier("status_bar_system_icon_size", "dimen", MainHook.PKG_SYSTEMUI)
            return if (id != 0) res.getDimensionPixelSize(id)
            else (16f * res.displayMetrics.density).toInt().coerceAtLeast(1)
        }

        fun loadOrNormalize(context: Context, call: OriginalIconCall): Bitmap? {
            val canvasHeight = resolveCanvasHeight(context)
            val densityDpi = context.resources.displayMetrics.densityDpi
            val key = CacheKey(call.resPackage, call.resId, canvasHeight, densityDpi)
            synchronized(bitmapCache) {
                bitmapCache[key]?.takeIf { !it.isRecycled }?.let { return it }
            }
            val source = call.preloaded.get() ?: runCatching {
                val icon = if (call.resPackage != null) Icon.createWithResource(call.resPackage, call.resId)
                else Icon.createWithResource(context, call.resId)
                icon.loadDrawable(context)
            }.getOrNull() ?: return null
            val normalized = ModesIconOptics.normalize(source, context.resources, canvasHeight) ?: return null
            synchronized(bitmapCache) {
                if (bitmapCache.size >= MAX_CACHE_ENTRIES) {
                    val oldest = bitmapCache.entries.iterator()
                    if (oldest.hasNext()) {
                        oldest.next()
                        oldest.remove()
                    }
                }
                bitmapCache[key] = normalized
            }
            return normalized
        }

        fun applyNormalized(controller: Any, call: OriginalIconCall): Boolean {
            val context = Reflect.getObjectField(controller, "mContext") as? Context ?: return false
            val bitmap = loadOrNormalize(context, call) ?: return false
            val icon = Icon.createWithBitmap(bitmap)
            Reflect.callMethod(
                controller, "setBitmapIconInternal",
                call.slot, icon, null, call.description, systemIconType, wrapContent,
            )
            return true
        }

        fun reapplyAll() {
            if (applying) return
            applying = true
            try {
                val enabled = prefs.getBoolean(PREF_KEY, false)
                for (call in trackedCalls.values.toList()) {
                    val controller = call.controller.get() ?: continue
                    runCatching {
                        if (enabled) {
                            applyNormalized(controller, call)
                        } else {
                            Reflect.callMethod(
                                controller, "setResourceIcon",
                                call.slot, call.resPackage, call.resId,
                                call.preloaded.get(), call.description, call.shape,
                            )
                        }
                    }
                }
            } finally {
                applying = false
            }
        }

        Hooks.method(
            controllerClass, "setResourceIcon",
            String::class.java, String::class.java, Int::class.javaPrimitiveType!!,
            Drawable::class.java, CharSequence::class.java, shapeClass,
            intercept(before = before@{ param ->
                if (applying) return@before
                val slot = param.args[0] as? String ?: return@before
                val shape = param.args[5]
                if (shape !== fixedSpace) {
                    trackedCalls.remove(slot)
                    return@before
                }
                val controller = param.thisObject ?: return@before
                val call = OriginalIconCall(
                    controller = WeakReference(controller),
                    slot = slot,
                    resPackage = param.args[1] as? String,
                    resId = param.args[2] as Int,
                    preloaded = WeakReference(param.args[3] as? Drawable),
                    description = param.args[4] as? CharSequence,
                    shape = shape,
                )
                trackedCalls[slot] = call
                if (!prefs.getBoolean(PREF_KEY, false)) return@before
                applying = true
                try {
                    if (applyNormalized(controller, call)) {
                        param.result = null
                    }
                } catch (t: Throwable) {
                    Hooks.log("$TAG failed: ${t.javaClass.simpleName}")
                } finally {
                    applying = false
                }
            }),
        )

        // If a tracked slot switches back to a regular icon (e.g. DND/Bedtime/Driving), stop tracking it as FIXED_SPACE.
        Hooks.method(
            controllerClass, "setIcon",
            String::class.java, Int::class.javaPrimitiveType!!, CharSequence::class.java,
            intercept(before = { param ->
                if (!applying) (param.args[0] as? String)?.let { trackedCalls.remove(it) }
            }),
        )

        prefs.addListener {
            val enabled = prefs.getBoolean(PREF_KEY, false)
            if (enabled != lastEnabled) {
                lastEnabled = enabled
                mainHandler.post { reapplyAll() }
            }
        }
    }
}
