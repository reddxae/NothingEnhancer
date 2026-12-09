package com.nothing.enhancer.hooks

import android.content.Context
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class Prefs(private val isSystemServer: Boolean = false) {

    @Volatile
    private var cache: Map<String, Any> = emptyMap()
    private val listeners = java.util.concurrent.CopyOnWriteArrayList<() -> Unit>()

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    private fun notifyListeners() {
        for (l in listeners) {
            try {
                l.invoke()
            } catch (error: Throwable) { Hooks.unavailable("Prefs", "listener", error) }
        }
    }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var initialized = false

    @Volatile
    private var observerRegistered = false

    @Volatile
    private var lastReload = 0L

    private val reloading = AtomicBoolean(false)
    private val reloadRequested = AtomicBoolean(false)

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "NothingEnhancer-RemotePrefs").apply { isDaemon = true }
    }

    private val observerHandler by lazy {
        val thread = HandlerThread("NothingEnhancer-PrefObserver").apply {
            isDaemon = true
            start()
        }
        Handler(thread.looper)
    }

    fun init(context: Context) {
        if (appContext == null) {
            appContext = context.applicationContext ?: context
        }
        triggerReload(waitIfFirstLoad = !isSystemServer)
    }

    private fun resolveContext(): Context? {
        appContext?.let { return it }
        if (!isSystemServer) {
            try {
                val app = Hooks.application?.get()
                if (app != null) {
                    appContext = app
                    return app
                }
            } catch (error: Throwable) { Hooks.unavailable("Prefs", "observer", error) }
        }
        return null
    }

    private fun ensureObserver(ctx: Context?) {
        if (observerRegistered || ctx == null) return
        synchronized(this) {
            if (observerRegistered) return
            try {
                val observer = object : ContentObserver(observerHandler) {
                    override fun onChange(selfChange: Boolean, uri: Uri?) {
                        triggerReload(waitIfFirstLoad = false)
                    }
                }
                ctx.contentResolver.registerContentObserver(
                    RemotePreferenceProvider.CONTENT_URI,
                    true,
                    observer
                )
                observerRegistered = true
            } catch (_: Throwable) {}
        }
    }

    private fun triggerReload(waitIfFirstLoad: Boolean) {
        val ctx = resolveContext() ?: return
        reloadRequested.set(true)
        if (!reloading.compareAndSet(false, true)) return
        lastReload = SystemClock.elapsedRealtime()

        val future = executor.submit {
            try {
                ensureObserver(ctx)
                do {
                    reloadRequested.set(false)
                    reloadFromProvider(ctx)
                } while (reloadRequested.get())
            } finally {
                reloading.set(false)
                if (reloadRequested.get()) triggerReload(waitIfFirstLoad = false)
            }
        }

        if (waitIfFirstLoad && !initialized) {
            try {
                future.get(150, TimeUnit.MILLISECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } catch (_: Exception) {}
        }
    }

    @Suppress("DEPRECATION")
    private fun reloadFromProvider(ctx: Context): Boolean {
        try {
            val resolver = ctx.contentResolver
            val bundle = try {
                resolver.call(
                    RemotePreferenceProvider.CONTENT_URI,
                    RemotePreferenceProvider.METHOD_GET_ALL,
                    null,
                    null
                )
            } catch (error: Throwable) {
                Hooks.unavailable("Prefs", "provider", error)
                null
            }

            if (bundle != null) {
                val updated = HashMap<String, Any>()
                for (key in bundle.keySet()) {
                    val value = bundle.get(key)
                    if (value != null) {
                        updated[key] = value
                    }
                }
                val changed = !initialized || cache != updated
                cache = updated
                initialized = true
                lastReload = SystemClock.elapsedRealtime()
                if (changed) notifyListeners()
                return true
            }
        } catch (error: Throwable) { Hooks.unavailable("Prefs", "snapshot", error) }
        return false
    }

    private fun maybeReload() {
        // system_server reloads only via events/observer, never from getter hot paths.
        if (isSystemServer) return

        if (!initialized || !observerRegistered) {
            val now = SystemClock.elapsedRealtime()
            if (now - lastReload >= 1_000L) {
                triggerReload(waitIfFirstLoad = false)
            }
        }
    }

    fun getBoolean(key: String, default: Boolean): Boolean {
        maybeReload()
        return when (val v = cache[key]) {
            is Boolean -> v
            is String -> v.toBooleanStrictOrNull() ?: default
            is Number -> v.toInt() != 0
            else -> default
        }
    }

    fun getString(key: String, default: String): String {
        maybeReload()
        return cache[key]?.toString() ?: default
    }

    fun getInt(key: String, default: Int): Int {
        maybeReload()
        return when (val v = cache[key]) {
            is Int -> v
            is Number -> v.toInt()
            is String -> v.toIntOrNull() ?: default
            else -> default
        }
    }

    fun forceReload() {
        triggerReload(waitIfFirstLoad = false)
    }

    fun refresh(callback: (Boolean) -> Unit) {
        executor.execute {
            val ctx = resolveContext()
            val loaded = ctx != null && reloadFromProvider(ctx)
            callback(loaded)
        }
    }
}
