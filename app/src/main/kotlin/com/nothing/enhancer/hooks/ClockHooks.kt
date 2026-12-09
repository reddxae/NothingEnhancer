package com.nothing.enhancer.hooks

import android.content.Context
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.RelativeSizeSpan
import android.util.TypedValue
import android.widget.TextView
import com.nothing.enhancer.MainHook
import java.lang.reflect.Method
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.ceil

class ClockHooks : HookModule {
    companion object {
        const val KEY_QS_SECONDS = SettingKeys.QS_SECONDS
        const val KEY_DOW_SIZE = SettingKeys.DAY_OF_WEEK_SIZE
        const val KEY_SHOW_DOW = SettingKeys.SHOW_DAY_OF_WEEK
        private const val CLASS_CLOCK = "com.android.systemui.statusbar.policy.Clock"
        private const val SCOPE_FIELD = "NothingEnhancer:clockScope"

        private val sysPropGetInt: Method? by lazy {
            runCatching {
                Reflect.findClass("android.os.SystemProperties", null)
                    .getMethod("getInt", String::class.java, Int::class.javaPrimitiveType)
            }.getOrNull()
        }

        private fun configuredFont(context: Context): Int {
            val configFont = Reflect.getIntField(context.resources.configuration, "ntFont")
            val getter = sysPropGetInt
            return if (getter != null) {
                getter.invoke(null, "persist.sys.ntfont", configFont) as Int
            } else {
                val properties = Reflect.findClass("android.os.SystemProperties", null)
                Reflect.callStaticMethod(properties, "getInt", "persist.sys.ntfont", configFont) as Int
            }
        }

        fun restoreSystemFont(context: Context) {
            try {
                val selectedFont = configuredFont(context)
                val family = Reflect.callMethod(Typeface.SANS_SERIF, "getSystemFontFamilyName") as? String ?: return
                val selected = Reflect.callStaticMethod(Typeface::class.java, "getTypeface", selectedFont, family) as? Typeface
                    ?: return
                if (selected != Typeface.create(family, Typeface.NORMAL)) {
                    Reflect.callStaticMethod(Typeface::class.java, "changeFont", selectedFont)
                }
            } catch (_: Throwable) {
                Hooks.log("NothingEnhancer:Clock Native startup font synchronization unavailable")
            }
        }
    }

    private enum class Scope { STATUS_BAR, QS }
    private val mainHandler = Handler(Looper.getMainLooper())
    private val clocks: MutableSet<TextView> = Collections.newSetFromMap(WeakHashMap())
    private val clockScopes = Collections.synchronizedMap(WeakHashMap<TextView, Scope>())
    private val originalQsWidths = WeakHashMap<TextView, Pair<Int, Int>>()
    private val digitFeatures = WeakHashMap<TextView, Pair<String?, String>>()
    private data class WidthKey(val sample: String, val typeface: Typeface?, val size: Float,
        val scale: Float, val spacing: Float, val zero: Char, val padding: Int, val features: String?)
    private val widthCache = WeakHashMap<TextView, Pair<WidthKey, Int>>()
    private val headers: MutableSet<Any> = Collections.newSetFromMap(WeakHashMap())
    private var cachedZeroLocale: Locale? = null
    private var cachedZeroDigit: Char = '0'

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        val loader = scope.classLoader
        val clock = Reflect.findClassIfExists(CLASS_CLOCK, loader) ?: return

