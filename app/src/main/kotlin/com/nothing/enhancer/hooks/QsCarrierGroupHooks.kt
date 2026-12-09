package com.nothing.enhancer.hooks

import android.content.Context
import android.content.Intent
import android.content.res.Resources
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import android.text.Layout
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.nothing.enhancer.MainHook
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.text.DecimalFormatSymbols
import java.util.Collections
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.ceil

class QsCarrierGroupHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.QS_CARRIER_INFO
        private const val FEATURE = "QsCarrierGroup"

        private const val CLASS_SHADE_HEADER = "com.android.systemui.shade.ShadeHeaderController"
        private const val CLASS_CHIP_LISTENER = "com.android.systemui.shade.ShadeHeaderController\$chipVisibilityListener\$1"
        private const val CLASS_CARRIER_GROUP_CONTROLLER = "com.android.systemui.shade.carrier.ShadeCarrierGroupController"
        private const val CLASS_SHADE_CARRIER = "com.android.systemui.shade.carrier.ShadeCarrier"
        private const val CLASS_MODERN_CARRIER_VIEW =
            "com.android.systemui.statusbar.pipeline.mobile.ui.view.ModernShadeCarrierGroupMobileView"
        private const val CLASS_MODERN_CARRIER_COMPANION =
            "com.android.systemui.statusbar.pipeline.mobile.ui.view.ModernShadeCarrierGroupMobileView\$Companion"
        private const val CLASS_MODERN_MOBILE_VIEW =
            "com.android.systemui.statusbar.pipeline.mobile.ui.view.ModernStatusBarMobileView"
        private const val CLASS_CARRIER_VM =
            "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.ShadeCarrierGroupMobileIconViewModel"
        private const val CLASS_CARRIER_VM_VISIBLE =
            "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.ShadeCarrierGroupMobileIconViewModel\$isVisible\$1"
        private const val CLASS_CARRIER_VM_KAIROS_VISIBLE =
            "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.ShadeCarrierGroupMobileIconViewModelKairos\$isVisible\$1"
        private const val CLASS_LOCATION_VM =
            "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.LocationBasedMobileViewModel"
        private const val CLASS_COMMON_VM =
            "com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.MobileIconViewModelCommon"
        private const val CLASS_STATUS_ICON_CONTAINER = "com.android.systemui.statusbar.phone.StatusIconContainer"
        private const val CLASS_ACTIVITY_STARTER = "com.android.systemui.plugins.ActivityStarter"
        private const val CLASS_MOTION_LAYOUT = "androidx.constraintlayout.motion.widget.MotionLayout"
        private const val CLASS_CONSTRAINT_SET = "androidx.constraintlayout.widget.ConstraintSet"

        // ConstraintSet side constants
        private const val PARENT_ID = 0
        private const val TOP = 3
        private const val BOTTOM = 4
        private const val START = 6
        private const val END = 7
    }

    private class ResourceIds(context: Context) {
        val idEndGuide: Int
        val idPrivacyContainer: Int
        val idMobileCarrierText: Int
        val idMobileCombo: Int
        val idInoutContainer: Int
        val idMobileIn: Int
        val idMobileOut: Int
        val colorQsIcon: Int
        val dimenClockScale: Int
        val styleNtDate: Int
        val styleQsStatus: Int
        val fallbackStackedSlot: String?

        init {
            val res = context.resources
            val pkg = context.packageName
            idEndGuide = res.getIdentifier("end_guide", "id", pkg)
            idPrivacyContainer = res.getIdentifier("privacy_container", "id", pkg)
            idMobileCarrierText = res.getIdentifier("mobile_carrier_text", "id", pkg)
            idMobileCombo = res.getIdentifier("mobile_combo", "id", pkg)
            idInoutContainer = res.getIdentifier("inout_container", "id", pkg)
            idMobileIn = res.getIdentifier("mobile_in", "id", pkg)
            idMobileOut = res.getIdentifier("mobile_out", "id", pkg)
            colorQsIcon = res.getIdentifier("qs_status_bar_icon_color", "color", pkg)
            dimenClockScale = res.getIdentifier("qqs_expand_clock_scale", "dimen", pkg)
            styleNtDate = res.getIdentifier("TextAppearance.QS.Status.NT_DATE", "style", pkg)
            styleQsStatus = res.getIdentifier("TextAppearance.QS.Status", "style", pkg)
            fallbackStackedSlot = runCatching {
                val stackedId = Resources.getSystem().getIdentifier("status_bar_mobile_stacked", "string", "android")
                if (stackedId != 0) context.getString(stackedId) else null
            }.getOrNull()
        }
    }

    private class ControllerState(
        val header: View,
        val context: Context,
        val clock: TextView,
        val iconContainer: Any,
        val carrierGroup: ViewGroup,
        val carrierGroupController: Any,
        val noSimTextView: TextView?,
        val carrierViews: Array<View>,
    ) {
        var ignoredSlots: List<String> = emptyList()
        var lastStackedSlot: String? = null
        var slotsIgnored: Boolean = false
        var clicksEnabled: Boolean = false
        var privacyChipVisible: Boolean = false
        var constraintsPatched: Boolean = false
        var lastAppliedPrivacyInConstraints: Boolean = false
        var lastTint: Int = 0
        var lastContrast: Int = 0
        var hasAppliedTint: Boolean = false
        var styleGeneration: Int = 0
        var lastStartPadding: Int = Int.MIN_VALUE
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val controllers = WeakHashMap<Any, ControllerState>()
    private val carrierActivityViews = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap<View, Boolean>()))
    private val boundMobileViews = Collections.synchronizedMap(WeakHashMap<View, Any>())
    private val styledViews = WeakHashMap<View, Int>()
    private val tintedViews = WeakHashMap<View, Long>()

    @Volatile private var featureEnabled = false
    @Volatile private var showSecondsEnabled = false
    @Volatile private var cachedIds: ResourceIds? = null
    @Volatile private var cachedSimSettingsAction: String? = null
    @Volatile private var fastController: Any? = null
    @Volatile private var fastState: ControllerState? = null

    private var cachedWidestLocale: Locale? = null
    private var cachedWidestDigit: String = "8"

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        val loader = scope.classLoader

        val shadeHeaderClass = Reflect.findClassIfExists(CLASS_SHADE_HEADER, loader) ?: return
        val carrierGroupControllerClass = Reflect.findClassIfExists(CLASS_CARRIER_GROUP_CONTROLLER, loader) ?: return
        val shadeCarrierClass = Reflect.findClassIfExists(CLASS_SHADE_CARRIER, loader) ?: return
        val statusIconContainerClass = Reflect.findClassIfExists(CLASS_STATUS_ICON_CONTAINER, loader) ?: return
        val motionLayoutClass = Reflect.findClassIfExists(CLASS_MOTION_LAYOUT, loader) ?: return
        val constraintSetClass = Reflect.findClassIfExists(CLASS_CONSTRAINT_SET, loader) ?: return
        val activityStarterClass = Reflect.findClassIfExists(CLASS_ACTIVITY_STARTER, loader) ?: return
        val modernMobileViewClass = Reflect.findClassIfExists(CLASS_MODERN_MOBILE_VIEW, loader)

        // Resolve and cache all hot-path Fields & Methods once at install time.
        val qsConstraintId = Reflect.getStaticIntField(shadeHeaderClass, "QS_HEADER_CONSTRAINT")
        val largeConstraintId = Reflect.getStaticIntField(shadeHeaderClass, "LARGE_SCREEN_HEADER_CONSTRAINT")

        val fHeader = field(shadeHeaderClass, "header")
        val fContext = field(shadeHeaderClass, "context")
        val fClock = field(shadeHeaderClass, "clock")
        val fIconContainer = field(shadeHeaderClass, "iconContainer")
        val fCarrierIconSlots = field(shadeHeaderClass, "carrierIconSlots")
        val fCarrierGroup = field(shadeHeaderClass, "mShadeCarrierGroup")
        val fCarrierGroupController = field(shadeHeaderClass, "mShadeCarrierGroupController")
        val fQsExpandedFraction = field(shadeHeaderClass, "qsExpandedFraction")
        val fLargeScreenActive = field(shadeHeaderClass, "largeScreenActive")

        val fCarrierGroups = field(carrierGroupControllerClass, "mCarrierGroups")
        val fNoSimTextView = field(carrierGroupControllerClass, "mNoSimTextView")
        val fActivityStarter = field(carrierGroupControllerClass, "mActivityStarter")
        val fIsSingleCarrier = field(carrierGroupControllerClass, "mIsSingleCarrier")

        val fModernMobileView = field(shadeCarrierClass, "mModernMobileView")

        val mAddIgnoredSlots = method(statusIconContainerClass, "addIgnoredSlots", List::class.java)
        val mRemoveIgnoredSlots = method(statusIconContainerClass, "removeIgnoredSlots", List::class.java)
        val mPostStartActivity = method(
            activityStarterClass,
            "postStartActivityDismissingKeyguard",
            Intent::class.java,
            Int::class.javaPrimitiveType!!,
        )

        val mGetConstraintSet = method(motionLayoutClass, "getConstraintSet", Int::class.javaPrimitiveType!!)
        val mUpdateState = method(motionLayoutClass, "updateState", Int::class.javaPrimitiveType!!, constraintSetClass)

        val mCsSetAlpha = method(constraintSetClass, "setAlpha", Int::class.javaPrimitiveType!!, Float::class.javaPrimitiveType!!)
        val mCsClear = method(constraintSetClass, "clear", Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
        val mCsConnect4 = method(
            constraintSetClass,
            "connect",
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
        )
        val mCsConnect5 = method(
            constraintSetClass,
            "connect",
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
        )
        val mCsSetHorizontalBias = method(
            constraintSetClass,
            "setHorizontalBias",
            Int::class.javaPrimitiveType!!,
            Float::class.javaPrimitiveType!!,
        )
        val mCsConstrainedWidth = method(
            constraintSetClass,
            "constrainedWidth",
            Int::class.javaPrimitiveType!!,
            Boolean::class.javaPrimitiveType!!,
        )
        val mCsConstrainWidth = method(
            constraintSetClass,
            "constrainWidth",
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
        )
        val mCsSetMargin = method(
            constraintSetClass,
            "setMargin",
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
        )

        val mSetStaticDrawableColor = modernMobileViewClass?.let {
            runCatching {
                method(it, "setStaticDrawableColor", Int::class.javaPrimitiveType!!, Int::class.javaPrimitiveType!!)
            }.getOrNull()
        }

        // Resolve LocationBasedMobileViewModel -> MobileIconViewModelCommon.isVisible().value for live toggle sync.
        val locationVmClass = Reflect.findClassIfExists(CLASS_LOCATION_VM, loader)
        val commonVmClass = Reflect.findClassIfExists(CLASS_COMMON_VM, loader)
        val stateFlowClass = Reflect.findClassIfExists("kotlinx.coroutines.flow.StateFlow", loader)
        val fCommonImpl: Field? = if (locationVmClass != null && commonVmClass != null) {
            locationVmClass.declaredFields.firstOrNull { commonVmClass.isAssignableFrom(it.type) }
                ?.apply { isAccessible = true }
        } else null
        val mCommonIsVisible: Method? = commonVmClass?.let {
            runCatching { method(it, "isVisible") }.getOrNull()
        }
        val mStateFlowGetValue: Method? = stateFlowClass?.let {
            runCatching { method(it, "getValue") }.getOrNull()
        }

        featureEnabled = prefs.getBoolean(PREF_KEY, false)
        showSecondsEnabled = prefs.getBoolean(SettingKeys.QS_SECONDS, false)

        fun idsFor(context: Context): ResourceIds =
            cachedIds ?: ResourceIds(context).also { cachedIds = it }

        fun readBaseVisible(viewModel: Any): Boolean {
            if (fCommonImpl == null || mCommonIsVisible == null || mStateFlowGetValue == null) return true
            return runCatching {
                val common = fCommonImpl.get(viewModel) ?: return@runCatching true
                val flow = mCommonIsVisible.invoke(common) ?: return@runCatching true
                (mStateFlowGetValue.invoke(flow) as? Boolean) ?: true
            }.getOrDefault(true)
        }

        fun ensureIgnoredSlots(controller: Any, state: ControllerState, ids: ResourceIds) {
            val stacked = StackedMobileHooks.stackedSlot() ?: ids.fallbackStackedSlot
            if (state.ignoredSlots.isNotEmpty() && state.lastStackedSlot == stacked) return
            @Suppress("UNCHECKED_CAST")
            val baseSlots = (fCarrierIconSlots.get(controller) as? List<String>) ?: emptyList()
            val updated = QsCarrierGroupPolicy.computeIgnoredSlotList(baseSlots, stacked)
            val previous = state.ignoredSlots
            state.ignoredSlots = updated
            state.lastStackedSlot = stacked
            if (state.slotsIgnored && updated != previous) {
                mAddIgnoredSlots.invoke(state.iconContainer, updated)
            }
        }

        fun getOrCreateState(controller: Any): ControllerState? {
            if (controller === fastController) return fastState
            controllers[controller]?.let { existing ->
                fastController = controller
                fastState = existing
                return existing
            }
            val header = fHeader.get(controller) as? View ?: return null
            val context = fContext.get(controller) as? Context ?: return null
            val clock = fClock.get(controller) as? TextView ?: return null
            val iconContainer = fIconContainer.get(controller) ?: return null
            val carrierGroup = fCarrierGroup.get(controller) as? ViewGroup ?: return null
            val carrierGroupController = fCarrierGroupController.get(controller) ?: return null
            val noSim = fNoSimTextView.get(carrierGroupController) as? TextView
            val groups = (fCarrierGroups.get(carrierGroupController) as? Array<*>)
                ?.mapNotNull { it as? View }
                ?.toTypedArray()
                ?: emptyArray()
            val ids = idsFor(context)
            val state = ControllerState(
                header = header,
                context = context,
                clock = clock,
                iconContainer = iconContainer,
                carrierGroup = carrierGroup,
                carrierGroupController = carrierGroupController,
                noSimTextView = noSim,
                carrierViews = groups,
            )
            ensureIgnoredSlots(controller, state, ids)
            controllers[controller] = state
            fastController = controller
            fastState = state
            return state
        }

        fun suppressActivityViews(root: View, ids: ResourceIds) {
            if (ids.idInoutContainer != 0) {
                root.findViewById<View>(ids.idInoutContainer)?.let { v ->
                    carrierActivityViews.add(v)
                    if (v.visibility != View.GONE) v.visibility = View.GONE
                }
            }
            if (ids.idMobileIn != 0) {
                root.findViewById<View>(ids.idMobileIn)?.let { v ->
                    carrierActivityViews.add(v)
                    if (v.visibility != View.GONE) v.visibility = View.GONE
                }
            }
            if (ids.idMobileOut != 0) {
                root.findViewById<View>(ids.idMobileOut)?.let { v ->
                    carrierActivityViews.add(v)
                    if (v.visibility != View.GONE) v.visibility = View.GONE
                }
            }
        }

        fun resolveTintAndContrast(context: Context, ids: ResourceIds): Pair<Int, Int> {
            val tint = if (ids.colorQsIcon != 0) {
                runCatching { context.resources.getColor(ids.colorQsIcon, null) }.getOrDefault(Color.WHITE)
            } else Color.WHITE
            val contrast = runCatching {
                val attrs = context.obtainStyledAttributes(intArrayOf(android.R.attr.textColorPrimaryInverse))
                try {
                    attrs.getColor(0, if (Color.luminance(tint) > 0.5f) Color.BLACK else Color.WHITE)
                } finally {
                    attrs.recycle()
                }
            }.getOrDefault(if (Color.luminance(tint) > 0.5f) Color.BLACK else Color.WHITE)
            return tint to contrast
        }

        fun applyTextStyle(tv: TextView, tint: Int, styleRes: Int, styleGen: Int) {
            if (styleRes != 0 && styledViews[tv] != styleGen) {
                runCatching { tv.setTextAppearance(styleRes) }
                styledViews[tv] = styleGen
            }
            if (tv.currentTextColor != tint) {
                tv.setTextColor(tint)
            }
        }

        fun applyCarrierStyling(state: ControllerState, force: Boolean = false) {
            val ids = idsFor(state.context)
            val (tint, contrast) = resolveTintAndContrast(state.context, ids)
            val styleRes = if (ids.styleNtDate != 0) ids.styleNtDate else ids.styleQsStatus
            val tintKey = (tint.toLong() shl 32) or (contrast.toLong() and 0xffffffffL)

            if (force || !state.hasAppliedTint || state.lastTint != tint || state.lastContrast != contrast) {
                state.lastTint = tint
                state.lastContrast = contrast
                state.hasAppliedTint = true
            }

            state.noSimTextView?.let { applyTextStyle(it, tint, styleRes, state.styleGeneration) }
            for (carrier in state.carrierViews) {
                val modern = fModernMobileView.get(carrier) as? ViewGroup ?: continue
                suppressActivityViews(modern, ids)
                if (ids.idMobileCarrierText != 0) {
                    modern.findViewById<TextView>(ids.idMobileCarrierText)?.let { tv ->
                        applyTextStyle(tv, tint, styleRes, state.styleGeneration)
                    }
                }
                if (ids.idMobileCombo != 0 && mSetStaticDrawableColor != null) {
                    modern.findViewById<View>(ids.idMobileCombo)?.let { mobileView ->
                        if (force || tintedViews[mobileView] != tintKey) {
                            runCatching { mSetStaticDrawableColor.invoke(mobileView, tint, contrast) }
                            tintedViews[mobileView] = tintKey
                        }
                    }
                }
            }
        }

        fun syncModernMobileVisibility(state: ControllerState) {
            val ids = idsFor(state.context)
            if (ids.idMobileCombo == 0) return
            val isSingleCarrier = fIsSingleCarrier.getBoolean(state.carrierGroupController)
            val enabled = featureEnabled
            for (carrier in state.carrierViews) {
                val modern = fModernMobileView.get(carrier) as? ViewGroup ?: continue
                val mobileView = modern.findViewById<View>(ids.idMobileCombo) ?: continue
                val vm = boundMobileViews[mobileView] ?: continue
                val baseVisible = readBaseVisible(vm)
                val targetVisible = QsCarrierGroupPolicy.resolveCarrierIconVisible(enabled, baseVisible, isSingleCarrier)
                val desiredVis = if (targetVisible) View.VISIBLE else View.GONE
                if (mobileView.visibility != desiredVis) {
                    mobileView.visibility = desiredVis
                    mobileView.requestLayout()
                }
            }
        }

        fun syncClickability(state: ControllerState, clickable: Boolean) {
            state.clicksEnabled = clickable
            state.noSimTextView?.let { tv ->
                if (tv.isClickable != clickable) tv.isClickable = clickable
                if (clickable) QsHeaderClickGuard.register(tv) else QsHeaderClickGuard.remove(tv)
            }
            for (carrier in state.carrierViews) {
                if (carrier.isClickable != clickable) carrier.isClickable = clickable
                if (clickable) QsHeaderClickGuard.register(carrier) else QsHeaderClickGuard.remove(carrier)
            }
        }

        fun syncSlotsAndClicksHotPath(controller: Any, state: ControllerState, enabled: Boolean) {
            val largeScreen = fLargeScreenActive.getBoolean(controller)
            val fraction = fQsExpandedFraction.getFloat(controller)
            val wantIgnored = QsCarrierGroupPolicy.shouldIgnoreMobileSlots(enabled, largeScreen, fraction)
            val wantClicks = QsCarrierGroupPolicy.shouldEnableCarrierClicks(enabled, largeScreen, fraction)

            if (wantIgnored != state.slotsIgnored) {
                val slots = state.ignoredSlots
                if (slots.isNotEmpty()) {
                    if (wantIgnored) {
                        mAddIgnoredSlots.invoke(state.iconContainer, slots)
                    } else {
                        mRemoveIgnoredSlots.invoke(state.iconContainer, slots)
                    }
                }
                state.slotsIgnored = wantIgnored
            }
            if (wantClicks != state.clicksEnabled) {
                syncClickability(state, wantClicks)
            }
        }

        fun widestDigitFor(clock: TextView): String {
            val locale = clock.resources.configuration.locales[0]
            if (locale == cachedWidestLocale) return cachedWidestDigit
            val zero = DecimalFormatSymbols(locale).zeroDigit
            var best = zero.toString()
            var bestWidth = -1f
            val paint = clock.paint
            for (i in 0..9) {
                val candidate = (zero.code + i).toChar().toString()
                val w = paint.measureText(candidate)
                if (w > bestWidth) {
                    bestWidth = w
                    best = candidate
                }
            }
            cachedWidestLocale = locale
            cachedWidestDigit = best
            return best
        }

        fun applyCarrierPadding(controller: Any, state: ControllerState) {
            val ids = idsFor(state.context)
            val clockScale = if (ids.dimenClockScale != 0) {
                runCatching { state.context.resources.getFloat(ids.dimenClockScale) }.getOrDefault(2f)
            } else 2f

            if (!featureEnabled) {
                if (state.lastStartPadding != Int.MIN_VALUE) {
                    val original = (state.clock.width * clockScale).toInt().coerceAtLeast(0)
                    state.carrierGroup.setPaddingRelative(original, 0, 0, 0)
                    state.lastStartPadding = Int.MIN_VALUE
                }
                return
            }

            val largeScreen = fLargeScreenActive.getBoolean(controller)
            val desired = if (largeScreen) {
                0
            } else {
                val density = state.context.resources.displayMetrics.density
                val clock = state.clock
                val widest = widestDigitFor(clock)
                val sample = QsCarrierGroupPolicy.widestClockSample(clock.text, widest, showSecondsEnabled)
                val measuredSample = ceil(Layout.getDesiredWidth(sample, clock.paint).toDouble()).toInt() +
                    clock.compoundPaddingLeft + clock.compoundPaddingRight
                val baseClockWidth = maxOf(measuredSample, clock.width)
                val scaledClockWidth = ceil(baseClockWidth * clockScale.toDouble()).toInt()
                val gapPx = (8f * density).toInt()
                val containerWidth = (state.header.width - state.header.paddingLeft - state.header.paddingRight)
                    .coerceAtLeast(0)
                val minCarrierWidth = (96f * density).toInt()
                QsCarrierGroupPolicy.computeCarrierStartPaddingPx(
                    scaledClockWidthPx = scaledClockWidth,
                    gapPx = gapPx,
                    containerWidthPx = containerWidth,
                    minCarrierWidthPx = minCarrierWidth,
                )
            }

            if (state.lastStartPadding != desired || state.carrierGroup.paddingStart != desired) {
                state.carrierGroup.setPaddingRelative(desired, 0, 0, 0)
                state.lastStartPadding = desired
            }
        }

        fun applyConstraints(state: ControllerState, reloaded: Boolean = false) {
            val ids = idsFor(state.context)
            val carrierId = state.carrierGroup.id
            val clockId = state.clock.id
            if (carrierId == View.NO_ID || clockId == View.NO_ID) return

            val enabled = featureEnabled
            if (!enabled) {
                if (!state.constraintsPatched && !reloaded) return
                val qsCs = mGetConstraintSet.invoke(state.header, qsConstraintId)
                if (qsCs != null) {
                    mCsSetAlpha.invoke(qsCs, carrierId, 0f)
                    mCsClear.invoke(qsCs, carrierId, TOP)
                    mCsClear.invoke(qsCs, carrierId, BOTTOM)
                    mCsClear.invoke(qsCs, carrierId, END)
                    if (ids.idPrivacyContainer != 0) {
                        mCsConnect4.invoke(qsCs, carrierId, BOTTOM, ids.idPrivacyContainer, BOTTOM)
                    }
                    mCsConnect4.invoke(qsCs, carrierId, END, PARENT_ID, END)
                    mCsConnect4.invoke(qsCs, carrierId, START, clockId, START)
                    mCsSetHorizontalBias.invoke(qsCs, carrierId, 0.5f)
                    mUpdateState.invoke(state.header, qsConstraintId, qsCs)
                }
                val largeCs = mGetConstraintSet.invoke(state.header, largeConstraintId)
                if (largeCs != null) {
                    mCsSetAlpha.invoke(largeCs, carrierId, 0f)
                    mCsSetMargin.invoke(largeCs, carrierId, END, 0)
                    mUpdateState.invoke(state.header, largeConstraintId, largeCs)
                }
                state.constraintsPatched = false
                return
            }

            if (!reloaded && state.constraintsPatched && state.lastAppliedPrivacyInConstraints == state.privacyChipVisible) {
                return
            }

            val density = state.context.resources.displayMetrics.density
            val qsCs = mGetConstraintSet.invoke(state.header, qsConstraintId)
            if (qsCs != null) {
                mCsSetAlpha.invoke(qsCs, carrierId, 1f)
                mCsClear.invoke(qsCs, carrierId, TOP)
                mCsClear.invoke(qsCs, carrierId, BOTTOM)
                mCsClear.invoke(qsCs, carrierId, START)
                mCsClear.invoke(qsCs, carrierId, END)
                mCsConnect4.invoke(qsCs, carrierId, TOP, clockId, TOP)
                mCsConnect4.invoke(qsCs, carrierId, BOTTOM, clockId, BOTTOM)
                mCsConnect4.invoke(qsCs, carrierId, START, clockId, START)
                if (state.privacyChipVisible && ids.idPrivacyContainer != 0) {
                    val privacyGap = (6f * density).toInt()
                    mCsConnect5.invoke(qsCs, carrierId, END, ids.idPrivacyContainer, START, privacyGap)
                } else if (ids.idEndGuide != 0) {
                    mCsConnect5.invoke(qsCs, carrierId, END, ids.idEndGuide, END, 0)
                } else {
                    mCsConnect5.invoke(qsCs, carrierId, END, PARENT_ID, END, 0)
                }
                mCsSetHorizontalBias.invoke(qsCs, carrierId, 1f)
                mCsConstrainedWidth.invoke(qsCs, carrierId, true)
                mCsConstrainWidth.invoke(qsCs, carrierId, ViewGroup.LayoutParams.WRAP_CONTENT)
                mUpdateState.invoke(state.header, qsConstraintId, qsCs)
            }

            val largeCs = mGetConstraintSet.invoke(state.header, largeConstraintId)
            if (largeCs != null) {
                mCsSetAlpha.invoke(largeCs, carrierId, 1f)
                mCsSetHorizontalBias.invoke(largeCs, carrierId, 1f)
                mCsSetMargin.invoke(largeCs, carrierId, END, (8f * density).toInt())
                mUpdateState.invoke(state.header, largeConstraintId, largeCs)
            }

            state.constraintsPatched = true
            state.lastAppliedPrivacyInConstraints = state.privacyChipVisible
        }

        fun applyFullState(controller: Any, reloaded: Boolean = false, forceStyle: Boolean = false) {
            val state = getOrCreateState(controller) ?: return
            val ids = idsFor(state.context)
            ensureIgnoredSlots(controller, state, ids)

            val enabled = featureEnabled
            val targetVisibility = if (enabled) View.VISIBLE else View.INVISIBLE
            if (state.carrierGroup.visibility != targetVisibility) {
                state.carrierGroup.visibility = targetVisibility
            }

            applyConstraints(state, reloaded = reloaded)
            applyCarrierPadding(controller, state)
            syncModernMobileVisibility(state)
            if (enabled) {
                applyCarrierStyling(state, force = forceStyle)
            }
            syncSlotsAndClicksHotPath(controller, state, enabled)
        }

        // 1. ShadeHeaderController lifecycle & config hooks
        Hooks.method(shadeHeaderClass, "onViewAttached", intercept(after = after@{ call ->
            if (call.hasThrowable()) return@after
            val controller = call.thisObject ?: return@after
            featureEnabled = prefs.getBoolean(PREF_KEY, false)
            showSecondsEnabled = prefs.getBoolean(SettingKeys.QS_SECONDS, false)
            applyFullState(controller, reloaded = true, forceStyle = true)
            val state = getOrCreateState(controller) ?: return@after
            // Re-check padding once layout settles (e.g. header width & clock measure).
            state.header.post { runCatching { applyCarrierPadding(controller, state) } }
        }))

        Hooks.method(shadeHeaderClass, "onViewDetached", intercept(before = before@{ call ->
            val controller = call.thisObject ?: return@before
            val state = controllers[controller] ?: return@before
            syncClickability(state, false)
        }))

        Hooks.method(shadeHeaderClass, "loadConstraints", intercept(after = after@{ call ->
            if (call.hasThrowable()) return@after
            val controller = call.thisObject ?: return@after
            val state = getOrCreateState(controller) ?: return@after
            applyConstraints(state, reloaded = true)
        }))

        Hooks.methodsIfPresent(shadeHeaderClass, "updateConstraints", intercept(after = after@{ call ->
            if (call.hasThrowable() || call.args.isNotEmpty()) return@after
            val controller = call.thisObject ?: return@after
            val state = getOrCreateState(controller) ?: return@after
            applyCarrierPadding(controller, state)
            if (featureEnabled) syncSlotsAndClicksHotPath(controller, state, true)
        }))

        Hooks.method(shadeHeaderClass, "updateCarrierGroupPadding", intercept(before = before@{ call ->
            if (!featureEnabled) return@before
            val controller = call.thisObject ?: return@before
            val state = getOrCreateState(controller) ?: return@before
            applyCarrierPadding(controller, state)
            call.result = null
        }))

        Hooks.method(shadeHeaderClass, "updateIconColor", intercept(after = after@{ call ->
            if (call.hasThrowable() || !featureEnabled) return@after
            val controller = call.thisObject ?: return@after
            val state = getOrCreateState(controller) ?: return@after
            applyCarrierStyling(state, force = true)
        }))

        Hooks.method(shadeHeaderClass, "updateNTFontStyle", intercept(after = after@{ call ->
            if (call.hasThrowable() || !featureEnabled) return@after
            val controller = call.thisObject ?: return@after
            val state = getOrCreateState(controller) ?: return@after
            state.styleGeneration++
            cachedWidestLocale = null
            applyCarrierStyling(state, force = true)
            state.clock.post { runCatching { applyCarrierPadding(controller, state) } }
        }))

        // Hot-path hook (called on every QS expansion frame) — zero allocations, zero locks, zero reflection lookups.
        Hooks.method(shadeHeaderClass, "updateIgnoredSlots", intercept(before = before@{ call ->
            if (!featureEnabled) return@before
            val controller = call.thisObject ?: return@before
            val state = getOrCreateState(controller) ?: return@before
            syncSlotsAndClicksHotPath(controller, state, true)
            call.result = null
        }))

        // Privacy chip visibility listener -> shift carrier_group left when chip is visible, flush to end_guide when hidden.
        val chipListenerClass = Reflect.findClassIfExists(CLASS_CHIP_LISTENER, loader)
        if (chipListenerClass != null) {
            val fOuter = runCatching { field(chipListenerClass, "this$0") }.getOrNull()
            if (fOuter != null) {
                Hooks.methodsIfPresent(chipListenerClass, "onChipVisibilityRefreshed", intercept(after = after@{ call ->
                    if (call.hasThrowable()) return@after
                    val visible = call.args.firstOrNull() as? Boolean ?: return@after
                    val controller = fOuter.get(call.thisObject) ?: return@after
                    val state = getOrCreateState(controller) ?: return@after
                    if (state.privacyChipVisible != visible) {
                        state.privacyChipVisible = visible
                        if (featureEnabled) applyConstraints(state, reloaded = false)
                    }
                }))
            }
        }

        // 2. Bypass isSingleCarrier suppression so 1-SIM shows 4G/5G + signal in carrier_group.
        val isVisibleLambdaClass = Reflect.findClassIfExists(CLASS_CARRIER_VM_VISIBLE, loader)
        if (isVisibleLambdaClass != null) {
            val fZ0 = runCatching { field(isVisibleLambdaClass, "Z$0") }.getOrNull()
            if (fZ0 != null) {
                Hooks.methods(isVisibleLambdaClass, "invokeSuspend", intercept(after = after@{ call ->
                    if (call.hasThrowable() || !featureEnabled) return@after
                    val self = call.thisObject ?: return@after
                    call.result = fZ0.getBoolean(self)
                }))
            }
        }
        val kairosVisibleLambdaClass = Reflect.findClassIfExists(CLASS_CARRIER_VM_KAIROS_VISIBLE, loader)
        if (kairosVisibleLambdaClass != null) {
            val fZ0 = runCatching { field(kairosVisibleLambdaClass, "Z$0") }.getOrNull()
            if (fZ0 != null) {
                Hooks.methodsIfPresent(kairosVisibleLambdaClass, "invokeSuspend", intercept(after = after@{ call ->
                    if (call.hasThrowable() || !featureEnabled) return@after
                    val self = call.thisObject ?: return@after
                    call.result = fZ0.getBoolean(self)
                }))
            }
        }

        // 3. Track ModernShadeCarrierGroupMobileView bindings & suppress inout_container jitter from creation.
        val modernCarrierCompanion = Reflect.findClassIfExists(CLASS_MODERN_CARRIER_COMPANION, loader)
        if (modernCarrierCompanion != null) {
            Hooks.methodsIfPresent(modernCarrierCompanion, "constructAndBind", intercept(after = after@{ call ->
                if (call.hasThrowable()) return@after
                val view = call.result as? ViewGroup ?: return@after
                val ids = idsFor(view.context)
                suppressActivityViews(view, ids)
                val vm = call.args.getOrNull(3)
                if (vm != null && ids.idMobileCombo != 0) {
                    view.findViewById<View>(ids.idMobileCombo)?.let { mobileCombo ->
                        boundMobileViews[mobileCombo] = vm
                    }
                }
            }))
        }

        Hooks.methodsIfPresent(shadeCarrierClass, "addModernMobileView", intercept(after = after@{ call ->
            if (call.hasThrowable()) return@after
            val modern = call.args.firstOrNull() as? ViewGroup ?: return@after
            val ids = idsFor(modern.context)
            suppressActivityViews(modern, ids)
            if (featureEnabled) {
                for ((_, state) in controllers) {
                    applyCarrierStyling(state, force = false)
                    syncModernMobileVisibility(state)
                }
            }
        }))

        // Block traffic arrow visibility toggling (GONE <-> VISIBLE) inside ShadeCarrierGroup to prevent layout jitter.
        hookActivityCollector(loader, "com.android.systemui.statusbar.pipeline.mobile.ui.binder.MobileIconBinder\$bind\$1\$2\$1\$9\$1", "\$activityIn", "emit")
        hookActivityCollector(loader, "com.android.systemui.statusbar.pipeline.mobile.ui.binder.MobileIconBinder\$bind\$1\$2\$1\$10\$1", "\$activityOut", "emit")
        hookActivityCollector(loader, "com.android.systemui.statusbar.pipeline.mobile.ui.binder.MobileIconBinder\$bind\$1\$2\$1\$11\$1", "\$activityContainer", "emit")
        hookActivityCollector(loader, "com.android.systemui.statusbar.pipeline.mobile.ui.binder.MobileIconBinderKairos\$bind\$3\$2\$1\$1\$9", "\$activityIn", "invoke")
        hookActivityCollector(loader, "com.android.systemui.statusbar.pipeline.mobile.ui.binder.MobileIconBinderKairos\$bind\$3\$2\$1\$1\$10", "\$activityOut", "invoke")
        hookActivityCollector(loader, "com.android.systemui.statusbar.pipeline.mobile.ui.binder.MobileIconBinderKairos\$bind\$3\$2\$1\$1\$11", "\$activityContainer", "invoke")

        // 4. Intercept carrier tap to open SIM settings (with fallback) and guard collapsed state.
        Hooks.methodsIfPresent(carrierGroupControllerClass, "lambda\$new\$0", intercept(before = before@{ call ->
            if (!featureEnabled) return@before
            val view = call.args.firstOrNull() as? View ?: return@before
            val controllerObj = call.thisObject ?: return@before
            call.result = null
            val groupAlpha = (view.parent as? View)?.alpha ?: 1f
            if (!view.isShown || !view.isClickable || groupAlpha < 0.1f) return@before
            val starter = fActivityStarter.get(controllerObj) ?: return@before
            val action = cachedSimSettingsAction ?: QsCarrierGroupPolicy.resolveSimSettingsAction { candidate ->
                Intent(candidate).resolveActivity(view.context.packageManager) != null
            }.also { cachedSimSettingsAction = it }
            runCatching {
                mPostStartActivity.invoke(starter, Intent(action), 0)
            }.onFailure {
                Hooks.unavailable(FEATURE, "openSimSettings", it)
            }
        }))

        // 5. Live preference updates (no SystemUI restart required).
        prefs.addListener {
            val newEnabled = prefs.getBoolean(PREF_KEY, false)
            val newSeconds = prefs.getBoolean(SettingKeys.QS_SECONDS, false)
            val changed = newEnabled != featureEnabled || newSeconds != showSecondsEnabled
            featureEnabled = newEnabled
            showSecondsEnabled = newSeconds
            if (!changed) return@addListener
            mainHandler.post {
                for (controller in controllers.keys.toList()) {
                    runCatching {
                        applyFullState(controller, reloaded = false, forceStyle = newEnabled)
                        if (newEnabled) {
                            controllers[controller]?.let { st ->
                                st.clock.post { runCatching { applyCarrierPadding(controller, st) } }
                            }
                        }
                    }.onFailure { Hooks.unavailable(FEATURE, "liveUpdate", it) }
                }
            }
        }
    }

    private fun hookActivityCollector(loader: ClassLoader, className: String, viewFieldName: String, methodName: String) {
        val cls = Reflect.findClassIfExists(className, loader) ?: return
        val fView = runCatching { field(cls, viewFieldName) }.getOrNull() ?: return
        val unit = runCatching {
            val unitClass = Reflect.findClass("kotlin.Unit", loader)
            Reflect.getStaticObjectField(unitClass, "INSTANCE")
        }.getOrNull()
        Hooks.methodsIfPresent(cls, methodName, intercept(before = before@{ call ->
            val target = fView.get(call.thisObject) as? View ?: return@before
            if (target in carrierActivityViews) {
                if (target.visibility != View.GONE) target.visibility = View.GONE
                val isVoid = (call.method as? Method)?.returnType == Void.TYPE
                call.result = if (isVoid) null else unit
            }
        }))
    }

    private fun field(type: Class<*>, name: String): Field =
        generateSequence(type) { it.superclass }
            .mapNotNull { candidate -> runCatching { candidate.getDeclaredField(name) }.getOrNull() }
            .firstOrNull()?.apply { isAccessible = true }
            ?: throw NoSuchFieldException("${type.name}.$name")

    private fun method(type: Class<*>, name: String, vararg params: Class<*>): Method =
        Reflect.method(type, name, *params)
}
