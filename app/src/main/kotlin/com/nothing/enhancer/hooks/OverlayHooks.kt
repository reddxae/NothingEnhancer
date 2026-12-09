package com.nothing.enhancer.hooks

import android.content.res.ColorStateList
import android.graphics.drawable.Drawable
import android.os.Handler
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.nothing.enhancer.MainHook
import java.util.WeakHashMap

class OverlayHooks : HookModule {
    companion object {
        private const val NT_CLIPBOARD_VIEW = "com.nothing.systemui.clipboardoverlay.NTClipboardOverlayView"
        private const val AOSP_CLIPBOARD_VIEW = "com.android.systemui.clipboardoverlay.ClipboardOverlayView"
        private const val SCREENSHOT_VIEW_MODEL = "com.android.systemui.screenshot.ui.viewmodel.ScreenshotViewModel"
        private const val TIMEOUT_HANDLER = "com.android.systemui.screenshot.TimeoutHandler"
        private const val MESSAGE_CORNER_TIMEOUT = 2
    }

    private data class StockClipboardState(
        val hiddenWidth: Int,
        val hiddenHeight: Int,
        val hiddenPadLeft: Int,
        val hiddenPadTop: Int,
        val hiddenPadRight: Int,
        val hiddenPadBottom: Int,
        val hiddenBackground: Drawable?,
        val hiddenTextColors: ColorStateList?,
        val actionsContainerMinHeight: Int,
        val actionsContainerFillViewport: Boolean,
        val actionsLinearMinHeight: Int,
        val actionsLinearGravity: Int,
        val borderTopToTop: Int?,
    )

