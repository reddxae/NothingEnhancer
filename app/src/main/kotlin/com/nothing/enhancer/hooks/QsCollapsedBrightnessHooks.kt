package com.nothing.enhancer.hooks

import android.content.res.Configuration
import android.content.res.Resources
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.os.Handler
import android.os.Looper
import android.view.View
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method

class QsCollapsedBrightnessHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.QS_COLLAPSED_BRIGHTNESS
        private const val FEATURE = "QsCollapsedBrightness"

        private const val CLASS_QS_IMPL = "com.android.systemui.qs.QSImpl"
        private const val CLASS_QS_IMPL_EX = "com.nothing.systemui.qs.QSImplEx"
        private const val CLASS_QS_PANEL = "com.android.systemui.qs.QSPanel"
        private const val CLASS_QUICK_QS_PANEL = "com.android.systemui.qs.QuickQSPanel"
        private const val CLASS_QS_CONTAINER = "com.android.systemui.qs.QSContainerImpl"
        private const val CLASS_QSC_IMPL = "com.android.systemui.shade.QuickSettingsControllerImpl"
        private const val CLASS_QS_HEIGHT_LISTENER = "com.android.systemui.plugins.qs.QS\$HeightListener"
        private const val CLASS_MEDIA_HOST = "com.android.systemui.media.controls.ui.view.MediaHost"
        private const val CLASS_R_COLOR = "com.android.systemui.res.R\$color"
        private const val CLASS_R_DIMEN = "com.android.systemui.res.R\$dimen"
        private const val CLASS_R_ID = "com.android.systemui.res.R\$id"
        private const val FALLBACK_LIGHT_SHADE_BG = 0xFFEBEBEB.toInt()
        private const val FALLBACK_DARK_SHADE_BG = 0xFF1F1F1F.toInt()
        private const val BACKDROP_ANTI_HALO_INSET_PX = 2
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    // Resolved once at install() — zero string reflection and zero Resources.getIdentifier() in hot paths.
    private var dimenCellSize = 0
    private var dimenCellPadding = 0
    private var dimenBrightnessMirrorHeight = 0
    private var idQsFooter = 0
    private var colorNtScrimBehind1 = 0
    private var colorShadePanelBase = 0

    private lateinit var quickQsPanelClass: Class<*>
    private lateinit var fieldQsPanelBrightnessView: Field
    private lateinit var fieldQsPanelTileLayout: Field
    private lateinit var fieldQsPanelUsingHorizontal: Field
    private lateinit var fieldQsImplInSplitShade: Field
    private lateinit var fieldQsImplLastExpansion: Field
    private lateinit var fieldQsImplContainer: Field
    private lateinit var fieldQsImplScrollView: Field
    private lateinit var fieldQsImplEx: Field
    private var fieldQsImplPanelView: Field? = null
    private var fieldQsImplQsMediaHost: Field? = null
    private var fieldQsImplQqsMediaHost: Field? = null
    private lateinit var fieldQsImplExQsImpl: Field

    private lateinit var methodQuickQsPanelUpdatePadding: Method
    private lateinit var methodQsImplIsCustomizing: Method
    private lateinit var methodQsImplExOnExpansionAnim: Method
    private lateinit var methodQsContainerUpdateExpansion: Method
    private var methodQscUpdateHeights: Method? = null
    private var methodQscUpdateExpansion: Method? = null
    private var methodHeightListenerOnChanged: Method? = null
    private var methodMediaHostGetVisible: Method? = null
    private var methodMediaHostGetHostView: Method? = null

    // Live UI references (main-thread accessed, WeakReference to avoid leaks across SystemUI recreations).
    private var quickQsPanelRef: WeakReference<View>? = null
    private var qsPanelRef: WeakReference<View>? = null
    private var qsImplRef: WeakReference<Any>? = null
    private var qscImplRef: WeakReference<Any>? = null
    private var qsFooterRef: WeakReference<View>? = null

    // Main-thread before->after handoff for onQSExpansionChangedForAnimation (zero redundant reflection/allocations).
    private var frameBrightnessView: View? = null
    private var frameQsPanel: View? = null
    private var frameQsImpl: Any? = null
    private var frameControlled = false
    private var frameMaskedBrightnessOnPanel = false

    // Same-state fast-skip cache (eliminates redundant 120Hz work during shade-open at expansion == 0f).
    private var lastAppliedControl = false
    private var lastAppliedExpansionBits = Int.MIN_VALUE
    private var lastAppliedSliderTop = Int.MIN_VALUE
    private var lastAppliedSliderHeight = Int.MIN_VALUE
    private var lastAppliedTileTop = Int.MIN_VALUE
    private var lastAppliedTileBottom = Int.MIN_VALUE
    private var lastAppliedFooterTop = Int.MIN_VALUE
    private var lastAppliedFooterBottom = Int.MIN_VALUE
    private var lastAppliedNightMode = Int.MIN_VALUE
    private var lastAppliedStaleMedia = false

    // Stale (QS-only) media player fade tracking.
    private var staleMediaHostViewRef: WeakReference<View>? = null
    private var staleMediaAlphaModified = false

    // Reusable hardware clip rects and opaque shade-matched slider pill backdrop (zero per-frame allocations).
    private val tileClipRect = Rect()
    private val footerClipRect = Rect()
    private var clippedTileLayoutRef: WeakReference<View>? = null
    private var clippedFooterRef: WeakReference<View>? = null
    private var lastTileClipBottom = Int.MIN_VALUE
    private var lastTileClipWidth = -1
    private var lastFooterClipBottom = Int.MIN_VALUE
    private var lastFooterClipWidth = -1

    private var backdropBrightnessRef: WeakReference<View>? = null
    private var backdropDrawable: NoPaddingInsetDrawable? = null
    private var backdropColor = 0
    private var backdropPadLeft = -1
    private var backdropPadRight = -1
    private var backdropHeight = -1
    private var backdropAlpha = -1
    private var backdropApplied = false

    @Volatile
    private var prefEnabled = false
    private var sliderAdjusted = false
    private var inSplitShade = false
    private var lastValidCollapsedY = 0f

    // Per-configuration cached dimension pixels & shade surface color for zero-overhead 120Hz frames.
    private var cachedDensityDpi = Int.MIN_VALUE
    private var cachedOrientation = Int.MIN_VALUE
    private var cachedSmallestWidthDp = Int.MIN_VALUE
    private var cachedUiModeNight = Int.MIN_VALUE
    private var cachedCellSizePx = 0
    private var cachedCellPaddingPx = 0
    private var cachedSliderHeightPx = 0
    private var cachedShadeBgColor = FALLBACK_LIGHT_SHADE_BG

    override fun install(scope: HookScope, prefs: Prefs) {
        val loader = scope.classLoader
        val qsImplClass = Reflect.findClassIfExists(CLASS_QS_IMPL, loader) ?: return
        val qsImplExClass = Reflect.findClassIfExists(CLASS_QS_IMPL_EX, loader) ?: return
        val qsPanelClass = Reflect.findClassIfExists(CLASS_QS_PANEL, loader) ?: return
        quickQsPanelClass = Reflect.findClassIfExists(CLASS_QUICK_QS_PANEL, loader) ?: return
        val qsContainerClass = Reflect.findClassIfExists(CLASS_QS_CONTAINER, loader) ?: return
        val rDimenClass = Reflect.findClassIfExists(CLASS_R_DIMEN, loader) ?: return
        val rIdClass = Reflect.findClassIfExists(CLASS_R_ID, loader)
        val rColorClass = Reflect.findClassIfExists(CLASS_R_COLOR, loader)

        dimenCellSize = resolveStaticInt(rDimenClass, "cell_size")
        dimenCellPadding = resolveStaticInt(rDimenClass, "cell_padding")
        dimenBrightnessMirrorHeight = resolveStaticInt(rDimenClass, "brightness_mirror_height")
        if (dimenCellSize == 0 || dimenCellPadding == 0 || dimenBrightnessMirrorHeight == 0) {
            Hooks.log("$FEATURE: required R\$dimen resources not found")
            return
        }
        idQsFooter = if (rIdClass != null) resolveStaticInt(rIdClass, "qs_footer") else 0
        if (rColorClass != null) {
            colorNtScrimBehind1 = resolveStaticInt(rColorClass, "nt_scrim_behind_1")
            colorShadePanelBase = resolveStaticInt(rColorClass, "shade_panel_base")
        }

        fieldQsPanelBrightnessView = resolveField(qsPanelClass, "mBrightnessView") ?: return
        fieldQsPanelTileLayout = resolveField(qsPanelClass, "mTileLayout") ?: return
        fieldQsPanelUsingHorizontal = resolveField(qsPanelClass, "mUsingHorizontalLayout") ?: return
        fieldQsImplInSplitShade = resolveField(qsImplClass, "mInSplitShade") ?: return
        fieldQsImplLastExpansion = resolveField(qsImplClass, "mLastQSExpansion") ?: return
        fieldQsImplContainer = resolveField(qsImplClass, "mContainer") ?: return
        fieldQsImplScrollView = resolveField(qsImplClass, "mQSPanelScrollView") ?: return
        fieldQsImplEx = resolveField(qsImplClass, "mEx") ?: return
        fieldQsImplPanelView = resolveField(qsImplClass, "mPanelView")
        fieldQsImplQsMediaHost = resolveField(qsImplClass, "mQsMediaHost")
        fieldQsImplQqsMediaHost = resolveField(qsImplClass, "mQqsMediaHost")
        fieldQsImplExQsImpl = resolveField(qsImplExClass, "qSImpl") ?: return

        methodQuickQsPanelUpdatePadding = Reflect.method(quickQsPanelClass, "updatePadding")
        methodQsImplIsCustomizing = Reflect.method(qsImplClass, "isCustomizing")
        methodQsImplExOnExpansionAnim = Reflect.method(
            qsImplExClass,
            "onQSExpansionChangedForAnimation",
            Float::class.javaPrimitiveType!!,
            Boolean::class.javaPrimitiveType!!,
            View::class.java,
            View::class.java,
            Boolean::class.javaPrimitiveType!!,
        )
        methodQsContainerUpdateExpansion = Reflect.method(qsContainerClass, "updateExpansion")

        val qscImplClass = Reflect.findClassIfExists(CLASS_QSC_IMPL, loader)
        if (qscImplClass != null) {
            methodQscUpdateHeights = runCatching {
                Reflect.method(qscImplClass, "updateHeightsOnShadeLayoutChange")
            }.getOrNull()
            methodQscUpdateExpansion = runCatching {
                Reflect.method(qscImplClass, "updateExpansion")
            }.getOrNull()
        }
        val heightListenerClass = Reflect.findClassIfExists(CLASS_QS_HEIGHT_LISTENER, loader)
        if (heightListenerClass != null) {
            methodHeightListenerOnChanged = runCatching {
                Reflect.method(heightListenerClass, "onQsHeightChanged")
            }.getOrNull()
        }
        val mediaHostClass = Reflect.findClassIfExists(CLASS_MEDIA_HOST, loader)
        if (mediaHostClass != null) {
            methodMediaHostGetVisible = runCatching { Reflect.method(mediaHostClass, "getVisible") }.getOrNull()
            methodMediaHostGetHostView = runCatching { Reflect.method(mediaHostClass, "getHostView") }.getOrNull()
        }

        // Register listener before reading initial value so async RemotePreferenceProvider loads never race.
        prefs.addListener {
            val nowEnabled = prefs.getBoolean(PREF_KEY, false)
            if (nowEnabled != prefEnabled) {
                prefEnabled = nowEnabled
                mainHandler.post { applyLiveToggle(nowEnabled) }
            }
        }
        prefEnabled = prefs.getBoolean(PREF_KEY, false)

        // 1. Expand QuickQSPanel.paddingTop by (tileRowGap + sliderHeight) in portrait so
        //    QuickStatusBarHeader height, QQS media player, QSContainerImpl, and notifications shift cleanly.
        Hooks.hook(
            methodQuickQsPanelUpdatePadding,
            intercept(after = { call ->
                val quickQsPanel = call.thisObject as? View ?: return@intercept
                if (quickQsPanelRef?.get() !== quickQsPanel) {
                    quickQsPanelRef = WeakReference(quickQsPanel)
                }
                applyQuickQsPanelPadding(quickQsPanel, prefEnabled)
            }),
        )

        // 2. Track QSImpl lifecycle & split-shade state (cold methods).
        Hooks.methodsIfPresent(
            qsImplClass,
            "onComponentCreated",
            intercept(after = { call ->
                val qsImpl = call.thisObject ?: return@intercept
                qsImplRef = WeakReference(qsImpl)
                inSplitShade = readInSplitShade(qsImpl)
            }),
        )
        Hooks.method(
            qsImplClass,
            "setInSplitShade",
            Boolean::class.javaPrimitiveType!!,
            intercept(after = { call ->
                val qsImpl = call.thisObject ?: return@intercept
                qsImplRef = WeakReference(qsImpl)
                val split = call.args[0] as? Boolean ?: false
                if (inSplitShade != split) {
                    inSplitShade = split
                    val enabled = prefEnabled
                    if (enabled || sliderAdjusted) {
                        syncQuickQsPaddingAndSlider(enabled)
                    }
                }
            }),
        )

        // 3. Capture QuickSettingsControllerImpl for instant live minHeight sync on toggle ON/OFF.
        methodQscUpdateHeights?.let { updateHeightsMethod ->
            Hooks.hook(
                updateHeightsMethod,
                intercept(after = { call ->
                    val qsc = call.thisObject ?: return@intercept
                    if (qscImplRef?.get() !== qsc) {
                        qscImplRef = WeakReference(qsc)
                    }
                }),
            )
        }

        // 4. Sync slider position right after QSPanel layout (boot, density/config change, slider reinflation).
        Hooks.method(
            qsPanelClass,
            "onLayout",
            Boolean::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            Int::class.javaPrimitiveType!!,
            intercept(
                accepts = { prefEnabled || sliderAdjusted },
                after = { call ->
                    val panel = call.thisObject as? View ?: return@intercept
                    if (quickQsPanelClass.isInstance(panel)) return@intercept
                    if (qsPanelRef?.get() !== panel) {
                        qsPanelRef = WeakReference(panel)
                    }
                    val enabled = prefEnabled
                    if (!enabled && !sliderAdjusted) return@intercept
                    val qsImpl = qsImplRef?.get() ?: return@intercept
                    val brightnessView = fieldQsPanelBrightnessView.get(panel) as? View ?: return@intercept
                    val expansion = fieldQsImplLastExpansion.getFloat(qsImpl)
                    val customizing = methodQsImplIsCustomizing.invoke(qsImpl) as? Boolean ?: false
                    val control = shouldControlForState(panel, brightnessView, customizing, enabled, qsImpl)
                    applyResolvedSliderState(
                        qsPanel = panel,
                        brightnessView = brightnessView,
                        expansion = expansion,
                        control = control,
                        qsFooter = qsFooterRef?.get(),
                        qsImpl = qsImpl,
                    )
                },
            ),
        )

        // 5. Hot-path 120Hz animation hook: prevent QSImplEx from scaling/hiding/alpha-thrashing
        //    the brightness slider during expansion, smoothly translate it from collapsed 3rd-row
        //    to expanded position, GPU-clip mTileLayout/qs_footer at the slider's 50% midpoint,
        //    and smoothly fade stale QS-only media players past Nothing OS's 0.30 visibility flip.
        Hooks.hook(
            methodQsImplExOnExpansionAnim,
            intercept(
                accepts = { prefEnabled || sliderAdjusted || staleMediaAlphaModified },
                before = { call ->
                    frameBrightnessView = null
                    frameQsPanel = null
                    frameQsImpl = null
                    frameControlled = false
                    frameMaskedBrightnessOnPanel = false
                    val qsImplEx = call.thisObject ?: return@intercept
                    val brightnessView = call.args[3] as? View ?: return@intercept
                    val customizing = call.args[4] as? Boolean ?: false
                    val qsImpl = resolveQsImpl(qsImplEx)
                    val panel = resolveQsPanel(qsPanelClass, brightnessView) ?: return@intercept
                    val control = shouldControlForState(panel, brightnessView, customizing, prefEnabled, qsImpl)
                    frameBrightnessView = brightnessView
                    frameQsPanel = panel
                    frameQsImpl = qsImpl
                    frameControlled = control
                    if (control) {
                        // QSImplEx.onQSExpansionChangedForAnimation is null-safe for both args[3]
                        // (pivot/scale/visibility) and QSPanel.mBrightnessView (setAlpha(expansion)).
                        // Temporarily masking both prevents 120Hz 1f->0f->1f RenderNode thrash.
                        call.args[3] = null
                        fieldQsPanelBrightnessView.set(panel, null)
                        frameMaskedBrightnessOnPanel = true
                    }
                },
                after = { call ->
                    val brightnessView = frameBrightnessView
                    val panel = frameQsPanel
                    val qsImpl = frameQsImpl
                    val control = frameControlled
                    val wasMasked = frameMaskedBrightnessOnPanel
                    frameBrightnessView = null
                    frameQsPanel = null
                    frameQsImpl = null
                    frameControlled = false
                    frameMaskedBrightnessOnPanel = false
                    if (wasMasked && panel != null && brightnessView != null) {
                        fieldQsPanelBrightnessView.set(panel, brightnessView)
                    }
                    if (brightnessView == null || panel == null) return@intercept
                    val expansion = call.args[0] as? Float ?: return@intercept
                    val qsFooter = call.args[2] as? View
                    if (qsFooter != null && qsFooterRef?.get() !== qsFooter) {
                        qsFooterRef = WeakReference(qsFooter)
                    }
                    applyResolvedSliderState(
                        qsPanel = panel,
                        brightnessView = brightnessView,
                        expansion = expansion,
                        control = control,
                        qsFooter = qsFooter ?: qsFooterRef?.get(),
                        qsImpl = qsImpl,
                    )
                },
            ),
        )
    }

    private fun ensureCachedDimens(view: View) {
        val resources: Resources = view.resources
        val config: Configuration = resources.configuration
        val uiNight = config.uiMode and Configuration.UI_MODE_NIGHT_MASK
        if (config.densityDpi == cachedDensityDpi &&
            config.orientation == cachedOrientation &&
            config.smallestScreenWidthDp == cachedSmallestWidthDp &&
            uiNight == cachedUiModeNight
        ) return
        cachedDensityDpi = config.densityDpi
        cachedOrientation = config.orientation
        cachedSmallestWidthDp = config.smallestScreenWidthDp
        cachedUiModeNight = uiNight
        cachedCellSizePx = resources.getDimensionPixelSize(dimenCellSize)
        cachedCellPaddingPx = resources.getDimensionPixelSize(dimenCellPadding)
        cachedSliderHeightPx = resources.getDimensionPixelSize(dimenBrightnessMirrorHeight)
        cachedShadeBgColor = resolveOpaqueShadeBgColor(view, resources, uiNight)
        backdropDrawable = null
        lastValidCollapsedY = 0f
        invalidateFrameStateCache()
    }

    private fun invalidateFrameStateCache() {
        lastAppliedExpansionBits = Int.MIN_VALUE
        lastAppliedSliderTop = Int.MIN_VALUE
        lastAppliedSliderHeight = Int.MIN_VALUE
        lastAppliedTileTop = Int.MIN_VALUE
        lastAppliedTileBottom = Int.MIN_VALUE
        lastAppliedFooterTop = Int.MIN_VALUE
        lastAppliedFooterBottom = Int.MIN_VALUE
        lastAppliedNightMode = Int.MIN_VALUE
        lastAppliedStaleMedia = false
    }

    private fun isLightTheme(): Boolean = cachedUiModeNight != Configuration.UI_MODE_NIGHT_YES

    private fun resolveOpaqueShadeBgColor(view: View, resources: Resources, uiNight: Int): Int {
        val theme = view.context.theme
        val resId = when {
            colorNtScrimBehind1 != 0 -> colorNtScrimBehind1
            colorShadePanelBase != 0 -> colorShadePanelBase
            else -> 0
        }
        val resolved = if (resId != 0) {
            runCatching { resources.getColor(resId, theme) }.getOrNull()
        } else {
            null
        }
        val base = resolved ?: if (uiNight == Configuration.UI_MODE_NIGHT_YES) {
            FALLBACK_DARK_SHADE_BG
        } else {
            FALLBACK_LIGHT_SHADE_BG
        }
        return base or 0xFF000000.toInt()
    }

    private fun resolveQsImpl(qsImplEx: Any): Any? {
        val qsImpl = fieldQsImplExQsImpl.get(qsImplEx)
        if (qsImpl != null && qsImplRef?.get() !== qsImpl) {
            qsImplRef = WeakReference(qsImpl)
            inSplitShade = readInSplitShade(qsImpl)
        }
        return qsImpl ?: qsImplRef?.get()
    }

    private fun resolveQsPanel(qsPanelClass: Class<*>, brightnessView: View): View? {
        val existing = qsPanelRef?.get()
        if (existing != null) return existing
        val parent = (brightnessView.parent as? View)?.takeIf {
            qsPanelClass.isInstance(it) && !quickQsPanelClass.isInstance(it)
        } ?: return null
        qsPanelRef = WeakReference(parent)
        return parent
    }

    private fun shouldControlForState(
        qsPanel: View,
        brightnessView: View,
        isCustomizing: Boolean,
        enabled: Boolean,
        qsImpl: Any?,
    ): Boolean {
        ensureCachedDimens(qsPanel)
        val split = readInSplitShade(qsImpl)
        val horizontal = readUsingHorizontalLayout(qsPanel)
        val active = QsCollapsedBrightnessPolicy.shouldActivate(
            enabled = enabled,
            orientation = cachedOrientation,
            inSplitShade = split,
            usingHorizontalLayout = horizontal,
        )
        return QsCollapsedBrightnessPolicy.shouldControlSlider(
            active = active,
            isCustomizing = isCustomizing,
            currentVisibility = brightnessView.visibility,
        )
    }

    private fun readInSplitShade(qsImpl: Any?): Boolean {
        if (qsImpl == null) return inSplitShade
        return try {
            fieldQsImplInSplitShade.getBoolean(qsImpl)
        } catch (_: Throwable) {
            inSplitShade
        }
    }

    private fun readUsingHorizontalLayout(panel: View?): Boolean {
        if (panel == null) return false
        return try {
            fieldQsPanelUsingHorizontal.getBoolean(panel)
        } catch (_: Throwable) {
            false
        }
    }

    private fun applyQuickQsPanelPadding(quickQsPanel: View, enabled: Boolean) {
        ensureCachedDimens(quickQsPanel)
        val qsImpl = qsImplRef?.get()
        val split = readInSplitShade(qsImpl)
        inSplitShade = split
        val horizontal = readUsingHorizontalLayout(qsPanelRef?.get())
        val active = QsCollapsedBrightnessPolicy.shouldActivate(
            enabled = enabled,
            orientation = cachedOrientation,
            inSplitShade = split,
            usingHorizontalLayout = horizontal,
        )
        // QuickQSPanel.updatePadding() just set paddingTop to the exact stock qqs_layout_padding_top.
        val stockTop = quickQsPanel.paddingTop
        val targetTop = QsCollapsedBrightnessPolicy.targetQqsPaddingTopPx(
            stockPaddingTopPx = stockTop,
            cellPaddingPx = cachedCellPaddingPx,
            sliderHeightPx = cachedSliderHeightPx,
            active = active,
        )
        if (quickQsPanel.paddingTop != targetTop) {
            quickQsPanel.setPaddingRelative(
                quickQsPanel.paddingStart,
                targetTop,
                quickQsPanel.paddingEnd,
                quickQsPanel.paddingBottom,
            )
        }
    }

    private fun applyResolvedSliderState(
        qsPanel: View,
        brightnessView: View,
        expansion: Float,
        control: Boolean,
        qsFooter: View?,
        qsImpl: Any?,
    ) {
        val tileLayout = fieldQsPanelTileLayout.get(qsPanel) as? View
        if (!control) {
            if (sliderAdjusted || QsCollapsedBrightnessPolicy.floatChanged(brightnessView.translationY, 0f)) {
                brightnessView.translationY = 0f
                sliderAdjusted = false
            }
            lastValidCollapsedY = 0f
            invalidateFrameStateCache()
            clearSliderBackdrop(brightnessView)
            clearCurtainClip(tileLayout, qsFooter)
            restoreStaleMediaAlpha()
            return
        }

        val sliderTop = brightnessView.top
        val sliderHeight = brightnessView.height.takeIf { it > 0 } ?: cachedSliderHeightPx
        val tileTop = tileLayout?.top ?: qsPanel.paddingTop
        val tileBottom = tileLayout?.bottom ?: 0
        val footerTop = qsFooter?.top ?: 0
        val footerBottom = qsFooter?.bottom ?: 0
        val expansionBits = expansion.toBits()
        val staleMediaHostView = resolveStaleQsMediaHostView(qsImpl)
        val hasStaleMedia = staleMediaHostView != null

        // Fast-skip when nothing changed (e.g., 120Hz shade-open frames while qsExpansion stays 0f).
        if (sliderAdjusted &&
            lastAppliedControl &&
            lastAppliedExpansionBits == expansionBits &&
            lastAppliedSliderTop == sliderTop &&
            lastAppliedSliderHeight == sliderHeight &&
            lastAppliedTileTop == tileTop &&
            lastAppliedTileBottom == tileBottom &&
            lastAppliedFooterTop == footerTop &&
            lastAppliedFooterBottom == footerBottom &&
            lastAppliedNightMode == cachedUiModeNight &&
            lastAppliedStaleMedia == hasStaleMedia
        ) {
            return
        }

        val computedCollapsedY = QsCollapsedBrightnessPolicy.collapsedTranslationY(
            tileLayoutTopPx = tileTop,
            cellSizePx = cachedCellSizePx,
            cellPaddingPx = cachedCellPaddingPx,
            sliderLayoutTopPx = sliderTop,
        )
        val collapsedY = if (computedCollapsedY < 0f) {
            lastValidCollapsedY = computedCollapsedY
            computedCollapsedY
        } else {
            lastValidCollapsedY
        }
        val targetY = QsCollapsedBrightnessPolicy.translationYForExpansion(collapsedY, expansion)

        if (QsCollapsedBrightnessPolicy.floatChanged(brightnessView.translationY, targetY)) {
            brightnessView.translationY = targetY
        }
        if (QsCollapsedBrightnessPolicy.needsVisible(brightnessView.visibility)) {
            brightnessView.visibility = View.VISIBLE
        }
        if (QsCollapsedBrightnessPolicy.unitFloatChanged(brightnessView.alpha, 1f)) {
            brightnessView.alpha = 1f
        }
        if (QsCollapsedBrightnessPolicy.unitFloatChanged(brightnessView.scaleX, 1f)) {
            brightnessView.scaleX = 1f
        }
        if (QsCollapsedBrightnessPolicy.unitFloatChanged(brightnessView.scaleY, 1f)) {
            brightnessView.scaleY = 1f
        }
        sliderAdjusted = true

        // Keep Light-Theme pill backdrop persistently attached while active (never calling
        // View.setBackground(null) during swipes so NotificationStackScrollLayout never re-layouts),
        // but draw it ONLY mid-expansion (0f < expansion < 1f) via Drawable.setAlpha(0/255) so
        // at rest (0f and 1f) the native translucent slider has zero outline or halo.
        if (isLightTheme() && sliderTop > 0) {
            val midExpansion = expansion > 0f && expansion < 1f
            applySliderBackdrop(brightnessView, sliderHeight, visible = midExpansion)
        } else if (!isLightTheme()) {
            clearSliderBackdrop(brightnessView)
        }

        applyCurtainClip(qsPanel, tileLayout, qsFooter, sliderTop, sliderHeight, targetY, expansion)
        applyStaleMediaFade(staleMediaHostView, expansion)

        lastAppliedControl = true
        lastAppliedExpansionBits = expansionBits
        lastAppliedSliderTop = sliderTop
        lastAppliedSliderHeight = sliderHeight
        lastAppliedTileTop = tileTop
        lastAppliedTileBottom = tileBottom
        lastAppliedFooterTop = footerTop
        lastAppliedFooterBottom = footerBottom
        lastAppliedNightMode = cachedUiModeNight
        lastAppliedStaleMedia = hasStaleMedia
    }

    private fun resolveStaleQsMediaHostView(qsImpl: Any?): View? {
        if (qsImpl == null) return null
        val fQs = fieldQsImplQsMediaHost ?: return null
        val fQqs = fieldQsImplQqsMediaHost ?: return null
        val mVisible = methodMediaHostGetVisible ?: return null
        val mHostView = methodMediaHostGetHostView ?: return null
        return try {
            val qsHost = fQs.get(qsImpl) ?: return null
            val qsVisible = mVisible.invoke(qsHost) as? Boolean ?: false
            if (!qsVisible) return null
            val qqsHost = fQqs.get(qsImpl)
            val qqsVisible = if (qqsHost != null) mVisible.invoke(qqsHost) as? Boolean ?: false else false
            // Only stale (QS-only) media needs fade; active media in QQS morphs natively via MediaHierarchyManager.
            if (qqsVisible) return null
            mHostView.invoke(qsHost) as? View
        } catch (_: Throwable) {
            null
        }
    }

    private fun applyStaleMediaFade(hostView: View?, expansion: Float) {
        if (hostView == null) {
            restoreStaleMediaAlpha()
            return
        }
        val prev = staleMediaHostViewRef?.get()
        if (prev != null && prev !== hostView && staleMediaAlphaModified) {
            if (QsCollapsedBrightnessPolicy.unitFloatChanged(prev.alpha, 1f)) {
                prev.alpha = 1f
            }
        }
        val targetAlpha = QsCollapsedBrightnessPolicy.staleMediaAlphaForExpansion(expansion)
        if (QsCollapsedBrightnessPolicy.unitFloatChanged(hostView.alpha, targetAlpha)) {
            hostView.alpha = targetAlpha
        }
        if (prev !== hostView) {
            staleMediaHostViewRef = WeakReference(hostView)
        }
        staleMediaAlphaModified = targetAlpha < 1f
    }

    private fun restoreStaleMediaAlpha() {
        if (!staleMediaAlphaModified) return
        val hostView = staleMediaHostViewRef?.get()
        if (hostView != null && QsCollapsedBrightnessPolicy.unitFloatChanged(hostView.alpha, 1f)) {
            hostView.alpha = 1f
        }
        staleMediaHostViewRef = null
        staleMediaAlphaModified = false
    }

    private fun applyCurtainClip(
        qsPanel: View,
        tileLayout: View?,
        qsFooter: View?,
        sliderTop: Int,
        sliderHeight: Int,
        sliderTranslationY: Float,
        expansion: Float,
    ) {
        val expandedSliderTop = sliderTop.toFloat()
        if (expandedSliderTop <= 0f || expansion >= 1f) {
            clearCurtainClip(tileLayout, qsFooter)
            return
        }
        val sliderCurrentTop = expandedSliderTop + sliderTranslationY
        val clipLine = QsCollapsedBrightnessPolicy.curtainClipLinePx(
            sliderTopPx = sliderCurrentTop,
            sliderHeightPx = sliderHeight,
            expansion = expansion,
        )
        val slack = cachedCellPaddingPx.coerceIn(16, 48)

        if (tileLayout != null && tileLayout.parent === qsPanel) {
            val clipBottom = QsCollapsedBrightnessPolicy.clipBottomAboveSliderPx(
                sliderTopPx = clipLine,
                viewTopPx = tileLayout.top,
                viewBottomPx = tileLayout.bottom,
                expansion = expansion,
            )
            if (clipBottom == QsCollapsedBrightnessPolicy.NO_CLIP) {
                clearTileClip(tileLayout)
            } else {
                val width = tileLayout.width
                val sameRef = clippedTileLayoutRef?.get() === tileLayout
                if (!sameRef || lastTileClipBottom != clipBottom || lastTileClipWidth != width) {
                    tileClipRect.set(-slack, -slack, width + slack, clipBottom)
                    tileLayout.clipBounds = tileClipRect
                    if (!sameRef) clippedTileLayoutRef = WeakReference(tileLayout)
                    lastTileClipBottom = clipBottom
                    lastTileClipWidth = width
                }
            }
        }

        if (qsFooter != null && qsFooter.parent === qsPanel) {
            val clipBottom = QsCollapsedBrightnessPolicy.clipBottomAboveSliderPx(
                sliderTopPx = clipLine,
                viewTopPx = qsFooter.top,
                viewBottomPx = qsFooter.bottom,
                expansion = expansion,
            )
            if (clipBottom == QsCollapsedBrightnessPolicy.NO_CLIP) {
                clearFooterClip(qsFooter)
            } else {
                val width = qsFooter.width
                val sameRef = clippedFooterRef?.get() === qsFooter
                if (!sameRef || lastFooterClipBottom != clipBottom || lastFooterClipWidth != width) {
                    footerClipRect.set(-slack, -slack, width + slack, clipBottom)
                    qsFooter.clipBounds = footerClipRect
                    if (!sameRef) clippedFooterRef = WeakReference(qsFooter)
                    lastFooterClipBottom = clipBottom
                    lastFooterClipWidth = width
                }
            }
        }
    }

    private class NoPaddingInsetDrawable(
        drawable: GradientDrawable,
        insetLeft: Int,
        insetTop: Int,
        insetRight: Int,
        insetBottom: Int,
    ) : InsetDrawable(drawable, insetLeft, insetTop, insetRight, insetBottom) {
        private var currentAlpha = 255

        override fun getPadding(padding: Rect): Boolean = false

        override fun setAlpha(alpha: Int) {
            currentAlpha = alpha
            super.setAlpha(alpha)
        }

        override fun draw(canvas: Canvas) {
            if (currentAlpha <= 0) return
            super.draw(canvas)
        }
    }

    private fun applySliderBackdrop(brightnessView: View, sliderHeightPx: Int, visible: Boolean) {
        if (sliderHeightPx <= 0) return
        val padLeft = brightnessView.paddingLeft
        val padRight = brightnessView.paddingRight
        val color = cachedShadeBgColor
        val targetAlpha = if (visible) 255 else 0

        var drawable = backdropDrawable
        if (drawable == null ||
            backdropColor != color ||
            backdropPadLeft != padLeft ||
            backdropPadRight != padRight ||
            backdropHeight != sliderHeightPx
        ) {
            val inset = BACKDROP_ANTI_HALO_INSET_PX
            val innerHeight = (sliderHeightPx - inset * 2).coerceAtLeast(0)
            val pill = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = innerHeight * 0.5f
                setColor(color)
            }
            drawable = NoPaddingInsetDrawable(
                drawable = pill,
                insetLeft = padLeft + inset,
                insetTop = inset,
                insetRight = padRight + inset,
                insetBottom = inset,
            )
            drawable.alpha = targetAlpha
            backdropDrawable = drawable
            backdropColor = color
            backdropPadLeft = padLeft
            backdropPadRight = padRight
            backdropHeight = sliderHeightPx
            backdropAlpha = targetAlpha
        } else if (backdropAlpha != targetAlpha) {
            drawable.alpha = targetAlpha
            backdropAlpha = targetAlpha
        }
        if (!backdropApplied || backdropBrightnessRef?.get() !== brightnessView || brightnessView.background !== drawable) {
            brightnessView.background = drawable
            if (backdropBrightnessRef?.get() !== brightnessView) {
                backdropBrightnessRef = WeakReference(brightnessView)
            }
            backdropApplied = true
        }
    }

    private fun clearSliderBackdrop(brightnessView: View?) {
        if (!backdropApplied) return
        val target = brightnessView ?: backdropBrightnessRef?.get()
        if (target != null && target.background === backdropDrawable) {
            target.background = null
        }
        backdropBrightnessRef = null
        backdropAlpha = -1
        backdropApplied = false
    }

    private fun clearCurtainClip(tileLayout: View?, qsFooter: View?) {
        clearTileClip(tileLayout)
        clearFooterClip(qsFooter)
    }

    private fun clearTileClip(tileLayout: View?) {
        val target = tileLayout ?: clippedTileLayoutRef?.get()
        if (target != null && (clippedTileLayoutRef?.get() === target || lastTileClipBottom != Int.MIN_VALUE)) {
            target.clipBounds = null
        }
        clippedTileLayoutRef = null
        lastTileClipBottom = Int.MIN_VALUE
        lastTileClipWidth = -1
    }

    private fun clearFooterClip(qsFooter: View?) {
        val target = qsFooter ?: clippedFooterRef?.get()
        if (target != null && (clippedFooterRef?.get() === target || lastFooterClipBottom != Int.MIN_VALUE)) {
            target.clipBounds = null
        }
        clippedFooterRef = null
        lastFooterClipBottom = Int.MIN_VALUE
        lastFooterClipWidth = -1
    }

    private fun applyLiveToggle(enabled: Boolean) {
        val quickQsPanel = quickQsPanelRef?.get()
        val refreshShadeHeights = Runnable {
            try {
                qsImplRef?.get()?.let { qsImpl ->
                    fieldQsImplContainer.get(qsImpl)?.let { container ->
                        methodQsContainerUpdateExpansion.invoke(container)
                    }
                    fieldQsImplPanelView?.get(qsImpl)?.let { listener ->
                        methodHeightListenerOnChanged?.invoke(listener)
                    }
                }
                qscImplRef?.get()?.let { qsc ->
                    methodQscUpdateHeights?.invoke(qsc)
                    methodQscUpdateExpansion?.invoke(qsc)
                }
            } catch (error: Throwable) {
                Hooks.unavailable(FEATURE, "liveRefresh", error)
            }
        }
        if (quickQsPanel != null) {
            val paddingBefore = quickQsPanel.paddingTop
            syncQuickQsPaddingAndSlider(enabled)
            val paddingChanged = quickQsPanel.paddingTop != paddingBefore
            if (paddingChanged && quickQsPanel.isAttachedToWindow) {
                quickQsPanel.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                    override fun onLayoutChange(
                        v: View,
                        left: Int,
                        top: Int,
                        right: Int,
                        bottom: Int,
                        oldLeft: Int,
                        oldTop: Int,
                        oldRight: Int,
                        oldBottom: Int,
                    ) {
                        v.removeOnLayoutChangeListener(this)
                        v.post(refreshShadeHeights)
                    }
                })
                quickQsPanel.requestLayout()
            } else {
                quickQsPanel.requestLayout()
                quickQsPanel.post(refreshShadeHeights)
            }
        } else {
            syncQuickQsPaddingAndSlider(enabled)
            refreshShadeHeights.run()
        }
    }

    private fun syncQuickQsPaddingAndSlider(enabled: Boolean) {
        try {
            quickQsPanelRef?.get()?.let { quickQsPanel ->
                methodQuickQsPanelUpdatePadding.invoke(quickQsPanel)
            }
            val qsImpl = qsImplRef?.get() ?: return
            val panel = qsPanelRef?.get() ?: return
            val brightnessView = fieldQsPanelBrightnessView.get(panel) as? View ?: return
            val expansion = fieldQsImplLastExpansion.getFloat(qsImpl)
            val customizing = methodQsImplIsCustomizing.invoke(qsImpl) as? Boolean ?: false

            val scrollView = fieldQsImplScrollView.get(qsImpl) as? View
            val qsFooter = (if (scrollView != null && idQsFooter != 0) scrollView.findViewById<View>(idQsFooter) else null)
                ?: qsFooterRef?.get()

            if (enabled) {
                invalidateFrameStateCache()
                val control = shouldControlForState(panel, brightnessView, customizing, true, qsImpl)
                applyResolvedSliderState(
                    qsPanel = panel,
                    brightnessView = brightnessView,
                    expansion = expansion,
                    control = control,
                    qsFooter = qsFooter,
                    qsImpl = qsImpl,
                )
            } else {
                if (QsCollapsedBrightnessPolicy.floatChanged(brightnessView.translationY, 0f)) {
                    brightnessView.translationY = 0f
                }
                lastValidCollapsedY = 0f
                invalidateFrameStateCache()
                clearSliderBackdrop(brightnessView)
                clearCurtainClip(fieldQsPanelTileLayout.get(panel) as? View, qsFooter)
                restoreStaleMediaAlpha()
                sliderAdjusted = false
                // Re-run Nothing's stock expansion animation pass to cleanly restore stock visibility/alpha/scale.
                val qsImplEx = fieldQsImplEx.get(qsImpl)
                if (qsImplEx != null) {
                    methodQsImplExOnExpansionAnim.invoke(
                        qsImplEx,
                        expansion,
                        false,
                        qsFooter,
                        brightnessView,
                        customizing,
                    )
                }
            }
        } catch (error: Throwable) {
            Hooks.unavailable(FEATURE, "syncState", error)
        }
    }

    private fun resolveStaticInt(type: Class<*>, fieldName: String): Int =
        runCatching { type.getField(fieldName).getInt(null) }.getOrDefault(0)

    private fun resolveField(type: Class<*>, fieldName: String): Field? {
        var current: Class<*>? = type
        while (current != null) {
            val found = runCatching { current.getDeclaredField(fieldName) }.getOrNull()
            if (found != null) {
                found.isAccessible = true
                return found
            }
            current = current.superclass
        }
        Hooks.log("$FEATURE: missing field ${type.simpleName}.$fieldName")
        return null
    }
}
