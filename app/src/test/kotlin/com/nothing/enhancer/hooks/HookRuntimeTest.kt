package com.nothing.enhancer.hooks

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.lang.reflect.Method
import java.lang.reflect.Proxy
import java.util.Collections
import org.junit.Assert.*
import org.junit.Test

class HookRuntimeTest {
    class Target(var value: Int = 0) {
        private var enabled = true
        fun add(amount: Int) = value + amount
        fun widened(amount: Long) = amount + value
        fun choice(value: Any?) = "object"
        fun choice(value: String?) = "string"
        fun ambiguous(value: CharSequence) = "text"
        fun ambiguous(value: java.io.Serializable) = "serializable"
        fun overload(value: Int) = value
        fun overload(value: String) = value
    }
    private val add = Target::class.java.getMethod("add", Int::class.javaPrimitiveType)

    private class Chain(
        private val method: Executable, private val receiver: Any?, arguments: Array<Any?>,
        private val original: (Any?, Array<Any?>) -> Any?
    ) : XposedInterface.Chain {
        private val values = Collections.unmodifiableList(arguments.toList())
        var proceeded = 0
        override fun getExecutable() = method
        override fun getThisObject() = receiver
        override fun getArgs() = values
        override fun getArg(index: Int): Any? = values[index]
        override fun proceed(): Any? = proceed(values.toTypedArray())
        override fun proceed(arguments: Array<Any?>): Any? { proceeded++; return original(receiver, arguments) }
        override fun proceedWith(receiver: Any): Any? = proceedWith(receiver, values.toTypedArray())
        override fun proceedWith(receiver: Any, arguments: Array<Any?>): Any? { proceeded++; return original(receiver, arguments) }
    }

    private class Framework {
        val callbacks = linkedMapOf<Executable, XposedInterface.Hooker>()
        val messages = mutableListOf<String>()
        var failAfter = Int.MAX_VALUE
        var registrations = 0
        var unhooks = 0
        var origin = 0
        val api: XposedInterface = proxy(XposedInterface::class.java) { _, method, args -> when (method.name) {
            "log" -> { messages.add(args!![2] as String); null }
            "hook" -> {
                val executable = args!![0] as Executable
                proxy(XposedInterface.HookBuilder::class.java) { self, member, values -> when (member.name) {
                    "setExceptionMode" -> { assertEquals(XposedInterface.ExceptionMode.PROTECTIVE, values!![0]); self }
                    "setPriority" -> self
                    "intercept" -> {
                        if (registrations++ == failAfter) throw IllegalStateException("injected")
                        callbacks[executable] = values!![0] as XposedInterface.Hooker
                        proxy(XposedInterface.HookHandle::class.java) { _, operation, _ -> when (operation.name) {
                            "unhook" -> { unhooks++; callbacks.remove(executable); null }
                            "getExecutable" -> executable
                            else -> error(operation.name)
                        } }
                    }
                    else -> error(member.name)
                } }
            }
            "getInvoker" -> {
                val executable = args!![0] as Method
                var type: XposedInterface.Invoker.Type = XposedInterface.Invoker.Type.Chain.FULL
                proxy(XposedInterface.Invoker::class.java) { self, member, values -> when (member.name) {
                    "setType" -> { type = values!![0] as XposedInterface.Invoker.Type; self }
                    "invoke" -> {
                        if (type == XposedInterface.Invoker.Type.ORIGIN) origin++
                        val receiver = values!![0]
                        @Suppress("UNCHECKED_CAST") val parameters = values[1] as Array<Any?>
                        executable.isAccessible = true
                        val chain = Chain(executable, receiver, parameters) { owner, actual -> executable.invoke(owner, *actual) }
                        if (type == XposedInterface.Invoker.Type.ORIGIN) chain.proceed()
                        else callbacks[executable]?.intercept(chain) ?: chain.proceed()
                    }
                    else -> error(member.name)
                } }
            }
            else -> error(method.name)
        } }
        init { Hooks.api = api }
    }