    private val stockStates = WeakHashMap<View, StockClipboardState>()

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        installClipboardPreviewFix(scope, prefs)
        installAccessibilityDismissSuppression(scope, prefs)
    }

    private fun installClipboardPreviewFix(scope: HookScope, prefs: Prefs) {
        val ntViewClass = Reflect.findClassIfExists(NT_CLIPBOARD_VIEW, scope.classLoader) ?: return

        runCatching { Reflect.method(ntViewClass, "onFinishInflate") }.getOrNull()?.let { onFinishInflate ->
            Hooks.hook(onFinishInflate, intercept(after = after@{ call ->
                if (call.hasThrowable()) return@after
                val view = call.thisObject as? ViewGroup ?: return@after
                syncSensitivePreviewLayout(view, prefs.getBoolean(SettingKeys.CLIPBOARD_FIX_SENSITIVE_PREVIEW, false))
            }))
        }

        val showTextPreview = ntViewClass.declaredMethods.firstOrNull {
            it.name == "showTextPreview" && it.parameterCount == 2
        }
        if (showTextPreview != null) {
            Hooks.hook(showTextPreview, intercept(before = before@{ call ->
                val view = call.thisObject as? ViewGroup ?: return@before
                syncSensitivePreviewLayout(view, prefs.getBoolean(SettingKeys.CLIPBOARD_FIX_SENSITIVE_PREVIEW, false))
            }))
        }

        runCatching { Reflect.method(ntViewClass, "showDefaultTextPreview") }.getOrNull()?.let { showDefault ->
            Hooks.hook(showDefault, intercept(before = before@{ call ->
                val view = call.thisObject as? ViewGroup ?: return@before
                syncSensitivePreviewLayout(view, prefs.getBoolean(SettingKeys.CLIPBOARD_FIX_SENSITIVE_PREVIEW, false))
            }))
        }

        val showImagePreview = ntViewClass.declaredMethods.firstOrNull {
            it.name == "showImagePreview" && it.parameterCount == 1
        }
        if (showImagePreview != null) {
            Hooks.hook(showImagePreview, intercept(before = before@{ call ->
                val view = call.thisObject as? ViewGroup ?: return@before
                syncSensitivePreviewLayout(view, prefs.getBoolean(SettingKeys.CLIPBOARD_FIX_SENSITIVE_PREVIEW, false))
            }))
        }
    }

    private fun installAccessibilityDismissSuppression(scope: HookScope, prefs: Prefs) {
        val viewModelClass = Reflect.findClassIfExists(SCREENSHOT_VIEW_MODEL, scope.classLoader)
        if (viewModelClass != null) {
            runCatching { Reflect.method(viewModelClass, "getShowDismissButton") }.getOrNull()?.let { getter ->
                Hooks.hook(getter, intercept(before = before@{ call ->
                    if (prefs.getBoolean(SettingKeys.OVERLAY_HIDE_A11Y_DISMISS, false)) {
                        call.result = false
                    }
                }))
            }
        }

        for (className in arrayOf(NT_CLIPBOARD_VIEW, AOSP_CLIPBOARD_VIEW)) {
            val viewClass = Reflect.findClassIfExists(className, scope.classLoader) ?: continue
            runCatching { Reflect.method(viewClass, "getEnterAnimation") }.getOrNull()?.let { getEnter ->
                Hooks.hook(getEnter, intercept(after = after@{ call ->
                    if (call.hasThrowable()) return@after
                    if (!prefs.getBoolean(SettingKeys.OVERLAY_HIDE_A11Y_DISMISS, false)) return@after
                    val view = call.thisObject ?: return@after
                    hideClipboardDismissButton(view)
                }))
            }
            runCatching { Reflect.method(viewClass, "onFinishInflate") }.getOrNull()?.let { onFinish ->
                Hooks.hook(onFinish, intercept(after = after@{ call ->
                    if (call.hasThrowable()) return@after
                    if (!prefs.getBoolean(SettingKeys.OVERLAY_HIDE_A11Y_DISMISS, false)) return@after
                    val view = call.thisObject ?: return@after
                    hideClipboardDismissButton(view)
                }))
            }
        }

        val timeoutClass = Reflect.findClassIfExists(TIMEOUT_HANDLER, scope.classLoader)
        if (timeoutClass != null) {
            runCatching { Reflect.method(timeoutClass, "resetTimeout") }.getOrNull()?.let { resetTimeout ->
                Hooks.hook(resetTimeout, intercept(before = before@{ call ->
                    if (!prefs.getBoolean(SettingKeys.OVERLAY_HIDE_A11Y_DISMISS, false)) return@before
                    val handler = call.thisObject as? Handler ?: return@before
                    val defaultTimeout = runCatching {
                        Reflect.getIntField(handler, "mDefaultTimeout")
                    }.getOrDefault(OverlayPolicy.DEFAULT_OVERLAY_TIMEOUT_MS)
                    val timeoutMs = OverlayPolicy.effectiveDefaultTimeoutMs(defaultTimeout)
                    runCatching {
                        Reflect.callMethod(handler, "cancelTimeout")
                        handler.sendMessageDelayed(handler.obtainMessage(MESSAGE_CORNER_TIMEOUT), timeoutMs)
                        call.result = null
                    }
                }))
            }
        }
    }

    private fun hideClipboardDismissButton(clipboardView: Any) {
        val dismissButton = runCatching {
            Reflect.getObjectField(clipboardView, "mDismissButton") as? View
        }.getOrNull() ?: return
        dismissButton.visibility = View.GONE
        dismissButton.alpha = 0f
    }

    private fun syncSensitivePreviewLayout(overlayView: ViewGroup, enabled: Boolean) {
        val hiddenPreview = runCatching {
            Reflect.getObjectField(overlayView, "mHiddenPreview") as? TextView
        }.getOrNull() ?: return
        val textPreview = runCatching {
            Reflect.getObjectField(overlayView, "mTextPreview") as? TextView
        }.getOrNull() ?: return
        val previewBorder = runCatching {
            Reflect.getObjectField(overlayView, "mPreviewBorder") as? View
        }.getOrNull()
        val clipboardPreview = runCatching {
            Reflect.getObjectField(overlayView, "mClipboardPreview") as? View
        }.getOrNull()
        val actionsLinear = runCatching {
            Reflect.getObjectField(overlayView, "mActionContainer") as? LinearLayout
        }.getOrNull()
        val actionsContainer = (actionsLinear?.parent as? View)?.takeIf { it.parent === overlayView }

        val existing = synchronized(stockStates) { stockStates[overlayView] }
        if (!enabled && existing == null) return

        val stock = existing ?: synchronized(stockStates) {
            stockStates.getOrPut(overlayView) {
                val hiddenLp = hiddenPreview.layoutParams
                val borderTopToTop = previewBorder?.layoutParams?.let { lp ->
                    runCatching { Reflect.getIntField(lp, "topToTop") }.getOrNull()
                }
                StockClipboardState(
                    hiddenWidth = hiddenLp?.width ?: ViewGroup.LayoutParams.MATCH_PARENT,
                    hiddenHeight = hiddenLp?.height ?: ViewGroup.LayoutParams.MATCH_PARENT,
                    hiddenPadLeft = hiddenPreview.paddingLeft,
                    hiddenPadTop = hiddenPreview.paddingTop,
                    hiddenPadRight = hiddenPreview.paddingRight,
                    hiddenPadBottom = hiddenPreview.paddingBottom,
                    hiddenBackground = hiddenPreview.background,
                    hiddenTextColors = hiddenPreview.textColors,
                    actionsContainerMinHeight = actionsContainer?.minimumHeight ?: 0,
                    actionsContainerFillViewport = (actionsContainer as? ScrollView)?.isFillViewport ?: false,
                    actionsLinearMinHeight = actionsLinear?.minimumHeight ?: 0,
                    actionsLinearGravity = actionsLinear?.gravity ?: Gravity.TOP,
                    borderTopToTop = borderTopToTop,
                )
            }
        }

        if (enabled) {
            applyHiddenPreviewStyle(overlayView, hiddenPreview, textPreview)
            if (clipboardPreview != null && actionsContainer != null) {
                applyPortraitContainerMinHeight(clipboardPreview, actionsContainer, actionsLinear, stock)
            }
        } else {
            restoreStockLayout(hiddenPreview, actionsContainer, actionsLinear, stock)
        }
    }

    private fun applyHiddenPreviewStyle(overlayView: ViewGroup, hiddenPreview: TextView, textPreview: TextView) {
        val lp = hiddenPreview.layoutParams
        if (lp != null && (lp.width != ViewGroup.LayoutParams.MATCH_PARENT || lp.height != ViewGroup.LayoutParams.MATCH_PARENT)) {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            lp.height = ViewGroup.LayoutParams.MATCH_PARENT
            hiddenPreview.layoutParams = lp
        }
        if (hiddenPreview.paddingLeft != textPreview.paddingLeft ||
            hiddenPreview.paddingTop != textPreview.paddingTop ||
            hiddenPreview.paddingRight != textPreview.paddingRight ||
            hiddenPreview.paddingBottom != textPreview.paddingBottom
        ) {
            hiddenPreview.setPadding(
                textPreview.paddingLeft,
                textPreview.paddingTop,
                textPreview.paddingRight,
                textPreview.paddingBottom,
            )
        }
        val themedBg = textPreview.background?.constantState?.newDrawable(overlayView.resources)?.mutate()
            ?: textPreview.background
        if (themedBg != null) {
            hiddenPreview.background = themedBg
        }
        textPreview.textColors?.let { hiddenPreview.setTextColor(it) }
    }

    private fun applyPortraitContainerMinHeight(
        clipboardPreview: View,
        actionsContainer: View,
        actionsLinear: LinearLayout?,
        stock: StockClipboardState,
    ) {
        val originalTop = stock.borderTopToTop ?: return
        val previewHeight = clipboardPreview.layoutParams?.height ?: 0
        if (!OverlayPolicy.shouldMatchActionsMinHeight(
                borderTopToTop = originalTop,
                actionsContainerId = actionsContainer.id,
                clipboardPreviewId = clipboardPreview.id,
                previewHeightPx = previewHeight,
                noId = View.NO_ID,
            )
        ) {
            return
        }
        if (actionsContainer.minimumHeight != previewHeight) {
            actionsContainer.minimumHeight = previewHeight
        }
        if (actionsContainer is ScrollView && !actionsContainer.isFillViewport) {
            actionsContainer.isFillViewport = true
        }
        if (actionsLinear != null) {
            if (actionsLinear.minimumHeight != previewHeight) {
                actionsLinear.minimumHeight = previewHeight
            }
            if (actionsLinear.gravity != Gravity.BOTTOM) {
                actionsLinear.gravity = Gravity.BOTTOM
            }
            actionsLinear.requestLayout()
        }
        actionsContainer.requestLayout()
    }

    private fun restoreStockLayout(
        hiddenPreview: TextView,
        actionsContainer: View?,
        actionsLinear: LinearLayout?,
        stock: StockClipboardState,
    ) {
        val lp = hiddenPreview.layoutParams
        if (lp != null && (lp.width != stock.hiddenWidth || lp.height != stock.hiddenHeight)) {
            lp.width = stock.hiddenWidth
            lp.height = stock.hiddenHeight
            hiddenPreview.layoutParams = lp
        }
        hiddenPreview.setPadding(
            stock.hiddenPadLeft,
            stock.hiddenPadTop,
            stock.hiddenPadRight,
            stock.hiddenPadBottom,
        )
        hiddenPreview.background = stock.hiddenBackground
        stock.hiddenTextColors?.let { hiddenPreview.setTextColor(it) }

        if (actionsContainer != null) {
            if (actionsContainer.minimumHeight != stock.actionsContainerMinHeight) {
                actionsContainer.minimumHeight = stock.actionsContainerMinHeight
            }
            if (actionsContainer is ScrollView && actionsContainer.isFillViewport != stock.actionsContainerFillViewport) {
                actionsContainer.isFillViewport = stock.actionsContainerFillViewport
            }
            actionsContainer.requestLayout()
        }
        if (actionsLinear != null) {
            if (actionsLinear.minimumHeight != stock.actionsLinearMinHeight) {
                actionsLinear.minimumHeight = stock.actionsLinearMinHeight
            }
            if (actionsLinear.gravity != stock.actionsLinearGravity) {
                actionsLinear.gravity = stock.actionsLinearGravity
            }
            actionsLinear.requestLayout()
        }
    }
}
