package com.nothing.enhancer.hooks

import android.app.Application
import android.util.Log
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap

data class HookScope(val packageName: String, val classLoader: ClassLoader)
internal typealias HookHandle = XposedInterface.HookHandle
internal typealias Hooker = XposedInterface.Hooker

private val EMPTY_ARGS = emptyArray<Any?>()

internal class HookCall(chain: XposedInterface.Chain) {
    val method: Executable = chain.executable
    val thisObject: Any? = chain.thisObject
    val args: Array<Any?> = chain.args.let { if (it.isEmpty()) EMPTY_ARGS else it.toTypedArray() }
    private var extras: MutableMap<String, Any?>? = null
    private var value: Any? = null
    internal var failure: Throwable? = null
    internal var returned = false
    var result: Any?
        get() = value
        set(result) { value = result; failure = null; returned = true }
    fun hasThrowable() = failure != null
    fun setObjectExtra(key: String, value: Any?) {
        val values = extras ?: mutableMapOf<String, Any?>().also { extras = it }
        values[key] = value
    }
    fun getObjectExtra(key: String): Any? = extras?.get(key)
    internal fun complete(result: Any?, error: Throwable?) { value = result; failure = error }
}

internal fun intercept(before: ((HookCall) -> Unit)? = null, after: ((HookCall) -> Unit)? = null,
    accepts: ((Any?) -> Boolean)? = null): XposedInterface.Hooker {
    val feature = Hooks.currentFeature
    return XposedInterface.Hooker { chain ->
        val accepted = try { accepts?.invoke(chain.thisObject) != false } catch (error: Throwable) {
            Hooks.callbackFailed(chain.executable, error, feature)
            false
        }
        if (!accepted) return@Hooker chain.proceed()
        val call = HookCall(chain)
        try { before?.invoke(call) } catch (error: Throwable) {
            if (call.args.isNotEmpty()) chain.args.toTypedArray().copyInto(call.args)
            call.returned = false; call.complete(null, null)
            Hooks.callbackFailed(chain.executable, error, feature)
        }
        if (!call.returned) {
            try { call.complete(chain.proceed(call.args), null) }
            catch (error: Throwable) { call.complete(null, error) }
        }
        val value = call.result; val error = call.failure
        try { after?.invoke(call) } catch (callbackError: Throwable) {
            call.complete(value, error); Hooks.callbackFailed(chain.executable, callbackError, feature)
        }
        call.failure?.let { throw it }
        call.result
    }
}

internal object Hooks {
    lateinit var api: XposedInterface
    var application: WeakReference<Application>? = null
    private data class Diagnostic(val method: Executable, val feature: String?, val type: Class<*>)
    private data class Installation(val feature: String?, val handles: MutableList<HookHandle>)
    private val warned = ConcurrentHashMap.newKeySet<Diagnostic>()
    private val unavailable = ConcurrentHashMap.newKeySet<String>()
    private val installation = ThreadLocal<Installation?>()
    val currentFeature: String? get() = installation.get()?.feature
    fun hook(method: Executable, interceptor: XposedInterface.Hooker): HookHandle = api.hook(method)
        .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE).intercept(interceptor)
        .also { installation.get()?.handles?.add(it) }
    fun install(feature: String? = null, block: () -> Unit) {
        val previous = installation.get()
        val handles = mutableListOf<HookHandle>()
        installation.set(Installation(feature ?: previous?.feature, handles))
        try { block(); previous?.handles?.addAll(handles) }
        catch (error: Throwable) {
            handles.asReversed().forEach { runCatching { it.unhook() } }
            throw error
        } finally {
            if (previous == null) installation.remove() else installation.set(previous)
        }
    }
    fun constructors(type: Class<*>, interceptor: XposedInterface.Hooker) =
        register(type.declaredConstructors.toList(), interceptor)
    fun methods(type: Class<*>, name: String, interceptor: XposedInterface.Hooker): Set<HookHandle> {
        val methods = type.declaredMethods.filter { it.name == name }
        if (methods.isEmpty()) {
            val error = NoSuchMethodException("${type.name}.$name")
            unavailable(currentFeature ?: type.simpleName, name, error)
            throw error
        }
        return register(methods, interceptor)
    }
    fun methodsIfPresent(type: Class<*>, name: String, interceptor: XposedInterface.Hooker) =
        register(type.declaredMethods.filter { it.name == name }, interceptor)
    private fun register(methods: List<Executable>, interceptor: XposedInterface.Hooker): Set<HookHandle> {
        val handles = mutableSetOf<HookHandle>()
        try { methods.forEach { handles.add(hook(it, interceptor)) } }
        catch (error: Throwable) {
            handles.forEach { runCatching { it.unhook() } }
            installation.get()?.handles?.removeAll(handles)
            throw error
        }
        return handles
    }
    fun method(type: Class<*>, name: String, vararg parameters: Any?): HookHandle {
        val hooker = parameters.last() as XposedInterface.Hooker
        val signature = parameters.dropLast(1).map { it as Class<*> }.toTypedArray()
        val method = try { Reflect.method(type, name, *signature) } catch (error: NoSuchMethodException) {
            unavailable(currentFeature ?: type.simpleName, name, error)
            throw error
        }
        return hook(method, hooker)
    }
    fun original(method: Executable, owner: Any?, args: Array<Any?>): Any? = when (method) {
        is Method -> api.getInvoker(method).setType(XposedInterface.Invoker.Type.ORIGIN).invoke(owner, *args)
        else -> error("Only existing methods may be invoked without hooks")
    }
    fun log(message: String) = api.log(Log.WARN, "NothingEnhancer", message)
    internal fun callbackFailed(method: Executable, error: Throwable, feature: String? = currentFeature) {
        if (warned.add(Diagnostic(method, feature, error.javaClass)))
            log("${feature ?: method.declaringClass.simpleName}.${method.name}: ${error.javaClass.simpleName}")
    }
    internal fun unavailable(feature: String, operation: String, error: Throwable) {
        val message = "$feature.$operation: ${error.javaClass.simpleName}"
        if (unavailable.add(message)) log(message)
    }
}