    @Test fun argumentsAreCopiedAndBeforeAfterShareOnlyThisInvocation() {
        val chain = Chain(add, Target(10), arrayOf(2)) { _, args -> args[0] }
        val hook = intercept(before = { it.args[0] = 4; it.setObjectExtra("value", 7) },
            after = { assertEquals(7, it.getObjectExtra("value")); it.result = (it.result as Int) + 1 })
        assertEquals(5, hook.intercept(chain)); assertEquals(2, chain.args[0]); assertEquals(1, chain.proceeded)
        assertThrows(UnsupportedOperationException::class.java) { (chain.args as MutableList)[0] = 9 }
        val second = Chain(add, null, arrayOf(0)) { _, _ -> 0 }
        intercept(before = { assertNull(it.getObjectExtra("value")) }).intercept(second)
    }

    @Test fun replacementSkipsOriginalButStillRunsAfterCallback() {
        val chain = Chain(add, null, arrayOf(1)) { _, _ -> fail("Original executed") }
        val result = intercept(before = { it.result = 20 }, after = { it.result = (it.result as Int) + 3 }).intercept(chain)
        assertEquals(23, result); assertEquals(0, chain.proceeded)
    }

    @Test fun nativeExceptionIsPreservedAndCleanupStillRuns() {
        val native = IllegalArgumentException("native fixture failure")
        var cleaned = false
        val chain = Chain(add, Target(), arrayOf(1)) { _, _ -> throw native }
        val thrown = assertThrows(IllegalArgumentException::class.java) {
            intercept(before = { it.setObjectExtra("entered", true) }, after = {
                assertTrue(it.hasThrowable()); cleaned = it.getObjectExtra("entered") == true
            }).intercept(chain)
        }
        assertSame(native, thrown); assertTrue(cleaned)
    }

    @Test fun callbackFailuresCannotReplaceNativeResultOrException() {
        val framework = Framework()
        val chain = Chain(add, null, arrayOf(2)) { _, args -> args[0] }
        assertEquals(2, intercept(before = { it.args[0] = 99; it.result = 7; error("private fixture detail") },
            after = { it.result = 88; error("private fixture detail") }).intercept(chain))
        assertEquals(1, framework.messages.size)
        assertTrue(framework.messages.single().contains("Target.add: IllegalStateException"))
        assertFalse(framework.messages.single().contains("private fixture detail"))
        val native = IllegalStateException("native")
        val failing = Chain(add, null, emptyArray()) { _, _ -> throw native }
        assertSame(native, assertThrows(IllegalStateException::class.java) {
            intercept(after = { error("callback") }).intercept(failing)
        })
    }

    @Test fun constructorHasAllocatedReceiverAndReturnsVoid() {
        val target = Target()
        val constructor = Target::class.java.getConstructor(Int::class.javaPrimitiveType)
        val chain = Chain(constructor, target, arrayOf(1)) { owner, args -> (owner as Target).value = args[0] as Int; null }
        assertNull(intercept(before = { it.args[0] = 8 }, after = { assertSame(target, it.thisObject); assertEquals(8, target.value) }).intercept(chain))
    }

    @Test fun originalInvokerBypassesFullHookChainAndHandlesAreRemovable() {
        val framework = Framework()
        val handle = Hooks.hook(add, intercept(before = { it.result = 50 }))
        assertEquals(50, Reflect.callMethod(Target(2), "add", 3))
        assertEquals(5, Hooks.original(add, Target(2), arrayOf(3))); assertEquals(1, framework.origin)
        handle.unhook(); handle.unhook(); assertEquals(5, Reflect.callMethod(Target(2), "add", 3))
    }

    @Test fun bulkInstallationRollsBackOnlyItsOwnHandles() {
        val framework = Framework()
        Hooks.hook(add, intercept())
        framework.failAfter = framework.registrations + 1
        assertThrows(IllegalStateException::class.java) { Hooks.methods(Target::class.java, "overload", intercept()) }
        assertEquals(setOf(add), framework.callbacks.keys)
    }

