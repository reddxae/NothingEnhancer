package com.nothing.enhancer.hooks

import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager
import android.system.Os
import com.nothing.enhancer.MainHook
import java.io.File

internal object SettingsStore {
    private const val MERGED = "_ce_merge_v2"
    private var migratedThisProcess = false
    private var retryCommit = false

    @Synchronized
    fun open(context: Context): SharedPreferences {
        val device = context.createDeviceProtectedStorageContext()
        val target = device.getSharedPreferences(MainHook.PREFS_NAME, Context.MODE_PRIVATE)
        if (migratedThisProcess) return target
        val users = context.getSystemService(UserManager::class.java) ?: return target
        if (!users.isUserUnlocked) return target
        try {
            val credential = context.createPackageContext(context.packageName, 0)
            check(!credential.isDeviceProtectedStorage)
            if (target.all[MERGED] != true || retryCommit) {
                val legacy = credential.getSharedPreferences(MainHook.PREFS_NAME, Context.MODE_PRIVATE)
                val missing = PreferenceMigration.missingValues(legacy.all, target.all)
                val editor = target.edit()
                for ((key, value) in missing) {
                    when (value) {
                        is Boolean -> editor.putBoolean(key, value)
                        is Int -> editor.putInt(key, value)
                        is Long -> editor.putLong(key, value)
                        is Float -> editor.putFloat(key, value)
                        is String -> editor.putString(key, value)
                        is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
                    }
                }
                if (!editor.putBoolean(MERGED, true).commit()) {
                    retryCommit = true
                    return target
                }
                retryCommit = false
            }
            secureLegacyFile(credential)
            secureLegacyFile(device)
            migratedThisProcess = true
        } catch (_: Exception) {
        }
        return target
    }

    private fun secureLegacyFile(context: Context) {
        val directory = File(context.dataDir, "shared_prefs")
        if (!directory.exists()) return
        Os.chmod(directory.path, 0b111000000)
        for (suffix in listOf(".xml", ".xml.bak")) {
            val file = File(directory, MainHook.PREFS_NAME + suffix)
            if (file.exists()) Os.chmod(file.path, 0b110000000)
        }
    }
}