        Hooks.methods(clock, "onAttachedToWindow", intercept(after = after@{ param ->
                if (param.hasThrowable()) return@after
                val view = param.thisObject as? TextView ?: return@after
                clocks.add(view)
                // TextView starts with mFontId=0; sync so theme changes don't reset clock weight.
                try {
                    Reflect.setIntField(view, "mFontId", configuredFont(view.context))
                } catch (_: Throwable) {
                    Hooks.log("NothingEnhancer:Clock Native clock font tracking unavailable")
                }
                applyClock(view, prefs)
            }))
        Hooks.methods(clock, "onDetachedFromWindow", intercept(after = { param ->
                clocks.remove(param.thisObject)
                widthCache.remove(param.thisObject)
            }))
        Hooks.methods(clock, "updateShowSeconds", intercept(before = before@{ param ->
                val view = param.thisObject as? TextView ?: return@before
                if (clockScope(view) != Scope.QS) return@before
                Reflect.setBooleanField(view, "mShowSeconds", wantsSeconds(view, prefs))
            }))
        Hooks.methods(clock, "getSmallTime", intercept(after = after@{ param ->
                val view = param.thisObject as? TextView ?: return@after
                val showDow = clockScope(view) == Scope.STATUS_BAR && prefs.getBoolean(KEY_SHOW_DOW, false)
                if (!showDow) return@after
                val original = param.result as? CharSequence ?: return@after
                val result = SpannableStringBuilder(original)
                val calendar = Reflect.getObjectField(view, "mCalendar") as? Calendar ?: return@after
                val locale = view.resources.configuration.locales[0]
                val format = SimpleDateFormat("EEE", locale).apply { timeZone = calendar.timeZone }
                val weekday = format.format(calendar.time)
                result.insert(0, "$weekday ")
                if (prefs.getString(KEY_DOW_SIZE, "normal") == "small") {
                    val metrics = view.resources.displayMetrics
                    val size = TypedValue.deriveDimension(TypedValue.COMPLEX_UNIT_SP, view.textSize, metrics)
                    val small = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, (size - 2f).coerceAtLeast(1f), metrics)
                    val scale = small / view.textSize.coerceAtLeast(1f)
                    result.setSpan(RelativeSizeSpan(scale), 0, weekday.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                param.result = result
            }))

        val header = Reflect.findClassIfExists("com.android.systemui.shade.ShadeHeaderController", loader)
        if (header != null) {
            Hooks.constructors(header, intercept(after = after@{ param ->
                    if (param.hasThrowable()) return@after
                    val controller = param.thisObject ?: return@after
                    markClock(controller, Scope.QS, prefs)
                    headers.add(controller)
                    updateDateMargin(controller, prefs)
            }))
            Hooks.methods(header, "loadConstraints", intercept(after = { param ->
                    if (!param.hasThrowable()) param.thisObject?.let { updateDateMargin(it, prefs, reloaded = true) }
                }))
        }
        val status = Reflect.findClassIfExists("com.android.systemui.statusbar.phone.PhoneStatusBarViewController", loader)
        if (status != null) {
            Hooks.methods(status, "onViewAttached", intercept(after = { param ->
                    if (!param.hasThrowable()) param.thisObject?.let { markClock(it, Scope.STATUS_BAR, prefs) }
                }))
        }
        Hooks.method(TextView::class.java, "onMeasure",
            Int::class.javaPrimitiveType, Int::class.javaPrimitiveType, intercept(accepts = clock::isInstance, before = { param ->
                    updateQsWidth(param.thisObject as TextView, prefs)
                }))
        prefs.addListener {
            mainHandler.post {
                for (header in headers.toList()) updateDateMargin(header, prefs)
                for (view in clocks.toList()) {
                    try { applyClock(view, prefs) } catch (error: Throwable) { Hooks.unavailable("Clock", "update", error) }
                }
            }
        }
    }

    private fun updateDateMargin(controller: Any, prefs: Prefs, reloaded: Boolean = false) {
        try {
            val header = Reflect.getObjectField(controller, "header")
            val smallId = Reflect.getStaticIntField(controller.javaClass, "QQS_HEADER_CONSTRAINT")
            val largeId = Reflect.getStaticIntField(controller.javaClass, "LARGE_SCREEN_HEADER_CONSTRAINT")
            val date = Reflect.getObjectField(controller, "date") as TextView
            val small = Reflect.callMethod(header, "getConstraintSet", smallId)
            val large = Reflect.callMethod(header, "getConstraintSet", largeId)
            val smallLayout = Reflect.getObjectField(Reflect.callMethod(small, "getConstraint", date.id), "layout")
            val largeLayout = Reflect.getObjectField(Reflect.callMethod(large, "getConstraint", date.id), "layout")
            val key = "NothingEnhancer:qsDateMargin"
            if (reloaded || Reflect.getAdditionalInstanceField(largeLayout, key) == null) {
                Reflect.setAdditionalInstanceField(largeLayout, key, Reflect.getIntField(largeLayout, "startMargin"))
            }
            val enabled = prefs.getBoolean(KEY_QS_SECONDS, false)
            val margin = if (enabled) Reflect.getIntField(smallLayout, "startMargin")
                else Reflect.getAdditionalInstanceField(largeLayout, key) as Int
            if (Reflect.getIntField(largeLayout, "startMargin") != margin) {
                Reflect.callMethod(large, "setMargin", date.id, 6, margin)
                Reflect.callMethod(header, "updateState", largeId, large)
            }
        } catch (error: Throwable) {
            Hooks.unavailable("Clock", "dateMargin", error)
        }
    }

    private fun clockScope(view: TextView): Scope? =
        clockScopes[view] ?: (Reflect.getAdditionalInstanceField(view, SCOPE_FIELD) as? Scope)?.also {
            clockScopes[view] = it
        }

