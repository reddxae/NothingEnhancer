package com.nothing.enhancer.hooks

internal object PreferenceMigration {
    fun missingValues(legacy: Map<String, *>, current: Map<String, *>): Map<String, Any> =
        legacy.filter { (key, value) -> !current.containsKey(key) && supported(value) }
            .mapValues { (_, value) -> requireNotNull(value) }

    private fun supported(value: Any?): Boolean = value is Boolean || value is Int || value is Long ||
        value is Float || value is String || (value is Set<*> && value.all { it is String })
}
