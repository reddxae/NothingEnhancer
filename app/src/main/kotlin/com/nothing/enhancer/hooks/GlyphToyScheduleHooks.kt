package com.nothing.enhancer.hooks

import android.annotation.SuppressLint
import android.app.ActivityManager
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.os.Binder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import java.util.TimeZone

class GlyphToyScheduleHooks : HookModule {
    companion object {
        const val PREF_ENABLED = SettingKeys.GLYPH_TOY_AOD_SCHEDULE
        const val PREF_START = SettingKeys.GLYPH_TOY_AOD_START
        const val PREF_END = SettingKeys.GLYPH_TOY_AOD_END
        const val ACTION_TICK = "com.nothing.enhancer.GLYPH_TOY_SCHEDULE_TICK"
        const val SETTING_TOY_AOD_SWITCH = "toy_aod_switch"
        const val SETTING_TOY_AOD_FORCED_OFF = "toy_aod_forced_off_by_battery"
        private const val REQUEST_CODE = 0x4754414F
    }

    private data class Config(val enabled: Boolean, val startMinute: Int, val endMinute: Int)

    @Volatile private var registered = false
    @Volatile private var lastSelfOffWriteElapsedMs = 0L
    private val lock = Any()
    private var lastConfig: Config? = null
    private var pendingSwitchCheck: Runnable? = null

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != "android") return
        val ams = Reflect.findClassIfExists("com.android.server.am.ActivityManagerService", scope.classLoader) ?: return
        val ready = ams.declaredMethods.filter { it.name == "systemReady" }
        if (ready.isEmpty()) return

        val mainHandler = Handler(Looper.getMainLooper())
        val hooker = intercept(after = after@{ param ->
            if (param.hasThrowable() || registered) return@after
            val context = Reflect.getObjectField(param.thisObject, "mContext") as? Context ?: return@after
            registered = true
            registerReceivers(context, prefs, mainHandler)
            registerSwitchObserver(context, prefs, mainHandler)
            prefs.addListener {
                mainHandler.post { onPreferencesChanged(context, prefs) }
            }
            mainHandler.post { onPreferencesChanged(context, prefs) }
        })
        ready.forEach { Hooks.hook(it, hooker) }
    }

    private fun registerReceivers(context: Context, prefs: Prefs, handler: Handler) {
        val tickReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                if (intent.action != ACTION_TICK) return
                applyCurrentSchedule(ctx, prefs)
            }
        }
        context.registerReceiver(tickReceiver, IntentFilter(ACTION_TICK), Context.RECEIVER_NOT_EXPORTED)

        val timeReceiver = object : BroadcastReceiver() {
            override fun onReceive(ctx: Context, intent: Intent) {
                handler.post { applyCurrentSchedule(ctx, prefs) }
            }
        }
        val timeFilter = IntentFilter().apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction("android.intent.action.USER_SWITCHED")
        }
        context.registerReceiver(timeReceiver, timeFilter, Context.RECEIVER_EXPORTED)
    }

    private fun registerSwitchObserver(context: Context, prefs: Prefs, handler: Handler) {
        val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) {
                onSystemSwitchChanged(context, prefs, handler)
            }
        }
        val uri = Settings.System.getUriFor(SETTING_TOY_AOD_SWITCH)
        val token = Binder.clearCallingIdentity()
        try {
            val registeredAllUsers = runCatching {
                Reflect.callMethod(
                    context.contentResolver,
                    "registerContentObserver",
                    uri,
                    false,
                    observer,
                    -1, // UserHandle.USER_ALL
                )
                true
            }.getOrDefault(false)
            if (!registeredAllUsers) {
                context.contentResolver.registerContentObserver(uri, false, observer)
            }
        } catch (t: Throwable) {
            Hooks.unavailable("GlyphToySchedule", "registerSwitchObserver", t)
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun onSystemSwitchChanged(context: Context, prefs: Prefs, handler: Handler) {
        val token = Binder.clearCallingIdentity()
        val currentSwitch = try {
            getSystemIntForUser(context.contentResolver, SETTING_TOY_AOD_SWITCH, 0, currentUserId()) == 1
        } catch (_: Throwable) {
            return
        } finally {
            Binder.restoreCallingIdentity(token)
        }
        if (currentSwitch) {
            // System switch was turned ON -> any prior self-off write is superseded.
            lastSelfOffWriteElapsedMs = 0L
            pendingSwitchCheck?.let { handler.removeCallbacks(it) }
            pendingSwitchCheck = null
            return
        }
        val selfWriteAt = lastSelfOffWriteElapsedMs
        val isSelfWrite = selfWriteAt > 0L &&
            (SystemClock.elapsedRealtime() - selfWriteAt) < GlyphToySchedulePolicy.SELF_OFF_GUARD_MS
        if (isSelfWrite) return

        // Delay briefly so LowBatteryHelper can write toy_aod_forced_off_by_battery=1 right after toy_aod_switch=0.
        pendingSwitchCheck?.let { handler.removeCallbacks(it) }
        val check = Runnable {
            pendingSwitchCheck = null
            verifyAndDisableIfUserTurnedOff(context, prefs)
        }
        pendingSwitchCheck = check
        handler.postDelayed(check, GlyphToySchedulePolicy.LOW_BATTERY_DEBOUNCE_MS)
    }

    private fun verifyAndDisableIfUserTurnedOff(context: Context, prefs: Prefs) {
        val scheduleEnabled = prefs.getBoolean(PREF_ENABLED, false)
        val token = Binder.clearCallingIdentity()
        val systemSwitchOn: Boolean
        val forcedOff: Boolean
        try {
            val resolver = context.contentResolver
            val userId = currentUserId()
            systemSwitchOn = getSystemIntForUser(resolver, SETTING_TOY_AOD_SWITCH, 0, userId) == 1
            forcedOff = getSystemIntForUser(resolver, SETTING_TOY_AOD_FORCED_OFF, 0, userId) == 1
        } catch (_: Throwable) {
            return
        } finally {
            Binder.restoreCallingIdentity(token)
        }
        val selfWriteAt = lastSelfOffWriteElapsedMs
        val isSelfWrite = selfWriteAt > 0L &&
            (SystemClock.elapsedRealtime() - selfWriteAt) < GlyphToySchedulePolicy.SELF_OFF_GUARD_MS
        if (!GlyphToySchedulePolicy.shouldDisableScheduleOnSystemSwitchChange(
                scheduleEnabled = scheduleEnabled,
                systemSwitchEnabled = systemSwitchOn,
                forcedOffByBattery = forcedOff,
                isSelfOffWrite = isSelfWrite,
            )
        ) {
            return
        }
        synchronized(lock) {
            lastConfig = lastConfig?.copy(enabled = false)
        }
        cancelAlarm(context)
        disableSchedulePreference(context, prefs)
    }

    private fun disableSchedulePreference(context: Context, prefs: Prefs) {
        Thread({
            try {
                val identity = Binder.clearCallingIdentity()
                try {
                    context.contentResolver.call(
                        RemotePreferenceProvider.CONTENT_URI,
                        RemotePreferenceProvider.METHOD_DISABLE_GLYPH_TOY_SCHEDULE,
                        null,
                        null,
                    )
                } finally {
                    Binder.restoreCallingIdentity(identity)
                }
            } catch (t: Throwable) {
                Hooks.unavailable("GlyphToySchedule", "disableSchedulePreference", t)
            } finally {
                prefs.forceReload()
            }
        }, "NothingEnhancer-GlyphDisable").apply { isDaemon = true }.start()
    }

    private fun readConfig(prefs: Prefs): Config {
        val enabled = prefs.getBoolean(PREF_ENABLED, false)
        val start = GlyphToySchedulePolicy.normalizeMinute(
            prefs.getInt(PREF_START, GlyphToySchedulePolicy.DEFAULT_START_MINUTE),
            GlyphToySchedulePolicy.DEFAULT_START_MINUTE,
        )
        val end = GlyphToySchedulePolicy.normalizeMinute(
            prefs.getInt(PREF_END, GlyphToySchedulePolicy.DEFAULT_END_MINUTE),
            GlyphToySchedulePolicy.DEFAULT_END_MINUTE,
        )
        return Config(enabled, start, end)
    }

    private fun onPreferencesChanged(context: Context, prefs: Prefs) {
        val current = readConfig(prefs)
        val shouldApply: Boolean
        synchronized(lock) {
            if (current == lastConfig) return
            lastConfig = current
            shouldApply = current.enabled
        }
        if (!shouldApply) {
            cancelAlarm(context)
            return
        }
        applySchedule(context, current)
    }

    private fun applyCurrentSchedule(context: Context, prefs: Prefs) {
        val current = readConfig(prefs)
        synchronized(lock) { lastConfig = current }
        if (!current.enabled) {
            cancelAlarm(context)
            return
        }
        applySchedule(context, current)
    }

    private fun applySchedule(context: Context, config: Config) {
        val nowMillis = System.currentTimeMillis()
        val tz = TimeZone.getDefault()
        if (config.startMinute == config.endMinute) {
            cancelAlarm(context)
            return
        }
        val active = GlyphToySchedulePolicy.isActive(
            GlyphToySchedulePolicy.minuteOfDay(nowMillis, tz),
            config.startMinute,
            config.endMinute,
        )
        updateToyAodSwitch(context, active)
        val next = GlyphToySchedulePolicy.nextBoundaryMillis(nowMillis, config.startMinute, config.endMinute, tz)
        if (next != null) scheduleAlarm(context, next) else cancelAlarm(context)
    }

    private fun updateToyAodSwitch(context: Context, targetOn: Boolean) {
        val token = Binder.clearCallingIdentity()
        try {
            val resolver = context.contentResolver
            val userId = currentUserId()
            val forcedOff = getSystemIntForUser(resolver, SETTING_TOY_AOD_FORCED_OFF, 0, userId) == 1
            if (targetOn) {
                if (forcedOff) return
                val current = getSystemIntForUser(resolver, SETTING_TOY_AOD_SWITCH, 0, userId)
                if (current != 1) {
                    lastSelfOffWriteElapsedMs = 0L
                    putSystemIntForUser(resolver, SETTING_TOY_AOD_SWITCH, 1, userId)
                }
            } else {
                if (forcedOff) {
                    putSystemIntForUser(resolver, SETTING_TOY_AOD_FORCED_OFF, 0, userId)
                }
                val current = getSystemIntForUser(resolver, SETTING_TOY_AOD_SWITCH, 0, userId)
                if (current != 0) {
                    lastSelfOffWriteElapsedMs = SystemClock.elapsedRealtime()
                    putSystemIntForUser(resolver, SETTING_TOY_AOD_SWITCH, 0, userId)
                }
            }
        } catch (t: Throwable) {
            Hooks.unavailable("GlyphToySchedule", "updateToyAodSwitch", t)
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun alarmPendingIntent(context: Context): PendingIntent {
        val intent = Intent(ACTION_TICK).setPackage("android")
        return PendingIntent.getBroadcast(
            context,
            REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    @SuppressLint("MissingPermission")
    private fun scheduleAlarm(context: Context, triggerAtMillis: Long) {
        val token = Binder.clearCallingIdentity()
        try {
            val manager = context.getSystemService(AlarmManager::class.java) ?: return
            manager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, alarmPendingIntent(context))
        } catch (t: Throwable) {
            Hooks.unavailable("GlyphToySchedule", "scheduleAlarm", t)
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun cancelAlarm(context: Context) {
        val token = Binder.clearCallingIdentity()
        try {
            val manager = context.getSystemService(AlarmManager::class.java) ?: return
            manager.cancel(alarmPendingIntent(context))
        } catch (_: Throwable) {
        } finally {
            Binder.restoreCallingIdentity(token)
        }
    }

    private fun currentUserId(): Int = runCatching {
        Reflect.callStaticMethod(ActivityManager::class.java, "getCurrentUser") as Int
    }.getOrDefault(0)

    private fun getSystemIntForUser(resolver: ContentResolver, key: String, default: Int, userId: Int): Int =
        runCatching {
            Reflect.callStaticMethod(Settings.System::class.java, "getIntForUser", resolver, key, default, userId) as Int
        }.getOrElse {
            Settings.System.getInt(resolver, key, default)
        }

    private fun putSystemIntForUser(resolver: ContentResolver, key: String, value: Int, userId: Int) {
        val written = runCatching {
            Reflect.callStaticMethod(Settings.System::class.java, "putIntForUser", resolver, key, value, userId)
            true
        }.getOrDefault(false)
        if (!written) {
            Settings.System.putInt(resolver, key, value)
        }
    }
}
