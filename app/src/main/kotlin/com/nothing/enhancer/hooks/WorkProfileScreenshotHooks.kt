package com.nothing.enhancer.hooks

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Insets
import android.graphics.Rect
import android.os.Binder
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.view.Display
import com.nothing.enhancer.MainHook
import java.io.File

class WorkProfileScreenshotHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.SCREENSHOT_SAVE_WORK_TO_PRIMARY
        const val PREF_DISABLE_FLASH = SettingKeys.SCREENSHOT_DISABLE_FLASH
        const val PREF_WORK_FLASH = SettingKeys.SCREENSHOT_WORK_FLASH

        private const val ATMS = "com.android.server.wm.ActivityTaskManagerService"
        private const val ATM = "android.app.ActivityTaskManager"
        private const val WMG = "android.view.WindowManagerGlobal"
        private const val SCREEN_CAPTURE = "android.window.ScreenCapture"
        private const val SCREEN_CAPTURE_ARGS_BUILDER = "android.window.ScreenCapture\$CaptureArgs\$Builder"
        private const val LOCAL_SERVICES = "com.android.server.LocalServices"
        private const val USER_MANAGER_INTERNAL = "com.android.server.pm.UserManagerInternal"
        private const val SCREENSHOT_HELPER = "com.android.internal.util.ScreenshotHelper"
        private const val SCREENSHOT_REQUEST = "com.android.internal.util.ScreenshotRequest"
        private const val SCREENSHOT_REQUEST_BUILDER = "com.android.internal.util.ScreenshotRequest\$Builder"
        private const val SCREENSHOT_ANIMATION_CONTROLLER =
            "com.android.systemui.screenshot.ui.ScreenshotAnimationController"
        private const val SCREENSHOT_SHELF_VIEW_PROXY =
            "com.android.systemui.screenshot.ScreenshotShelfViewProxy"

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

        // Clearing bounds on a full-screen work task makes ScreenshotController.aspectRatiosMatch()
        // return false, restoring full-bitmap drop-in bounds with showFlash = true while preserving
        // work-profile ownership.
        internal fun clearWorkTaskBoundsForFlash(tasks: List<*>, isManagedProfile: (Int) -> Boolean) {
            val topTask = findTopVisibleTask(tasks) ?: return
            if (windowingModeOf(topTask) != WorkProfileScreenshotPolicy.WINDOWING_MODE_FULLSCREEN) return
            val singleUser = singleChildUserIdOf(topTask) ?: return
            if (singleUser <= 0 || !isManagedProfile(singleUser)) return

            (runCatching { Reflect.getObjectField(topTask, "bounds") as? Rect }.getOrNull())?.setEmpty()
            val childBounds = runCatching {
                Reflect.getObjectField(topTask, "childTaskBounds") as? Array<*>
            }.getOrNull() ?: return
            for (rect in childBounds) {
                (rect as? Rect)?.setEmpty()
            }
        }

        private fun findTopVisibleTask(tasks: List<*>): Any? {
            for (task in tasks) {
                if (task == null) continue
                val visible = runCatching { Reflect.getBooleanField(task, "isVisible") }.getOrDefault(false)
                if (!visible) continue
                if (windowingModeOf(task) == WorkProfileScreenshotPolicy.WINDOWING_MODE_PINNED) continue
                return task
            }
            return null
        }

        private fun windowingModeOf(taskInfo: Any): Int =
            runCatching { Reflect.callMethod(taskInfo, "getWindowingMode") as? Int }.getOrNull() ?: 0

        private fun singleChildUserIdOf(taskInfo: Any): Int? {
            val childUserIds = runCatching {
                Reflect.getObjectField(taskInfo, "childTaskUserIds") as? IntArray
            }.getOrNull()
            if (childUserIds != null && childUserIds.isNotEmpty()) {
                val first = childUserIds[0]
                for (i in 1 until childUserIds.size) {
                    if (childUserIds[i] != first) return null
                }
                return first
            }
            return runCatching { Reflect.getIntField(taskInfo, "userId") }.getOrNull()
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
                installFlashAnimationHook(scope, prefs)
            }
        }
    }

    // LSPosed may not inject into com.android.systemui:screenshot; transforming ATMS snapshots
    // for :screenshot controls both work-profile saving and work-profile flash with zero caching.
    private fun installAtmsHook(scope: HookScope, prefs: Prefs) {
        val atmsClass = Reflect.findClassIfExists(ATMS, scope.classLoader) ?: return
        for (method in atmsClass.declaredMethods) {
            val matches = (method.name == "getAllRootTaskInfosOnDisplay" && method.parameterCount == 1) ||
                (method.name == "getAllRootTaskInfos" && method.parameterCount == 0)
            if (!matches) continue
            Hooks.hook(method, intercept(after = after@{ call ->
                if (call.hasThrowable()) return@after
                val saveWorkToPrimary = prefs.getBoolean(PREF_KEY, false)
                val disableFlash = prefs.getBoolean(PREF_DISABLE_FLASH, false)
                val enableWorkFlash = WorkProfileScreenshotPolicy.isWorkFlashEnabled(
                    disableFlash = disableFlash,
                    saveWorkToPrimary = saveWorkToPrimary,
                    workFlash = prefs.getBoolean(PREF_WORK_FLASH, false),
                )
                if (!saveWorkToPrimary && !enableWorkFlash) return@after
                if (!isScreenshotProcess(Binder.getCallingPid())) return@after
                val tasks = call.result as? List<*> ?: return@after
                if (saveWorkToPrimary) {
                    for (task in tasks) {
                        if (task != null) {
                            remapTaskUsers(task) { uid -> resolveSystemTargetUserId(uid, scope.classLoader) }
                        }
                    }
                } else if (enableWorkFlash) {
                    clearWorkTaskBoundsForFlash(tasks) { uid -> isSystemManagedProfile(uid, scope.classLoader) }
                }
            }))
        }
    }

    // Covers Recents "Screenshot" work-user remapping and global disable-flash conversion of
    // TAKE_SCREENSHOT_FULLSCREEN requests into TAKE_SCREENSHOT_PROVIDED_IMAGE.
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
            val saveWorkToPrimary = prefs.getBoolean(PREF_KEY, false)
            val disableFlash = prefs.getBoolean(PREF_DISABLE_FLASH, false)
            if (!saveWorkToPrimary && !disableFlash) return@before

            val request = call.args[0] ?: return@before
            val type = runCatching { Reflect.getIntField(request, "mType") }.getOrNull() ?: return@before
            if (type == WorkProfileScreenshotPolicy.TAKE_SCREENSHOT_FULLSCREEN && disableFlash) {
                buildFlashlessRequest(
                    owner = call.thisObject,
                    request = request,
                    saveWorkToPrimary = saveWorkToPrimary,
                    isSystemServer = isSystemServer,
                    classLoader = scope.classLoader,
                )?.let { call.args[0] = it }
                return@before
            }

            if (saveWorkToPrimary) {
                val userId = runCatching { Reflect.getIntField(request, "mUserId") }.getOrNull() ?: return@before
                if (userId <= 0) return@before
                val target = if (isSystemServer) {
                    resolveSystemTargetUserId(userId, scope.classLoader)
                } else {
                    resolveAppTargetUserId(call.thisObject, userId)
                } ?: return@before
                runCatching { Reflect.setIntField(request, "mUserId", target) }
            }
        }))
    }

    // Direct in-process fallback when LSPosed injects into com.android.systemui:screenshot.
    private fun installFlashAnimationHook(scope: HookScope, prefs: Prefs) {
        for (className in arrayOf(SCREENSHOT_ANIMATION_CONTROLLER, SCREENSHOT_SHELF_VIEW_PROXY)) {
            val clazz = Reflect.findClassIfExists(className, scope.classLoader) ?: continue
            for (method in clazz.declaredMethods) {
                val matches = (method.name == "getEntranceAnimation" || method.name == "createScreenshotDropInAnimation") &&
                    method.parameterCount >= 2 &&
                    method.parameterTypes[1] == Boolean::class.javaPrimitiveType
                if (!matches) continue
                Hooks.hook(method, intercept(before = before@{ call ->
                    if (prefs.getBoolean(PREF_DISABLE_FLASH, false)) {
                        call.args[1] = false
                    }
                }))
            }
        }
    }

    private fun buildFlashlessRequest(
        owner: Any?,
        request: Any,
        saveWorkToPrimary: Boolean,
        isSystemServer: Boolean,
        classLoader: ClassLoader,
    ): Any? {
        val rawDisplayId = runCatching { Reflect.getIntField(request, "mDisplayId") }.getOrDefault(-1)
        val displayId = if (rawDisplayId >= 0) rawDisplayId else Display.DEFAULT_DISPLAY
        val source = runCatching { Reflect.getIntField(request, "mSource") }.getOrDefault(0)

        val token = if (isSystemServer) Binder.clearCallingIdentity() else 0L
        return try {
            val tasks = queryRootTasksOnDisplay(displayId, classLoader)
            val topTask = tasks?.let(::findTopVisibleTask)
            val topSingleUser = topTask?.let(::singleChildUserIdOf)
            val topIsIsolatedWork = topTask != null &&
                topSingleUser != null &&
                topSingleUser > 0 &&
                isManagedProfile(owner, topSingleUser, isSystemServer, classLoader) &&
                isFullScreenOrFreeform(topTask)

            if (!WorkProfileScreenshotPolicy.shouldSuppressFullscreenFlash(
                    disableFlash = true,
                    saveWorkToPrimary = saveWorkToPrimary,
                    isTopTaskIsolatedWorkProfile = topIsIsolatedWork,
                )
            ) {
                return null
            }

            val visiblePrivateUserId = tasks?.let { findVisiblePrivateUserId(owner, it, isSystemServer, classLoader) }
            val defaultOwner = if (saveWorkToPrimary && topSingleUser != null && topSingleUser > 0) {
                (if (isSystemServer) resolveSystemTargetUserId(topSingleUser, classLoader)
                else resolveAppTargetUserId(owner, topSingleUser)) ?: 0
            } else {
                0
            }
            val ownerUserId = WorkProfileScreenshotPolicy.resolveFlashlessOwnerUserId(
                visiblePrivateUserId = visiblePrivateUserId,
                defaultOwnerUserId = defaultOwner,
            )

            val bitmap = captureDisplayBitmap(displayId, classLoader) ?: return null
            val topComponent = topTask?.let {
                runCatching { Reflect.getObjectField(it, "topActivity") as? ComponentName }.getOrNull()
            }
            val taskId = topTask?.let(::topChildTaskIdOf) ?: -1

            buildProvidedImageRequest(
                classLoader = classLoader,
                source = source,
                displayId = displayId,
                userId = ownerUserId,
                topComponent = topComponent,
                taskId = taskId,
                bitmap = bitmap,
            )
        } finally {
            if (isSystemServer) Binder.restoreCallingIdentity(token)
        }
    }

    private fun isFullScreenOrFreeform(taskInfo: Any): Boolean {
        val mode = windowingModeOf(taskInfo)
        return mode == WorkProfileScreenshotPolicy.WINDOWING_MODE_FULLSCREEN || mode == 5
    }

    private fun topChildTaskIdOf(taskInfo: Any): Int {
        val childIds = runCatching { Reflect.getObjectField(taskInfo, "childTaskIds") as? IntArray }.getOrNull()
        if (childIds != null && childIds.isNotEmpty()) return childIds[childIds.lastIndex]
        return runCatching { Reflect.getIntField(taskInfo, "taskId") }.getOrDefault(-1)
    }

    private fun queryRootTasksOnDisplay(displayId: Int, classLoader: ClassLoader): List<*>? = runCatching {
        val atmClass = Reflect.findClassIfExists(ATM, classLoader) ?: return null
        val service = Reflect.callStaticMethod(atmClass, "getService") ?: return null
        Reflect.callMethod(service, "getAllRootTaskInfosOnDisplay", displayId) as? List<*>
    }.getOrNull()

    private fun captureDisplayBitmap(displayId: Int, classLoader: ClassLoader): Bitmap? = runCatching {
        val wmgClass = Reflect.findClassIfExists(WMG, classLoader) ?: return null
        val wm = Reflect.callStaticMethod(wmgClass, "getWindowManagerService") ?: return null
        val builderClass = Reflect.findClassIfExists(SCREEN_CAPTURE_ARGS_BUILDER, classLoader) ?: return null
        val argsBuilder = builderClass.getDeclaredConstructor().apply { isAccessible = true }.newInstance()
        val captureArgs = Reflect.callMethod(argsBuilder, "build") ?: return null
        val screenCaptureClass = Reflect.findClassIfExists(SCREEN_CAPTURE, classLoader) ?: return null
        val listener = Reflect.callStaticMethod(screenCaptureClass, "createSyncCaptureListener") ?: return null
        Reflect.callMethod(wm, "captureDisplay", displayId, captureArgs, listener)
        val buffer = Reflect.callMethod(listener, "getBuffer") ?: return null
        Reflect.callMethod(buffer, "asBitmap") as? Bitmap
    }.getOrNull()

    private fun buildProvidedImageRequest(
        classLoader: ClassLoader,
        source: Int,
        displayId: Int,
        userId: Int,
        topComponent: ComponentName?,
        taskId: Int,
        bitmap: Bitmap,
    ): Any? = runCatching {
        val builderClass = Reflect.findClassIfExists(SCREENSHOT_REQUEST_BUILDER, classLoader) ?: return null
        val ctor = builderClass.getDeclaredConstructor(
            Int::class.javaPrimitiveType,
            Int::class.javaPrimitiveType,
        ).apply { isAccessible = true }
        val builder = ctor.newInstance(WorkProfileScreenshotPolicy.TAKE_SCREENSHOT_PROVIDED_IMAGE, source)
        Reflect.callMethod(builder, "setBitmap", bitmap)
        Reflect.callMethod(builder, "setBoundsOnScreen", Rect(0, 0, bitmap.width, bitmap.height))
        Reflect.callMethod(builder, "setInsets", Insets.NONE)
        Reflect.callMethod(builder, "setUserId", userId)
        Reflect.callMethod(builder, "setTaskId", taskId)
        Reflect.callMethod(builder, "setDisplayId", displayId)
        if (topComponent != null) {
            Reflect.callMethod(builder, "setTopComponent", topComponent)
        }
        Reflect.callMethod(builder, "build")
    }.getOrNull()

    private fun findVisiblePrivateUserId(
        owner: Any?,
        tasks: List<*>,
        isSystemServer: Boolean,
        classLoader: ClassLoader,
    ): Int? {
        for (task in tasks) {
            if (task == null) continue
            val visible = runCatching { Reflect.getBooleanField(task, "isVisible") }.getOrDefault(false)
            if (!visible) continue
            val childUserIds = runCatching {
                Reflect.getObjectField(task, "childTaskUserIds") as? IntArray
            }.getOrNull()
            if (childUserIds != null) {
                for (uid in childUserIds) {
                    if (uid > 0 && isPrivateProfile(owner, uid, isSystemServer, classLoader)) return uid
                }
            }
            val uid = runCatching { Reflect.getIntField(task, "userId") }.getOrDefault(0)
            if (uid > 0 && isPrivateProfile(owner, uid, isSystemServer, classLoader)) return uid
        }
        return null
    }

    private fun isManagedProfile(owner: Any?, userId: Int, isSystemServer: Boolean, classLoader: ClassLoader): Boolean =
        if (isSystemServer) {
            isSystemManagedProfile(userId, classLoader)
        } else {
            val um = resolveUserManager(owner)
            um != null && runCatching { Reflect.callMethod(um, "isManagedProfile", userId) == true }.getOrDefault(false)
        }

    private fun isPrivateProfile(owner: Any?, userId: Int, isSystemServer: Boolean, classLoader: ClassLoader): Boolean {
        val userInfo = if (isSystemServer) {
            val umi = resolveUserManagerInternal(classLoader) ?: return false
            runCatching { Reflect.callMethod(umi, "getUserInfo", userId) }.getOrNull()
        } else {
            val um = resolveUserManager(owner) ?: return false
            runCatching { Reflect.callMethod(um, "getUserInfo", userId) }.getOrNull()
        } ?: return false
        return runCatching { Reflect.callMethod(userInfo, "isPrivateProfile") == true }.getOrDefault(false)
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
