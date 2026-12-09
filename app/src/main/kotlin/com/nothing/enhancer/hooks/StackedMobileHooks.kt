package com.nothing.enhancer.hooks

import android.view.View
import com.nothing.enhancer.MainHook
import java.lang.reflect.Proxy
import java.lang.reflect.Method
import java.lang.reflect.InvocationTargetException

class StackedMobileHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.STACKED_MOBILE
        @Volatile private var detectedSlot: String? = null
        internal fun stackedSlot(): String? = detectedSlot
    }
    private class Availability {
        @Volatile var ready = false
        @Volatile var failed = false
        @Volatile var slot: String? = null
    }

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        val loader = scope.classLoader
        fun native(name: String) = Reflect.findClass(name, loader)
        val renderer = NothingStackedSignalRenderer(loader)
        val function2 = native("kotlin.jvm.functions.Function2")
        val function3 = native("kotlin.jvm.functions.Function3")
        val flow = native("kotlinx.coroutines.flow.Flow")
        val flowKt = native("kotlinx.coroutines.flow.FlowKt")
        val transformLatest = flowKt.getMethod("transformLatest", flow, function3)
        val combineFlows = flowKt.getMethod("combine", flow, flow, function3)
        val flowOf = flowKt.getMethod("flowOf", Any::class.java)
        val emitAll = flowKt.getMethod("emitAll", native("kotlinx.coroutines.flow.FlowCollector"), flow,
            native("kotlin.coroutines.Continuation"))
        val state = native("com.android.systemui.kairos.State")
        val stateKt = native("com.android.systemui.kairos.StateKt")
        val flatMap = stateKt.getMethod("flatMap", state, function2)
        val stateOf = stateKt.getMethod("stateOf", Any::class.java)
        val combineStates = native("com.android.systemui.kairos.CombineKt")
            .getMethod("combine", Iterable::class.java, function2)
        val window = native("com.android.systemui.statusbar.window.StatusBarWindowView")
        val composeView = native("com.android.systemui.statusbar.pipeline.shared.ui.view.SingleBindableStatusBarComposeIconView")
        val owner = native("androidx.lifecycle.ViewTreeLifecycleOwner")
        val initializerClass = native("com.android.systemui.compose.ComposeInitializer")
        val initializer = Reflect.getStaticObjectField(initializerClass, "INSTANCE")
        initializerClass.getMethod("onAttachedToWindow", View::class.java)
        initializerClass.getMethod("onDetachedFromWindow", View::class.java)
        val ownerField = "NothingEnhancer:stackedComposeOwner"
        val availability = Availability()

        StackedMobileIconAdapterHooks.install(loader)
        renderer.install()

        fun ensureComposeOwner(root: View) {
            if (!prefs.getBoolean(PREF_KEY, false) || !window.isInstance(root)) return
            if (Reflect.callStaticMethod(owner, "get", root) != null) return
            Reflect.callMethod(initializer, "onAttachedToWindow", root)
            Reflect.setAdditionalInstanceField(root, ownerField,
                Reflect.callStaticMethod(owner, "get", root))
        }
        Hooks.methods(window, "onAttachedToWindow", intercept(after = { param ->
                if (!param.hasThrowable()) ensureComposeOwner(param.thisObject as View)
            }))
        Hooks.methods(window, "onDetachedFromWindow", intercept(after = after@{ param ->
                val root = param.thisObject as View
                val created = Reflect.getAdditionalInstanceField(root, ownerField) ?: return@after
                Reflect.removeAdditionalInstanceField(root, ownerField)
                if (Reflect.callStaticMethod(owner, "get", root) === created) {
                    Reflect.callMethod(initializer, "onDetachedFromWindow", root)
                }
            }))
        Hooks.methods(composeView, "initView", intercept(before = before@{ param ->
                if (param.args.firstOrNull() != availability.slot || !prefs.getBoolean(PREF_KEY, false)) return@before
                val view = param.thisObject as View
                if (Reflect.getAdditionalInstanceField(view, "NothingEnhancer:stackedAttachListener") != true) {
                    view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                        override fun onViewAttachedToWindow(v: View) { runCatching { ensureComposeOwner(v.rootView) } }
                        override fun onViewDetachedFromWindow(v: View) = Unit
                    })
                    Reflect.setAdditionalInstanceField(view, "NothingEnhancer:stackedAttachListener", true)
                }
                if (view.isAttachedToWindow) ensureComposeOwner(view.rootView)
            }))

        fun canStack(models: List<*>): Boolean = !availability.failed && prefs.getBoolean(PREF_KEY, false) &&
            models.size == 2 && models.all { renderer.supports(it) }

        val interactor = native("com.android.systemui.statusbar.pipeline.mobile.domain.interactor.MobileIconsInteractorImpl")
        Hooks.constructors(interactor, intercept(after = after@{ param ->
                if (param.hasThrowable() || !prefs.getBoolean(PREF_KEY, false)) return@after
                try {
                    val combine = function(function3) { args -> canStack(listOf(args[0], args[1])) }
                    val transform = function(function3) { args ->
                        val icons = args[1] as List<*>
                        val input = if (icons.size == 2) {
                            val first = Reflect.callMethod(icons[0], "getSignalLevelIcon")
                            val second = Reflect.callMethod(icons[1], "getSignalLevelIcon")
                            combineFlows.call(first, second, combine)
                        } else flowOf.call(false)
                        emitAll.call(args[0], input, args[2])
                    }
                    val icons = Reflect.callMethod(param.thisObject, "getIcons")
                    Reflect.setObjectField(param.thisObject, "isStackable", transformLatest.call(icons, transform))
                    availability.ready = true
                } catch (_: Throwable) {
                    availability.failed = true
                    Hooks.log("NothingEnhancer:StackedMobile Native flow integration unavailable")
                }
            }))
        val kairos = native("com.android.systemui.statusbar.pipeline.mobile.domain.interactor.MobileIconsInteractorKairosImpl")
        Hooks.constructors(kairos, intercept(after = after@{ param ->
                if (param.hasThrowable() || !prefs.getBoolean(PREF_KEY, false)) return@after
                try {
                    val combine = function(function2) { args -> canStack(args[1] as List<*>) }
                    val transform = function(function2) { args ->
                        val icons = (args[1] as Map<*, *>).values
                        if (icons.size != 2) stateOf.call(false) else {
                            val inputs = icons.map { Reflect.callMethod(it, "getSignalLevelIcon") }
                            combineStates.call(inputs, combine)
                        }
                    }
                    val icons = Reflect.callMethod(param.thisObject, "getIcons")
                    Reflect.setObjectField(param.thisObject, "isStackable", flatMap.call(icons, transform))
                    availability.ready = true
                } catch (_: Throwable) {
                    availability.failed = true
                    Hooks.log("NothingEnhancer:StackedMobile Native Kairos integration unavailable")
                }
            }))
        val bindable = native("com.android.systemui.statusbar.pipeline.mobile.ui.StackedMobileBindableIcon")
        Hooks.constructors(bindable, intercept(after = { param ->
                if (!param.hasThrowable()) {
                    val slot = Reflect.callMethod(param.thisObject, "getSlot") as String
                    availability.slot = slot
                    detectedSlot = slot
                }
            }))
        Hooks.methods(bindable, "getShouldBindIcon", intercept(after = { param ->
                if (!param.hasThrowable() && availability.ready && !availability.failed && prefs.getBoolean(PREF_KEY, false)) param.result = true
            }))
        val controller = native("com.android.systemui.statusbar.phone.ui.StatusBarIconControllerImpl")
        val iconList = native("com.android.systemui.statusbar.phone.ui.StatusBarIconList")
        Hooks.constructors(controller, intercept(before = before@{ param ->
                if (!availability.ready || availability.failed || !prefs.getBoolean(PREF_KEY, false)) return@before
                val name = availability.slot ?: return@before
                val list = param.args.firstOrNull { iconList.isInstance(it) } ?: return@before
                val slot = requireNotNull(Reflect.callMethod(list, "getSlot", name))
                @Suppress("UNCHECKED_CAST")
                val slots = Reflect.getObjectField(list, "mSlots") as MutableList<Any>
                val mobile = slots.firstOrNull { Reflect.callMethod(it, "getName") == "mobile" } ?: return@before
                slots.remove(slot)
                slots.add(slots.indexOf(mobile) + 1, slot)
            }))
    }

    private fun function(type: Class<*>, invoke: (Array<out Any?>) -> Any?): Any =
        Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "invoke" -> invoke(args ?: emptyArray())
                "equals" -> proxy === args?.firstOrNull()
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "NothingEnhancerNativeFunction"
                else -> null
            }
        }

    private fun Method.call(vararg args: Any?): Any? = try {
        invoke(null, *args)
    } catch (e: InvocationTargetException) {
        // Unwrap so CancellationException isn't masked.
        throw e.targetException
    }
}
