package com.nothing.enhancer.hooks

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import com.nothing.enhancer.MainHook
import com.nothing.enhancer.R
import io.github.libxposed.api.XposedInterface
import java.lang.ref.WeakReference
import kotlin.math.roundToInt

class BluetoothBatteryHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.BLUETOOTH_BATTERY
        private const val TAG = "NothingEnhancer:BluetoothBattery"
        private const val POLICY_CLASS = "com.nothing.systemui.statusbar.phone.PhoneStatusBarPolicyEx"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var policy = WeakReference<Any>(null)
    private var earphoneVisible = false
    private var earphoneIcon: Icon? = null
    private var bluetoothIcon: Icon? = null
    private var applying = false
    private var combinedSource: Icon? = null
    private var combinedLevel: Int? = null
    private var combinedIcon: Icon? = null
    private var combinedDensity = 0
    private var combinedHeight = 0
    private var systemIconSizeResId = -1
    private var moduleContext: Context? = null
    private var modified = false
    private var failed = false
    private val updatePending = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        val policyClass = Reflect.findClass(POLICY_CLASS, scope.classLoader)
        val controllerClass = Reflect.findClass(
            "com.android.systemui.statusbar.phone.ui.StatusBarIconControllerImpl", scope.classLoader)
        val earphoneSlot = Reflect.getStaticObjectField(policyClass, "SLOT_NOTHING_EARPHONE") as String
        val type = Reflect.getStaticObjectField(Reflect.findClass(
            "com.android.internal.statusbar.StatusBarIcon\$Type", scope.classLoader), "SystemIcon")
        val shape = Reflect.getStaticObjectField(Reflect.findClass(
            "com.android.internal.statusbar.StatusBarIcon\$Shape", scope.classLoader), "WRAP_CONTENT")

        fun putIcon(controller: Any, slot: String, icon: Icon, description: CharSequence) {
            val method = if (icon.type == Icon.TYPE_BITMAP) "setBitmapIconInternal" else "setResourceIconInternal"
            Reflect.callMethod(controller, method, slot, icon, null, description, type, shape)
        }

        data class BatteryState(val level: Int?, val description: CharSequence, val context: Context, val module: Context)

        fun batteryState(self: Any): BatteryState? {
            val bluetooth = Reflect.getObjectField(self, "mBluetooth") ?: return null
            val enabled = Reflect.callMethod(bluetooth, "isBluetoothEnabled") as Boolean
            val connected = Reflect.callMethod(bluetooth, "isBluetoothConnected") as Boolean
            if (!enabled || !connected) return null
            val devices = Reflect.callMethod(bluetooth, "getConnectedDevices") as? List<*>
            val percent = devices?.firstOrNull()?.let { Reflect.callMethod(it, "getBatteryLevel") as Int } ?: -1
            val context = Reflect.getObjectField(self, "mContext") as Context
            val module = moduleContext ?: context.createPackageContext(MainHook.PKG_SELF, 0).also { moduleContext = it }
            val description = if (percent in 0..100) module.getString(R.string.bluetooth_battery_accessibility, percent)
                else module.getString(R.string.bluetooth_connected_accessibility)
            return BatteryState(BluetoothBatteryIcons.level(percent), description, context, module)
        }

        fun decoratedIcon(slot: String, source: Icon, state: BatteryState): Icon {
            val level = state.level ?: return source
            return if (slot == earphoneSlot) combined(source, level, state.context, state.module)
                else Icon.createWithResource(MainHook.PKG_SELF, BluetoothBatteryIcons.icons[level])
        }

        fun apply(showSlot: String? = null) {
            if (applying) return
            val enabledPreference = prefs.getBoolean(PREF_KEY, false)
            if ((failed && enabledPreference) || (!enabledPreference && !modified)) return
            val self = policy.get() ?: return
            applying = true
            try {
                val controller = Reflect.getObjectField(self, "mIconController") ?: return
                val bluetoothSlot = Reflect.getObjectField(self, "mSlotBluetooth") as String
                val context = Reflect.getObjectField(self, "mContext") as Context
                val module = moduleContext ?: context.createPackageContext(MainHook.PKG_SELF, 0).also { moduleContext = it }
                if (!enabledPreference) {
                    val description = module.getString(R.string.bluetooth_connected_accessibility)
                    bluetoothIcon?.let { putIcon(controller, bluetoothSlot, it, description) }
                    earphoneIcon?.let { putIcon(controller, earphoneSlot, it, description) }
                    modified = false
                    return
                }
                val state = batteryState(self) ?: return
                val useEarphone = showSlot == earphoneSlot || (showSlot == null && earphoneVisible && earphoneIcon != null)
                val slot = if (useEarphone) earphoneSlot else bluetoothSlot
                val source = (if (useEarphone) earphoneIcon else bluetoothIcon) ?: return
                putIcon(controller, slot, decoratedIcon(slot, source, state), state.description)
                modified = true
            } catch (_: Throwable) {
                failed = true
                Hooks.log("$TAG Could not update native battery icon")
            } finally {
                applying = false
            }
        }

        fun requestUpdate() {
            if (!updatePending.compareAndSet(false, true)) return
            mainHandler.post { updatePending.set(false); apply() }
        }

        fun ownsController(controller: Any?): Boolean {
            if (controller == null) return false
            val self = policy.get() ?: return false
            return try { Reflect.getObjectField(self, "mIconController") === controller }
                catch (_: Throwable) { false }
        }

        Hooks.methods(policyClass, "init", intercept(before = { param ->
                policy = WeakReference(requireNotNull(param.thisObject))
                moduleContext = null
                earphoneIcon = null
                bluetoothIcon = null
                earphoneVisible = false
                combinedSource = null
                combinedLevel = null
                combinedIcon = null
                combinedDensity = 0
                combinedHeight = 0
                systemIconSizeResId = -1
                modified = false
                failed = false
            }, after = { param ->
                if (!param.hasThrowable()) requestUpdate()
            }))
        val feature = Hooks.currentFeature
        for (method in listOf("setResourceIconInternal", "setBitmapIconInternal")) {
            Hooks.methods(controllerClass, method, XposedInterface.Hooker { chain ->
                if (applying || !ownsController(chain.thisObject)) return@Hooker chain.proceed()
                val adjusted = try {
                    val self = policy.get()
                    val slot = chain.args.firstOrNull() as? String
                    val source = chain.args.getOrNull(1) as? Icon
                    val bluetoothSlot = self?.let { Reflect.getObjectField(it, "mSlotBluetooth") }
                    if (self == null || source == null || chain.args.size != 6 || (slot != earphoneSlot && slot != bluetoothSlot)) null
                    else {
                        if (slot == earphoneSlot) earphoneIcon = source else bluetoothIcon = source
                        val state = if (failed || !prefs.getBoolean(PREF_KEY, false)) null else batteryState(self)
                        if (state?.level == null) null else chain.args.toTypedArray().also {
                            it[1] = decoratedIcon(slot as String, source, state)
                            it[2] = null // Drop preloaded drawable so it doesn't override the new icon.
                            it[3] = state.description
                        }
                    }
                } catch (error: Throwable) {
                    failed = true
                    Hooks.callbackFailed(chain.executable, error, feature)
                    null
                }
                if (adjusted == null) return@Hooker chain.proceed()
                val icon = adjusted[1] as Icon
                val target = if (icon.type == Icon.TYPE_BITMAP) "setBitmapIconInternal" else "setResourceIconInternal"
                // Both setters validate Icon.type; redirect cross-type replacements.
                val result = if (target == method) chain.proceed(adjusted) else {
                    applying = true
                    try { Reflect.callMethod(chain.thisObject, target, *adjusted) } finally { applying = false }
                }
                modified = true
                result
            })
        }
        Hooks.methods(controllerClass, "setIconVisibility", intercept(before = { param ->
                if (!applying && ownsController(param.thisObject) && param.args.size == 2 && param.args[0] == earphoneSlot) {
                    earphoneVisible = param.args[1] as Boolean
                }
                if (!applying && ownsController(param.thisObject) && param.args.size == 2 && param.args[1] == true && prefs.getBoolean(PREF_KEY, false)) {
                    val self = policy.get()
                    if (self != null && (param.args[0] == earphoneSlot || param.args[0] == Reflect.getObjectField(self, "mSlotBluetooth")))
                        apply(param.args[0] as String)
                }
            }, after = after@{ param ->
                if (applying || param.hasThrowable() || !ownsController(param.thisObject) || param.args.size != 2 || !prefs.getBoolean(PREF_KEY, false)) return@after
                val self = policy.get() ?: return@after
                if (param.args[1] == false && (param.args[0] == earphoneSlot || param.args[0] == Reflect.getObjectField(self, "mSlotBluetooth"))) apply()
            }))
        val bluetoothClass = Reflect.findClassIfExists(
            "com.android.systemui.statusbar.policy.BluetoothControllerImpl", scope.classLoader)
        if (bluetoothClass != null) Hooks.methods(bluetoothClass, "onConnectionStatusFetched", intercept(after = after@{ param ->
                if (param.hasThrowable()) return@after
                val self = policy.get() ?: return@after
                if (Reflect.getObjectField(self, "mBluetooth") === param.thisObject) requestUpdate()
            }))
        prefs.addListener {
            mainHandler.post { failed = false; requestUpdate() }
        }
    }

    private fun resolveCanvasHeight(context: Context): Int {
        val res = context.resources
        val id = systemIconSizeResId.let { cached ->
            if (cached >= 0) cached
            else res.getIdentifier("status_bar_system_icon_size", "dimen", MainHook.PKG_SYSTEMUI).also {
                systemIconSizeResId = it
            }
        }
        return if (id != 0) res.getDimensionPixelSize(id)
        else (16f * res.displayMetrics.density).roundToInt().coerceAtLeast(1)
    }

    private fun combined(source: Icon, level: Int, context: Context, module: Context): Icon {
        val density = context.resources.displayMetrics.densityDpi
        val height = resolveCanvasHeight(context)
        val sameSource = combinedSource === source || (source.type == Icon.TYPE_RESOURCE && combinedSource?.type == Icon.TYPE_RESOURCE &&
            source.resId == combinedSource?.resId && source.resPackage == combinedSource?.resPackage)
        if (sameSource && combinedLevel == level && combinedDensity == density && combinedHeight == height) {
            combinedIcon?.let { return it }
        }
        val glyph = source.loadDrawable(context) ?: return source
        val bar = module.getDrawable(BluetoothBatteryIcons.bars[level]) ?: return source
        if (height <= 0 || bar.intrinsicHeight <= 0 || bar.intrinsicWidth <= 0) return source
        val barWidth = (bar.intrinsicWidth.toFloat() * height / bar.intrinsicHeight).roundToInt().coerceAtLeast(1)
        val normalizedGlyph = ModesIconOptics.normalize(glyph, context.resources, height)
        val glyphWidth = normalizedGlyph?.width
            ?: if (glyph.intrinsicWidth > 0) (glyph.intrinsicWidth.toFloat() * height / glyph.intrinsicHeight.coerceAtLeast(1)).roundToInt().coerceAtLeast(1)
            else return source
        val bitmap = Bitmap.createBitmap(glyphWidth + barWidth, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.density = density
            val canvas = Canvas(bitmap)
            if (normalizedGlyph != null) {
                canvas.drawBitmap(normalizedGlyph, 0f, 0f, null)
            } else {
                glyph.setBounds(0, 0, glyphWidth, height)
                glyph.draw(canvas)
            }
            bar.setBounds(glyphWidth, 0, glyphWidth + barWidth, height)
            bar.draw(canvas)
            return Icon.createWithBitmap(bitmap).also {
                combinedSource = source
                combinedLevel = level
                combinedIcon = it
                combinedDensity = density
                combinedHeight = height
            }
        } catch (error: Throwable) {
            bitmap.recycle()
            throw error
        } finally {
            normalizedGlyph?.recycle()
        }
    }
}