    private fun markClock(controller: Any, value: Scope, prefs: Prefs) {
        val view = Reflect.getObjectField(controller, "clock") as? TextView ?: return
        clockScopes[view] = value
        Reflect.setAdditionalInstanceField(view, SCOPE_FIELD, value)
        if (view.isAttachedToWindow) applyClock(view, prefs)
    }

    private fun wantsSeconds(view: TextView, prefs: Prefs): Boolean =
        clockScope(view) == Scope.QS && prefs.getBoolean(KEY_QS_SECONDS, false)

    private fun applyClock(view: TextView, prefs: Prefs) {
        if (!view.isAttachedToWindow) return
        if (clockScope(view) == Scope.QS) {
            val seconds = wantsSeconds(view, prefs)
            if (Reflect.getBooleanField(view, "mShowSeconds") != seconds) {
                Reflect.setBooleanField(view, "mShowSeconds", seconds)
                Reflect.callMethod(view, "updateShowSeconds")
            }
        }
        Reflect.callMethod(view, "updateClock")
        // updateClock compares raw chars and skips span-only changes.
        if (clockScope(view) == Scope.STATUS_BAR && prefs.getBoolean(KEY_SHOW_DOW, false)) {
            view.text = Reflect.callMethod(view, "getSmallTime") as CharSequence
        }
        updateQsWidth(view, prefs)
    }

    private fun zeroDigitFor(locale: Locale): Char {
        if (locale == cachedZeroLocale) return cachedZeroDigit
        val digit = DecimalFormatSymbols(locale).zeroDigit
        cachedZeroLocale = locale
        cachedZeroDigit = digit
        return digit
    }

    private fun digitPattern(text: CharSequence, zero: Char): String {
        val chars = CharArray(text.length)
        for (i in chars.indices) {
            val c = text[i]
            chars[i] = if (c.isDigit()) zero else c
        }
        return String(chars)
    }

    private fun updateQsWidth(view: TextView, prefs: Prefs) {
        if (clockScope(view) != Scope.QS) return
        val seconds = prefs.getBoolean(KEY_QS_SECONDS, false)
        val inter = seconds && runCatching { configuredFont(view.context) == 2 }.getOrDefault(false)
        updateDigitFeatures(view, inter)
        if (!seconds) {
            widthCache.remove(view)
            originalQsWidths.remove(view)?.let { (min, max) ->
                view.minWidth = min
                view.maxWidth = max
            }
            return
        }
        val text = view.text
        if (text.isNullOrEmpty()) return
        originalQsWidths.getOrPut(view) { view.minWidth to view.maxWidth }
        val zero = zeroDigitFor(view.resources.configuration.locales[0])
        val key = WidthKey(digitPattern(text, zero),
            view.typeface, view.textSize, view.textScaleX, view.letterSpacing, zero,
            view.compoundPaddingLeft + view.compoundPaddingRight, view.fontFeatureSettings)
        widthCache[view]?.takeIf { it.first == key }?.let { (_, width) ->
            if (view.minWidth != width) view.minWidth = width
            if (view.maxWidth != width) view.maxWidth = width
            return
        }
        val widest = (0..9).map { (zero.code + it).toChar().toString() }
            .maxBy { view.paint.measureText(it) }
        val sample = SpannableStringBuilder(view.text)
        val firstDigit = sample.indexOfFirst { it.isDigit() }
        for (i in sample.indices) {
            if (sample[i].isDigit()) sample.replace(i, i + 1, widest)
        }
        // Reserve width for 2-digit hours in 12h format.
        if (firstDigit >= 0 && firstDigit + 1 < sample.length && !sample[firstDigit + 1].isDigit()) {
            sample.insert(firstDigit, widest)
        }
        val width = ceil(Layout.getDesiredWidth(sample, view.paint).toDouble()).toInt() +
            view.compoundPaddingLeft + view.compoundPaddingRight
        widthCache[view] = key to width
        if (view.minWidth != width) view.minWidth = width
        if (view.maxWidth != width) view.maxWidth = width
    }

    private fun updateDigitFeatures(view: TextView, enabled: Boolean) {
        val previous = digitFeatures[view]
        val current = view.fontFeatureSettings
        if (!enabled) {
            digitFeatures.remove(view)
            if (previous != null && current == previous.second) view.fontFeatureSettings = previous.first
            return
        }
        if (previous != null && current == previous.second) return
        val updated = if (current.isNullOrBlank()) "'tnum' 1" else "$current, 'tnum' 1"
        digitFeatures[view] = current to updated
        view.fontFeatureSettings = updated
    }

}