    @Test fun earlyReceiverFilterDoesNotReadOrCopyUnrelatedArguments() {
        var readArguments = false
        val chain = object : XposedInterface.Chain by Chain(add, Target(), arrayOf(3), { _, _ -> 9 }) {
            override fun getArgs(): List<Any?> { readArguments = true; error("Unrelated arguments copied") }
        }
        assertEquals(9, intercept(accepts = { false }, before = { fail("Callback executed") }).intercept(chain))
        assertFalse(readArguments)
        val native = IllegalArgumentException("native")
        val failing = Chain(add, Target(), emptyArray()) { _, _ -> throw native }
        assertSame(native, assertThrows(IllegalArgumentException::class.java) {
            intercept(accepts = { false }).intercept(failing)
        })
    }

    @Test fun requiredMethodsRejectMissingSchemaButOptionalMethodsAreExplicit() {
        Framework()
        assertThrows(NoSuchMethodException::class.java) { Hooks.methods(Target::class.java, "missing", intercept()) }
        assertTrue(Hooks.methodsIfPresent(Target::class.java, "missing", intercept()).isEmpty())
    }

    @Test fun bulkFailureInsideFeatureDoesNotUnhookTheSameHandleTwice() {
        val framework = Framework()
        framework.failAfter = 1
        assertThrows(IllegalStateException::class.java) {
            Hooks.install("bulk") { Hooks.methods(Target::class.java, "overload", intercept()) }
        }
        assertEquals(1, framework.unhooks)
        assertTrue(framework.callbacks.isEmpty())
    }

    @Test fun diagnosticsRetainFeatureAndMethodButNeverExceptionMessages() {
        val framework = Framework()
        lateinit var hook: XposedInterface.Hooker
        Hooks.install("fixture-feature") { hook = intercept(before = { error("private payload") }) }
        assertEquals(4, hook.intercept(Chain(add, Target(), arrayOf(4)) { _, args -> args[0] }))
        assertEquals("fixture-feature.add: IllegalStateException", framework.messages.single())
    }

    @Test fun featureInstallationRollsBackNestedScopesButKeepsUnrelatedHooks() {
        val framework = Framework()
        Hooks.hook(add, intercept())
        assertThrows(IllegalStateException::class.java) {
            Hooks.install {
                Hooks.install { Hooks.hook(Target::class.java.getMethod("widened", Long::class.javaPrimitiveType), intercept()) }
                Hooks.hook(Target::class.java.getMethod("choice", String::class.java), intercept())
                error("injected feature failure")
            }
        }
        assertEquals(setOf(add), framework.callbacks.keys)
        Hooks.install { Hooks.hook(Target::class.java.getMethod("choice", String::class.java), intercept()) }
        assertEquals(2, framework.callbacks.size)
    }

    @Test fun pinRecoveryStateDoesNotRetainNativeChildViews() {
        val key = Class.forName("${PinScrambleHooks::class.java.name}\$Key")
        val views = key.declaredFields.filter { it.name in setOf("view", "text", "letters") }
        assertEquals(3, views.size)
        assertTrue(views.all { it.type == java.lang.ref.WeakReference::class.java })
    }

    @Test fun reflectionResolvesPrivateFieldsSpecificOverloadsAndNumericWidening() {
        Framework()
        val target = Target(4)
        assertTrue(Reflect.getBooleanField(target, "enabled")); Reflect.setBooleanField(target, "enabled", false)
        assertFalse(Reflect.getBooleanField(target, "enabled"))
        assertEquals("string", Reflect.callMethod(target, "choice", "x"))
        assertEquals("string", Reflect.callMethod(target, "choice", null))
        assertEquals(7L, Reflect.callMethod(target, "widened", 3))
        assertThrows(NoSuchMethodException::class.java) { Reflect.callMethod(target, "ambiguous", "x") }
        Reflect.setAdditionalInstanceField(target, "test", 4); assertEquals(4, Reflect.removeAdditionalInstanceField(target, "test"))
        assertNull(Reflect.getAdditionalInstanceField(target, "test"))
    }

    companion object {
        @Suppress("UNCHECKED_CAST") private fun <T> proxy(type: Class<T>, body: (Any, Method, Array<out Any?>?) -> Any?): T =
            Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { self, method, args ->
                when (method.name) {
                    "hashCode" -> System.identityHashCode(self)
                    "equals" -> self === args?.get(0)
                    "toString" -> "API101 test interface"
                    else -> body(self, method, args)
                }
            } as T
    }
}