internal object BluetoothBatteryIcons {
    fun level(percent: Int): Int? = if (percent in 10..100) percent / 10 - 1 else null
    val icons = intArrayOf(
        R.drawable.stat_sys_data_bluetooth_connected_battery_0, R.drawable.stat_sys_data_bluetooth_connected_battery_1,
        R.drawable.stat_sys_data_bluetooth_connected_battery_2, R.drawable.stat_sys_data_bluetooth_connected_battery_3,
        R.drawable.stat_sys_data_bluetooth_connected_battery_4, R.drawable.stat_sys_data_bluetooth_connected_battery_5,
        R.drawable.stat_sys_data_bluetooth_connected_battery_6, R.drawable.stat_sys_data_bluetooth_connected_battery_7,
        R.drawable.stat_sys_data_bluetooth_connected_battery_8, R.drawable.stat_sys_data_bluetooth_connected_battery_9)
    val bars = intArrayOf(
        R.drawable.ic_bluetooth_battery_bar_0, R.drawable.ic_bluetooth_battery_bar_1,
        R.drawable.ic_bluetooth_battery_bar_2, R.drawable.ic_bluetooth_battery_bar_3,
        R.drawable.ic_bluetooth_battery_bar_4, R.drawable.ic_bluetooth_battery_bar_5,
        R.drawable.ic_bluetooth_battery_bar_6, R.drawable.ic_bluetooth_battery_bar_7,
        R.drawable.ic_bluetooth_battery_bar_8, R.drawable.ic_bluetooth_battery_bar_9)
}
