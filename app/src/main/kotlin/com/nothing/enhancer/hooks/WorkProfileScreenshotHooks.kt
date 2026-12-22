package com.nothing.enhancer.hooks

import android.content.Context
import android.os.Binder
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import com.nothing.enhancer.MainHook
import java.io.File

class WorkProfileScreenshotHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.SCREENSHOT_SAVE_WORK_TO_PRIMARY

        private const val ATMS = "com.android.server.wm.ActivityTaskManagerService"
        private const val LOCAL_SERVICES = "com.android.server.LocalServices"
        private const val USER_MANAGER_INTERNAL = "com.android.server.pm.UserManagerInternal"
        private const val SCREENSHOT_HELPER = "com.android.internal.util.ScreenshotHelper"
        private const val SCREENSHOT_REQUEST = "com.android.internal.util.ScreenshotRequest"

        internal fun resolveTargetUserId(userId: Int, isManagedProfile: Boolean, parentUserId: Int?): Int? =
            WorkProfileScreenshotPolicy.resolveTargetUserId(userId, isManagedProfile, parentUserId)

        internal fun remapTaskUsers(taskInfo: Any, resolveManagedTarget: (Int) -> Int?) {
            val childUserIds = runCatching {
                Reflect.getObjectField(taskInfo, "childTaskUserIds") as? IntArray
            }.getOrNull()
            if (childUserIds != null) {
                for (i in childUserIds.indices) {
                    val uid = childUserIds[i]
                    if (uid > 0) {
                        resolveManagedTarget(uid)?.let { childUserIds[i] = it }
                    }
                }
            }
            val taskUserId = runCatching { Reflect.getIntField(taskInfo, "userId") }.getOrNull() ?: return
            if (taskUserId > 0) {
                resolveManagedTarget(taskUserId)?.let {
                    runCatching { Reflect.setIntField(taskInfo, "userId", it) }
                }
            }
        }
    }

    @Volatile private var userManagerInternal: Any? = null
    internal var readCmdline: (Int) -> String? = { pid ->
        runCatching { File("/proc/$pid/cmdline").readText() }.getOrNull()
    }

    override fun install(scope: HookScope, prefs: Prefs) {
        when (scope.packageName) {
            "android" -> {
                installAtmsHook(scope, prefs)
                installScreenshotHelperHook(scope, prefs, isSystemServer = true)
            }
            MainHook.PKG_SYSTEMUI -> {
                installScreenshotHelperHook(scope, prefs, isSystemServer = false)
            }
        }
    }

    // LSPosed may not inject into com.android.systemui:screenshot; transforming ATMS snapshots
    // for :screenshot remaps work-profile task users to the personal parent user.
    private fun installAtmsHook(scope: HookScope, prefs: Prefs) {
        val atmsClass = Reflect.findClassIfExists(ATMS, scope.classLoader) ?: return
        for (method in atmsClass.declaredMethods) {
            val matches = (method.name == "getAllRootTaskInfosOnDisplay" && method.parameterCount == 1) ||
                (method.name == "getAllRootTaskInfos" && method.parameterCount == 0)
            if (!matches) continue
            Hooks.hook(method, intercept(after = after@{ call ->
                if (call.hasThrowable()) return@after
                if (!prefs.getBoolean(PREF_KEY, false)) return@after
                if (!isScreenshotProcess(Binder.getCallingPid())) return@after
                val tasks = call.result as? List<*> ?: return@after
                for (task in tasks) {
                    if (task != null) {
                        remapTaskUsers(task) { uid -> resolveSystemTargetUserId(uid, scope.classLoader) }
                    }
                }
            }))
        }
    }

    // Covers Recents "Screenshot" work-user remapping in ScreenshotHelper requests.
    private fun installScreenshotHelperHook(scope: HookScope, prefs: Prefs, isSystemServer: Boolean) {
        val helperClass = Reflect.findClassIfExists(SCREENSHOT_HELPER, scope.classLoader) ?: return
        val requestClass = Reflect.findClassIfExists(SCREENSHOT_REQUEST, scope.classLoader) ?: return
        val targetMethod = helperClass.declaredMethods.firstOrNull {
            it.name == "takeScreenshotInner" && it.parameterCount >= 1 && it.parameterTypes[0] == requestClass
        } ?: helperClass.declaredMethods.firstOrNull {
            it.name == "takeScreenshotInternal" && it.parameterCount >= 1 && it.parameterTypes[0] == requestClass
        } ?: helperClass.declaredMethods.firstOrNull {
            it.name == "takeScreenshot" && it.parameterCount >= 1 && it.parameterTypes[0] == requestClass
        } ?: return

        Hooks.hook(targetMethod, intercept(before = before@{ call ->
            if (!prefs.getBoolean(PREF_KEY, false)) return@before
            val request = call.args[0] ?: return@before
            val userId = runCatching { Reflect.getIntField(request, "mUserId") }.getOrNull() ?: return@before
            if (userId <= 0) return@before
            val target = if (isSystemServer) {
                resolveSystemTargetUserId(userId, scope.classLoader)
            } else {
                resolveAppTargetUserId(call.thisObject, userId)
            } ?: return@before
            runCatching { Reflect.setIntField(request, "mUserId", target) }
        }))
    }

    private fun isSystemManagedProfile(userId: Int, classLoader: ClassLoader): Boolean {
        if (userId <= 0) return false
        val umi = resolveUserManagerInternal(classLoader) ?: return false
        val userInfo = runCatching { Reflect.callMethod(umi, "getUserInfo", userId) }.getOrNull() ?: return false
        return runCatching { Reflect.callMethod(userInfo, "isManagedProfile") == true }.getOrDefault(false)
    }

    private fun resolveSystemTargetUserId(userId: Int, classLoader: ClassLoader): Int? {
        if (!isSystemManagedProfile(userId, classLoader)) return null
        val umi = resolveUserManagerInternal(classLoader) ?: return null
        val parentId = runCatching { Reflect.callMethod(umi, "getProfileParentId", userId) as? Int }.getOrNull()
        return resolveTargetUserId(userId, true, parentId)
    }

    private fun resolveUserManagerInternal(classLoader: ClassLoader): Any? {
        userManagerInternal?.let { return it }
        val localServices = Reflect.findClassIfExists(LOCAL_SERVICES, classLoader) ?: return null
        val umiClass = Reflect.findClassIfExists(USER_MANAGER_INTERNAL, classLoader) ?: return null
        val service = runCatching { Reflect.callStaticMethod(localServices, "getService", umiClass) }.getOrNull()
        if (service != null) userManagerInternal = service
        return service
    }

    private fun resolveAppTargetUserId(owner: Any?, userId: Int): Int? {
        if (userId <= 0) return null
        val userManager = resolveUserManager(owner) ?: return null
        val isManaged = runCatching {
            Reflect.callMethod(userManager, "isManagedProfile", userId) == true
        }.getOrDefault(false)
        if (!isManaged) return null
        val handle = UserHandle.getUserHandleForUid(userId * 100_000)
        val parent = runCatching {
            Reflect.callMethod(userManager, "getProfileParent", handle) as? UserHandle
        }.getOrNull()
        val parentId = parent?.let {
            runCatching { Reflect.callMethod(it, "getIdentifier") as? Int }.getOrNull() ?: it.hashCode()
        }
        return resolveTargetUserId(userId, true, parentId)
    }

    private fun resolveUserManager(owner: Any?): UserManager? {
        if (owner != null) {
            val ctx = runCatching { Reflect.getObjectField(owner, "mContext") as? Context }.getOrNull()
            if (ctx != null) return runCatching { ctx.getSystemService(UserManager::class.java) }.getOrNull()
        }
        return Hooks.application?.get()?.let { app ->
            runCatching { app.getSystemService(UserManager::class.java) }.getOrNull()
        }
    }

    private fun isScreenshotProcess(pid: Int): Boolean {
        if (pid <= 0 || pid == Process.myPid()) return false
        return OverlayPolicy.isScreenshotProcessName(readCmdline(pid))
    }
}
