package com.nothing.enhancer.hooks

import java.util.Collections
import java.util.WeakHashMap
import java.lang.ref.WeakReference

internal object StackedMobileIconAdapterHooks {
    fun install(loader: ClassLoader) {
        val adapter = Reflect.findClass(
            "com.android.systemui.statusbar.pipeline.mobile.ui.MobileUiAdapter", loader)
        val controller = Reflect.findClass("com.android.systemui.statusbar.phone.ui.StatusBarIconControllerImpl", loader)
        val sender = adapter.getDeclaredField("iconController").apply { isAccessible = true }
        val lastIds = adapter.getDeclaredField("lastValue").apply { isAccessible = true }
        require(sender.type.isAssignableFrom(controller) && List::class.java.isAssignableFrom(lastIds.type))
        val owners = Collections.synchronizedMap(WeakHashMap<Any, WeakReference<Any>>())
        Hooks.constructors(adapter, intercept(after = { call ->
            if (!call.hasThrowable()) call.thisObject?.let { owner ->
                owners[owner] = WeakReference(requireNotNull(sender.get(owner)))
            }
        }))
        // Sync MobileUiAdapter.lastValue with the IDs actually sent to the icon controller.
        Hooks.method(controller, "setNewMobileIconSubIds", List::class.java, intercept(after = after@{ call ->
            if (call.hasThrowable()) return@after
            val sent = (call.args[0] as List<*>).toList()
            val matching = synchronized(owners) { owners.entries.filter { it.value.get() === call.thisObject }.map { it.key } }
            matching.forEach { lastIds.set(it, sent) }
        }))
    }
}
