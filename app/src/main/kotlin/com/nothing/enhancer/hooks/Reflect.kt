package com.nothing.enhancer.hooks

import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Field
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

internal object Reflect {
    private val fields = ConcurrentHashMap<Pair<Class<*>, String>, Field>()
    private data class Call(val type: Class<*>, val name: String, val arguments: List<Class<*>?>, val static: Boolean)
    private val calls = ConcurrentHashMap<Call, Method>()
    private val data = WeakHashMap<Any, MutableMap<String, Any?>>()
    private val boxed = mapOf(Boolean::class.javaPrimitiveType to java.lang.Boolean::class.java,
        Byte::class.javaPrimitiveType to java.lang.Byte::class.java, Short::class.javaPrimitiveType to java.lang.Short::class.java,
        Int::class.javaPrimitiveType to java.lang.Integer::class.java, Long::class.javaPrimitiveType to java.lang.Long::class.java,
        Float::class.javaPrimitiveType to java.lang.Float::class.java, Double::class.javaPrimitiveType to java.lang.Double::class.java,
        Char::class.javaPrimitiveType to java.lang.Character::class.java)
    private val numbers = listOf(java.lang.Byte::class.java, java.lang.Short::class.java,
        java.lang.Integer::class.java, java.lang.Long::class.java, java.lang.Float::class.java, java.lang.Double::class.java)
    fun findClass(name: String, loader: ClassLoader?) = Class.forName(name, false, loader)
    fun findClassIfExists(name: String, loader: ClassLoader?): Class<*>? = try { findClass(name, loader) }
        catch (_: ClassNotFoundException) { null }
    private fun hierarchy(type: Class<*>) = generateSequence(type) { it.superclass }
    private fun field(type: Class<*>, name: String) = fields.getOrPut(type to name) {
        hierarchy(type).mapNotNull { candidate -> runCatching { candidate.getDeclaredField(name) }.getOrNull() }
            .firstOrNull()?.apply { isAccessible = true } ?: throw NoSuchFieldException(name)
    }
    fun method(type: Class<*>, name: String, vararg parameters: Class<*>): Method = hierarchy(type)
        .mapNotNull { runCatching { it.getDeclaredMethod(name, *parameters) }.getOrNull() }
        .firstOrNull()?.apply { isAccessible = true } ?: throw NoSuchMethodException(name)
    fun getObjectField(owner: Any?, name: String) = field(requireNotNull(owner).javaClass, name).get(owner)
    fun getBooleanField(owner: Any?, name: String) = field(requireNotNull(owner).javaClass, name).getBoolean(owner)
    fun getIntField(owner: Any?, name: String) = field(requireNotNull(owner).javaClass, name).getInt(owner)
    fun setObjectField(owner: Any?, name: String, value: Any?) = field(requireNotNull(owner).javaClass, name).set(owner, value)
    fun setBooleanField(owner: Any?, name: String, value: Boolean) = field(requireNotNull(owner).javaClass, name).setBoolean(owner, value)
    fun setIntField(owner: Any?, name: String, value: Int) = field(requireNotNull(owner).javaClass, name).setInt(owner, value)
    fun getStaticObjectField(type: Class<*>, name: String) = field(type, name).get(null)
    fun getStaticIntField(type: Class<*>, name: String) = field(type, name).getInt(null)
    fun getStaticFloatField(type: Class<*>, name: String) = field(type, name).getFloat(null)
    fun callMethod(owner: Any?, name: String, vararg args: Any?): Any? = invoke(requireNotNull(owner).javaClass, owner, name, args)
    fun callStaticMethod(type: Class<*>, name: String, vararg args: Any?): Any? = invoke(type, null, name, args)
    private fun invoke(type: Class<*>, owner: Any?, name: String, args: Array<out Any?>): Any? {
        val key = Call(type, name, if (args.isEmpty()) emptyList() else args.map { it?.javaClass }, owner == null)
        val member = calls.getOrPut(key) {
            val candidates = (hierarchy(type).flatMap { it.declaredMethods.asSequence() } + type.methods.asSequence())
                .filter { it.name == name && it.parameterCount == args.size && Modifier.isStatic(it.modifiers) == (owner == null) }
                .distinctBy { it.parameterTypes.toList() }
                .mapNotNull { member ->
                    val costs = member.parameterTypes.indices.map { score(member.parameterTypes[it], args[it]?.javaClass) }
                    if (costs.any { it == null }) null else member to costs.sumOf { it!! }
                }.toList()
            val cost = candidates.minOfOrNull { it.second } ?: throw NoSuchMethodException(name)
            val best = candidates.filter { it.second == cost }.map { it.first }
            best.singleOrNull { candidate -> best.all { other -> candidate.parameterTypes.indices.all { index ->
                val expected = other.parameterTypes[index]; val actual = candidate.parameterTypes[index]
                (boxed[expected] ?: expected).isAssignableFrom(boxed[actual] ?: actual)
            } } }?.apply { isAccessible = true } ?: throw NoSuchMethodException("Ambiguous method: $name")
        }
        return try { Hooks.api.getInvoker(member).setType(XposedInterface.Invoker.Type.Chain.FULL).invoke(owner, *args) }
        catch (error: InvocationTargetException) { throw (error.cause ?: error) }
    }
    private fun score(expected: Class<*>, actual: Class<*>?): Int? {
        if (actual == null) return if (expected.isPrimitive) null else 1
        val target = boxed[expected] ?: expected
        if (target == actual) return 0
        if (target.isAssignableFrom(actual)) return 1
        if (!expected.isPrimitive) return null
        val from = numbers.indexOf(actual); val to = numbers.indexOf(target)
        return if (from >= 0 && to > from) 4 + to - from else null
    }
    @Synchronized fun getAdditionalInstanceField(owner: Any?, name: String): Any? = data[owner]?.get(name)
    @Synchronized fun setAdditionalInstanceField(owner: Any?, name: String, value: Any?): Any? =
        data.getOrPut(requireNotNull(owner)) { mutableMapOf() }.put(name, value)
    @Synchronized fun removeAdditionalInstanceField(owner: Any?, name: String): Any? {
        val values = data[owner] ?: return null
        val removed = values.remove(name)
        if (values.isEmpty()) data.remove(owner)
        return removed
    }
}
