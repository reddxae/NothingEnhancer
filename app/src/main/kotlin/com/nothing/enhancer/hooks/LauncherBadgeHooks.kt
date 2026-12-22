package com.nothing.enhancer.hooks

import android.content.Context
import android.graphics.Path
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Process
import android.os.UserHandle
import android.util.Pair
import com.nothing.enhancer.MainHook

class LauncherBadgeHooks : HookModule {
    companion object {
        private const val BITMAP_INFO = "com.android.launcher3.icons.BitmapInfo"
        private const val USER_BADGE_DRAWABLE = "com.android.launcher3.icons.UserBadgeDrawable"
        private const val UTILITIES = "com.android.launcher3.Utilities"
        private const val ITEM_INFO = "com.android.launcher3.model.data.ItemInfo"
        private const val ITEM_INFO_WITH_ICON = "com.android.launcher3.model.data.ItemInfoWithIcon"
        private const val TASK_ICON_CACHE = "com.android.quickstep.TaskIconCache"
        private const val RECENTS_TASK = "com.android.systemui.shared.recents.model.Task"
        private const val FLAG_WORK = 1
        private const val FLAG_INSTANT = 2
        private const val FLAG_PRIVATE = 8
        private const val ITEM_TYPE_SHORTCUT = 1
        private const val ITEM_TYPE_DEEP_SHORTCUT = 6
    }

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_LAUNCHER) return
        val bitmapInfoClass = Reflect.findClassIfExists(BITMAP_INFO, scope.classLoader) ?: return
        val itemInfoWithIconClass = Reflect.findClassIfExists(ITEM_INFO_WITH_ICON, scope.classLoader)
        val taskIconDepth = ThreadLocal<Int>()

        val taskIconCacheClass = Reflect.findClassIfExists(TASK_ICON_CACHE, scope.classLoader)
        val taskClass = Reflect.findClassIfExists(RECENTS_TASK, scope.classLoader)
        val getCacheEntry = if (taskIconCacheClass != null && taskClass != null) {
            runCatching { Reflect.method(taskIconCacheClass, "getCacheEntry", taskClass) }.getOrNull()
        } else {
            null
        }
        if (getCacheEntry != null) {
            Hooks.hook(
                getCacheEntry,
                intercept(
                    before = { taskIconDepth.set((taskIconDepth.get() ?: 0) + 1) },
                    after = {
                        val next = (taskIconDepth.get() ?: 0) - 1
                        if (next <= 0) taskIconDepth.remove() else taskIconDepth.set(next)
                    },
                ),
            )
        }

        val getBadgeMethod = runCatching {
            Reflect.method(
                bitmapInfoClass,
                "getBadgeDrawable",
                Context::class.java,
                Boolean::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!,
                Path::class.java,
                String::class.java,
            )
        }.getOrNull() ?: return

        Hooks.hook(getBadgeMethod, intercept(before = before@{ call ->
            val info = call.thisObject ?: return@before
            val hideShortcut = prefs.getBoolean(SettingKeys.LAUNCHER_HIDE_SHORTCUT_BADGES, false)
            val hideWork = prefs.getBoolean(SettingKeys.LAUNCHER_HIDE_WORK_BADGES, false)
            if (!hideShortcut && !hideWork) return@before

            val badgeInfo = runCatching { Reflect.getObjectField(info, "badgeInfo") }.getOrNull()
            if (badgeInfo != null) {
                if (hideShortcut) call.result = null
                return@before
            }

            if (hideWork && (taskIconDepth.get() ?: 0) <= 0) {
                val flags = runCatching { Reflect.getIntField(info, "flags") }.getOrDefault(0)
                if ((flags and FLAG_WORK) != 0 && (flags and FLAG_INSTANT) == 0) {
                    call.result = null
                }
            }
        }))

        val withBadgeInfo = runCatching {
            Reflect.method(bitmapInfoClass, "withBadgeInfo", bitmapInfoClass)
        }.getOrNull()
        if (withBadgeInfo != null) {
            Hooks.hook(withBadgeInfo, intercept(before = before@{ call ->
                if (call.args[0] != null && prefs.getBoolean(SettingKeys.LAUNCHER_HIDE_SHORTCUT_BADGES, false)) {
                    call.args[0] = null
                }
            }))
        }

        val utilitiesClass = Reflect.findClassIfExists(UTILITIES, scope.classLoader) ?: return

        // FloatingIconView/DragView fall back to Utilities.getBadge when getBadgeDrawable is null.
        val utilGetBadge = runCatching {
            Reflect.method(
                utilitiesClass,
                "getBadge",
                Drawable::class.java,
                UserHandle::class.java,
                Context::class.java,
                Boolean::class.javaPrimitiveType!!,
            )
        }.getOrNull()
        if (utilGetBadge != null) {
            Hooks.hook(utilGetBadge, intercept(after = after@{ call ->
                if (call.hasThrowable()) return@after
                if (call.args[0] != null) return@after
                if (!prefs.getBoolean(SettingKeys.LAUNCHER_HIDE_WORK_BADGES, false)) return@after
                val result = call.result ?: return@after
                if (result.javaClass.name == USER_BADGE_DRAWABLE) {
                    call.result = ColorDrawable(0)
                }
            }))
        }

        // DragView.draw calls mBadge.draw without a null check, so return ColorDrawable(0).
        val itemInfoClass = Reflect.findClassIfExists(ITEM_INFO, scope.classLoader) ?: return
        val utilGetFullDrawable = runCatching {
            Reflect.method(
                utilitiesClass,
                "getFullDrawable",
                Context::class.java,
                itemInfoClass,
                Int::class.javaPrimitiveType!!,
                Int::class.javaPrimitiveType!!,
                Boolean::class.javaPrimitiveType!!,
                Drawable::class.java,
            )
        }.getOrNull()
        if (utilGetFullDrawable != null) {
            Hooks.hook(utilGetFullDrawable, intercept(after = after@{ call ->
                if (call.hasThrowable()) return@after
                val pair = call.result as? Pair<*, *> ?: return@after
                val badge = pair.second as? Drawable ?: return@after
                if (badge === pair.first) return@after
                val itemInfo = call.args[1] ?: return@after

                val hideShortcut = prefs.getBoolean(SettingKeys.LAUNCHER_HIDE_SHORTCUT_BADGES, false)
                val hideWork = prefs.getBoolean(SettingKeys.LAUNCHER_HIDE_WORK_BADGES, false)
                if (!hideShortcut && !hideWork) return@after

                val itemType = runCatching { Reflect.getIntField(itemInfo, "itemType") }.getOrDefault(-1)
                val bitmapInfo = if (itemInfoWithIconClass != null && itemInfoWithIconClass.isInstance(itemInfo)) {
                    runCatching { Reflect.getObjectField(itemInfo, "bitmap") }.getOrNull()
                } else {
                    null
                }
                val hasBadgeInfo = bitmapInfo != null &&
                    runCatching { Reflect.getObjectField(bitmapInfo, "badgeInfo") }.getOrNull() != null
                val isShortcut = itemType == ITEM_TYPE_DEEP_SHORTCUT || itemType == ITEM_TYPE_SHORTCUT || hasBadgeInfo

                if (isShortcut && hideShortcut) {
                    val user = runCatching { Reflect.getObjectField(itemInfo, "user") as? UserHandle }.getOrNull()
                    val context = call.args[0] as? Context
                    val isThemed = call.args[4] as? Boolean ?: false
                    val replacement: Drawable = if (!hideWork && user != null && context != null &&
                        user != Process.myUserHandle() && utilGetBadge != null) {
                        runCatching { utilGetBadge.invoke(null, null, user, context, isThemed) as? Drawable }
                            .getOrNull() ?: ColorDrawable(0)
                    } else {
                        ColorDrawable(0)
                    }
                    call.result = Pair.create(pair.first, replacement)
                    return@after
                }

                if (hideWork && badge.javaClass.name == USER_BADGE_DRAWABLE) {
                    val flags = bitmapInfo?.let { runCatching { Reflect.getIntField(it, "flags") }.getOrDefault(0) } ?: 0
                    val isNonWorkBadge = (flags and (FLAG_INSTANT or FLAG_PRIVATE)) != 0
                    if (!isNonWorkBadge) {
                        call.result = Pair.create(pair.first, ColorDrawable(0))
                    }
                }
            }))
        }
    }
}
