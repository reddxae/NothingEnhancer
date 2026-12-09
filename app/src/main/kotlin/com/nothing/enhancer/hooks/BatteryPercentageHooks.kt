package com.nothing.enhancer.hooks

import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableWrapper
import android.os.Handler
import android.os.Looper
import android.view.View
import com.nothing.enhancer.MainHook
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt

class BatteryPercentageHooks : HookModule {
    companion object {
        const val PREF_KEY = SettingKeys.ALIGN_BATTERY_PERCENTAGE
        private const val FEATURE = "BatteryPercentage"
        private const val LAYERS_CLASS = "com.android.systemui.battery.unified.BatteryLayersDrawable"
        private const val FILL_BASE_CLASS = "com.nothing.systemui.battery.unified.AbstractBatteryFillDrawable"
        private const val COLORS_CLASS = "com.android.systemui.battery.unified.BatteryColors"
        private const val TEXT_ONLY_CLASS = "com.nothing.systemui.battery.unified.NtBatteryPercentTextOnlyDrawable"
        private const val SPACE_SHARING_CLASS = "com.nothing.systemui.battery.unified.NtBatterySpaceSharingPercentTextDrawable"
        private const val PREV_DRAWING_EXTRA = "prevDrawingOwner"
        private const val DEFAULT_VIEWPORT_W = 22f
        private const val DEFAULT_VIEWPORT_H = 16f
        private const val DEFAULT_BOLT_LEFT_VIEWPORT = 14f
        private const val MAX_MASK_DIM = 512
        private const val BOLT_MEASURE_OVERSAMPLE = 2f
    }

    private class Owner(
        val parent: WeakReference<Drawable>,
        var body: BatteryPercentOptics.Box,
        var lastFillRef: WeakReference<Any>?,
        val textOnlyRef: WeakReference<Any>?,
        val spaceSharingRef: WeakReference<Any>?,
        val viewportWidth: Float,
        val viewportHeight: Float,
        @Volatile var lastNtFont: Int = 0,
        @Volatile var fontContext: WeakReference<Context>? = null,
    ) {
        // Flat layout cache fields -> zero allocations on draw() cache hit.
        var cachedFont: BatteryFontKind? = null
        var cachedCharging: Boolean = false
        var cachedText: String? = null
        var cachedFrameLeft: Int = Int.MIN_VALUE
        var cachedFrameTop: Int = Int.MIN_VALUE
        var cachedFrameRight: Int = Int.MIN_VALUE
        var cachedFrameBottom: Int = Int.MIN_VALUE
        var cachedNativeSizeBits: Int = 0
        var cachedRtl: Boolean = false
        var cachedFlipY: Boolean = false
        var cachedBoltEdgeBits: Int = 0
        var cachedPath: Path? = null

        // Flat mode-fit cache fields.
        var cachedFitFont: BatteryFontKind? = null
        var cachedFitCharging: Boolean = false
        var cachedFitThreeDigits: Boolean = false
        var cachedFitFrameWidth: Int = -1
        var cachedFitFrameHeight: Int = -1
        var cachedFitNativeSizeBits: Int = 0
        var cachedFitBoltEdgeBits: Int = 0
        var cachedFitScale: Float = 1f

        // Cached canonical vertical baseline ("08") for (font, size, letterSpacing).
        var cachedCanonicalFont: BatteryFontKind? = null
        var cachedCanonicalSizeBits: Int = 0
        var cachedCanonicalSpacingBits: Int = 0
        var cachedCanonicalCy: Float = Float.NaN

        // Flat bolt-edge measurement cache fields.
        var cachedBoltRef: WeakReference<Drawable>? = null
        var cachedBoltWidth: Int = -1
        var cachedBoltHeight: Int = -1
        var cachedBoltLevel: Int = Int.MIN_VALUE
        var cachedBoltStateHash: Int = 0
        var cachedBoltNormLeft: Float = Float.NaN

        val drawPaint = Paint()

        fun matchesLayout(
            font: BatteryFontKind,
            charging: Boolean,
            text: String,
            frameBounds: Rect,
            nativeSizeBits: Int,
            rtl: Boolean,
            flipY: Boolean,
            boltEdgeBits: Int,
        ): Boolean =
            cachedPath != null &&
                cachedFont == font &&
                cachedCharging == charging &&
                cachedFrameLeft == frameBounds.left &&
                cachedFrameTop == frameBounds.top &&
                cachedFrameRight == frameBounds.right &&
                cachedFrameBottom == frameBounds.bottom &&
                cachedNativeSizeBits == nativeSizeBits &&
                cachedRtl == rtl &&
                cachedFlipY == flipY &&
                cachedBoltEdgeBits == boltEdgeBits &&
                cachedText == text

        fun storeLayout(
            font: BatteryFontKind,
            charging: Boolean,
            text: String,
            frameBounds: Rect,
            nativeSizeBits: Int,
            rtl: Boolean,
            flipY: Boolean,
            boltEdgeBits: Int,
            path: Path,
        ) {
            cachedFont = font
            cachedCharging = charging
            cachedText = text
            cachedFrameLeft = frameBounds.left
            cachedFrameTop = frameBounds.top
            cachedFrameRight = frameBounds.right
            cachedFrameBottom = frameBounds.bottom
            cachedNativeSizeBits = nativeSizeBits
            cachedRtl = rtl
            cachedFlipY = flipY
            cachedBoltEdgeBits = boltEdgeBits
            cachedPath = path
        }

        fun matchesFit(
            font: BatteryFontKind,
            charging: Boolean,
            threeDigits: Boolean,
            frameWidth: Int,
            frameHeight: Int,
            nativeSizeBits: Int,
            boltEdgeBits: Int,
        ): Boolean =
            cachedFitFont == font &&
                cachedFitCharging == charging &&
                cachedFitThreeDigits == threeDigits &&
                cachedFitFrameWidth == frameWidth &&
                cachedFitFrameHeight == frameHeight &&
                cachedFitNativeSizeBits == nativeSizeBits &&
                cachedFitBoltEdgeBits == boltEdgeBits

        fun storeFit(
            font: BatteryFontKind,
            charging: Boolean,
            threeDigits: Boolean,
            frameWidth: Int,
            frameHeight: Int,
            nativeSizeBits: Int,
            boltEdgeBits: Int,
            scale: Float,
        ) {
            cachedFitFont = font
            cachedFitCharging = charging
            cachedFitThreeDigits = threeDigits
            cachedFitFrameWidth = frameWidth
            cachedFitFrameHeight = frameHeight
            cachedFitNativeSizeBits = nativeSizeBits
            cachedFitBoltEdgeBits = boltEdgeBits
            cachedFitScale = scale
        }

        fun clearCaches() {
            cachedPath = null
            cachedFont = null
            cachedText = null
            cachedFitFont = null
            cachedCanonicalFont = null
            cachedCanonicalCy = Float.NaN
            cachedBoltRef = null
            cachedBoltWidth = -1
            cachedBoltNormLeft = Float.NaN
        }
    }

    // Resolved once at install() — zero string reflection and zero synchronized Reflect lookups in draw().
    private lateinit var fieldLayersFill: Field
    private lateinit var fieldLayersFrame: Field
    private var fieldLayersTextOnly: Field? = null
    private var fieldLayersSpaceSharing: Field? = null
    private var fieldLayersContext: Field? = null
    private var fieldLayersAttribution: Field? = null
    private var fieldLayersColors: Field? = null
    private lateinit var fieldTextOnlyPercentText: Field
    private lateinit var fieldTextOnlyTextPaint: Field
    private lateinit var fieldSpaceSharingPercentText: Field
    private lateinit var fieldSpaceSharingTextPaint: Field
    private var fieldConfigNtFont: Field? = null

    private var methodFillGetFramePath: Method? = null
    private var methodFillGetFillColor: Method? = null
    private var methodColorsGetActiveFill: Method? = null
    private var methodTypefaceGetTypeface: Method? = null
    private var methodTypefaceGetFamilyName: Method? = null
    private var methodSysPropGetInt: Method? = null

    private val drawingOwner = ThreadLocal<Owner?>()
    private val owners = WeakHashMap<Drawable, Owner>()
    private val typefaces = ConcurrentHashMap<BatteryFontKind, Typeface>()
    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var prefEnabled = false

    override fun install(scope: HookScope, prefs: Prefs) {
        if (scope.packageName != MainHook.PKG_SYSTEMUI) return
        val loader = scope.classLoader
        val layersClass = Reflect.findClassIfExists(LAYERS_CLASS, loader) ?: return
        val textOnlyClass = Reflect.findClassIfExists(TEXT_ONLY_CLASS, loader) ?: return
        val spaceSharingClass = Reflect.findClassIfExists(SPACE_SHARING_CLASS, loader) ?: return

        fieldLayersFill = resolveField(layersClass, "fill") ?: return
        fieldLayersFrame = resolveField(layersClass, "frame") ?: return
        fieldLayersTextOnly = resolveField(layersClass, "textOnly")
        fieldLayersSpaceSharing = resolveField(layersClass, "spaceSharingText")
        fieldLayersContext = resolveField(layersClass, "context")
        fieldLayersAttribution = resolveField(layersClass, "attribution")
        fieldLayersColors = resolveField(layersClass, "colors")
        fieldTextOnlyPercentText = resolveField(textOnlyClass, "percentText") ?: return
        fieldTextOnlyTextPaint = resolveField(textOnlyClass, "textPaint") ?: return
        fieldSpaceSharingPercentText = resolveField(spaceSharingClass, "percentText") ?: return
        fieldSpaceSharingTextPaint = resolveField(spaceSharingClass, "textPaint") ?: return
        fieldConfigNtFont = resolveField(Configuration::class.java, "ntFont")

        Reflect.findClassIfExists(FILL_BASE_CLASS, loader)?.let { fillBase ->
            methodFillGetFramePath = runCatching { Reflect.method(fillBase, "getFramePath") }.getOrNull()
            methodFillGetFillColor = runCatching { Reflect.method(fillBase, "getFillColor") }.getOrNull()
        }
        Reflect.findClassIfExists(COLORS_CLASS, loader)?.let { colorsClass ->
            methodColorsGetActiveFill = runCatching { Reflect.method(colorsClass, "getActiveFill") }.getOrNull()
        }
        methodTypefaceGetTypeface = runCatching {
            Reflect.method(Typeface::class.java, "getTypeface", Int::class.javaPrimitiveType!!, String::class.java)
        }.getOrNull()
        methodTypefaceGetFamilyName = runCatching {
            Reflect.method(Typeface::class.java, "getSystemFontFamilyName")
        }.getOrNull()
        methodSysPropGetInt = runCatching {
            val propsClass = Reflect.findClass("android.os.SystemProperties", null)
            Reflect.method(propsClass, "getInt", String::class.java, Int::class.javaPrimitiveType!!)
        }.getOrNull()

        // Register listener before reading initial value so async RemotePreferenceProvider loads never race.
        prefs.addListener {
            prefEnabled = prefs.getBoolean(PREF_KEY, false)
            mainHandler.post {
                val snapshot = synchronized(owners) { owners.entries.map { it.key to it.value } }
                for ((parent, owner) in snapshot) {
                    owner.clearCaches()
                    parent.invalidateSelf()
                }
            }
        }
        prefEnabled = prefs.getBoolean(PREF_KEY, false)

        Hooks.constructors(layersClass, intercept(after = { call ->
            if (!call.hasThrowable()) {
                prefEnabled = prefs.getBoolean(PREF_KEY, false)
                (call.thisObject as? Drawable)?.let { captureOwner(it, layersClass) }
            }
        }))

        Hooks.methodsIfPresent(layersClass, "updateFontType", intercept(after = { call ->
            if (!call.hasThrowable()) {
                prefEnabled = prefs.getBoolean(PREF_KEY, false)
                val parent = call.thisObject as? Drawable ?: return@intercept
                val context = call.args.firstOrNull() as? Context
                onFontUpdated(parent, context)
            }
        }))

        // Fast-path bypass when OFF: zero HookCall / HashMap / ThreadLocal allocations.
        Hooks.method(layersClass, "draw", Canvas::class.java, intercept(
            accepts = { prefEnabled },
            before = { call ->
                val parent = call.thisObject as? Drawable ?: return@intercept
                val prev = drawingOwner.get()
                if (prev != null) call.setObjectExtra(PREV_DRAWING_EXTRA, prev)
                val owner = synchronized(owners) { owners[parent] }
                if (owner != null) {
                    drawingOwner.set(owner)
                } else if (prev != null) {
                    drawingOwner.remove()
                }
            },
            after = { call ->
                val prev = call.getObjectExtra(PREV_DRAWING_EXTRA) as? Owner
                if (prev == null) drawingOwner.remove() else drawingOwner.set(prev)
            },
        ))

        val hasActiveDraw: (Any?) -> Boolean = { drawingOwner.get() != null }
        Hooks.method(textOnlyClass, "draw", Canvas::class.java, intercept(accepts = hasActiveDraw, before = { call ->
            drawAligned(call, charging = false)
        }))

        Hooks.method(spaceSharingClass, "draw", Canvas::class.java, intercept(accepts = hasActiveDraw, before = { call ->
            drawAligned(call, charging = true)
        }))
    }

    private fun captureOwner(parent: Drawable, layersClass: Class<*>) {
        try {
            val fill = fieldLayersFill.get(parent) ?: return
            val framePath = readFramePath(fill) ?: return
            val body = BatteryPercentOptics.bodyBounds(framePath.approximate(0.05f)) ?: return
            val (vw, vh) = readViewport(layersClass)
            if (body.left < -0.5f || body.top < -0.5f || body.right > vw + 0.5f || body.bottom > vh + 0.5f) return

            val context = fieldLayersContext?.get(parent) as? Context
            val textOnly = fieldLayersTextOnly?.get(parent)
            val spaceSharing = fieldLayersSpaceSharing?.get(parent)
            val owner = Owner(
                parent = WeakReference(parent),
                body = body,
                lastFillRef = WeakReference(fill),
                textOnlyRef = textOnly?.let(::WeakReference),
                spaceSharingRef = spaceSharing?.let(::WeakReference),
                viewportWidth = vw,
                viewportHeight = vh,
                lastNtFont = readNtFont(context) ?: 0,
            )
            synchronized(owners) { owners[parent] = owner }
        } catch (error: Throwable) {
            Hooks.unavailable(FEATURE, "captureOwner", error)
        }
    }

    private fun readFramePath(fill: Any): Path? {
        val cached = methodFillGetFramePath
        if (cached != null && cached.declaringClass.isInstance(fill)) {
            return runCatching { cached.invoke(fill) as? Path }.getOrNull()
        }
        return runCatching { Reflect.callMethod(fill, "getFramePath") as? Path }.getOrNull()
    }

    private fun refreshBodyIfFillChanged(parent: Drawable, owner: Owner) {
        val fill = fieldLayersFill.get(parent) ?: return
        if (owner.lastFillRef?.get() === fill) return
        val framePath = readFramePath(fill) ?: return
        val updated = BatteryPercentOptics.bodyBounds(framePath.approximate(0.05f)) ?: return
        if (updated.left >= -0.5f && updated.top >= -0.5f &&
            updated.right <= owner.viewportWidth + 0.5f && updated.bottom <= owner.viewportHeight + 0.5f) {
            owner.body = updated
            owner.lastFillRef = WeakReference(fill)
            owner.clearCaches()
        }
    }

    private fun readViewport(layersClass: Class<*>): Pair<Float, Float> {
        return try {
            val companion = Reflect.getStaticObjectField(layersClass, "Companion")
            val metrics = if (companion != null) Reflect.callMethod(companion, "getMetrics") else null
            val vw = (metrics?.let { Reflect.callMethod(it, "getViewportWidth") } as? Float) ?: DEFAULT_VIEWPORT_W
            val vh = (metrics?.let { Reflect.callMethod(it, "getViewportHeight") } as? Float) ?: DEFAULT_VIEWPORT_H
            if (vw.isFinite() && vw > 0f && vh.isFinite() && vh > 0f) vw to vh
            else DEFAULT_VIEWPORT_W to DEFAULT_VIEWPORT_H
        } catch (_: Throwable) {
            DEFAULT_VIEWPORT_W to DEFAULT_VIEWPORT_H
        }
    }

    private fun onFontUpdated(parent: Drawable, context: Context?) {
        val owner = synchronized(owners) { owners[parent] } ?: return
        val ntFont = readNtFont(context)
        if (context != null) owner.fontContext = WeakReference(context)
        if (ntFont != null) owner.lastNtFont = ntFont
        owner.clearCaches()
    }

    private fun drawAligned(call: HookCall, charging: Boolean) {
        val child = call.thisObject ?: return
        val owner = drawingOwner.get() ?: return
        val expectedChild = if (charging) owner.spaceSharingRef?.get() else owner.textOnlyRef?.get()
        if (expectedChild != null && expectedChild !== child) return
        val parent = owner.parent.get() ?: return
        val canvas = call.args.firstOrNull() as? Canvas ?: return

        try {
            val textField = if (charging) fieldSpaceSharingPercentText else fieldTextOnlyPercentText
            val paintField = if (charging) fieldSpaceSharingTextPaint else fieldTextOnlyTextPaint
            val text = textField.get(child) as? String ?: return
            if (text.isEmpty() || text.length > 4) return
            val nativePaint = paintField.get(child) as? Paint ?: return
            val nativeSize = nativePaint.textSize
            if (!nativeSize.isFinite() || nativeSize <= 0f) return

            val frame = fieldLayersFrame.get(parent) as? Drawable ?: return
            val frameBounds = frame.bounds
            val frameW = frameBounds.width()
            val frameH = frameBounds.height()
            if (frameW <= 0 || frameH <= 0) return

            refreshBodyIfFillChanged(parent, owner)

            val preset = resolvePreset(parent, nativePaint, owner)
            val rtl = parent.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val flipY = rtl && isActiveFill(parent)
            val parentBounds = parent.bounds
            val canvasW = parentBounds.width().toFloat()
            val canvasH = parentBounds.height().toFloat()
            if (canvasW <= 0f || canvasH <= 0f) return

            val boltInnerEdge: Float
            val boltEdgeBits: Int
            if (charging) {
                val boltLeftLtr = measureBoltLeftEdge(owner, parent, frameBounds)
                boltInnerEdge = if (rtl) canvasW - boltLeftLtr else boltLeftLtr
                boltEdgeBits = boltInnerEdge.toBits()
            } else {
                boltInnerEdge = Float.NaN
                boltEdgeBits = 0
            }

            val nativeSizeBits = nativeSize.toBits()
            val path = if (owner.matchesLayout(
                    font = preset.kind,
                    charging = charging,
                    text = text,
                    frameBounds = frameBounds,
                    nativeSizeBits = nativeSizeBits,
                    rtl = rtl,
                    flipY = flipY,
                    boltEdgeBits = boltEdgeBits,
                )
            ) {
                owner.cachedPath!!
            } else {
                val sx = frameW.toFloat() / owner.viewportWidth
                val sy = frameH.toFloat() / owner.viewportHeight
                val rawBody = BatteryPercentOptics.Box(
                    left = frameBounds.left + owner.body.left * sx,
                    top = frameBounds.top + owner.body.top * sy,
                    right = frameBounds.left + owner.body.right * sx,
                    bottom = frameBounds.top + owner.body.bottom * sy,
                )
                if (!rawBody.valid) return
                val body = if (rtl) {
                    BatteryPercentOptics.mirrorBox(rawBody, canvasW, canvasH, mirrorX = true, mirrorY = flipY)
                } else {
                    rawBody
                }
                val zone = if (charging) {
                    BatteryPercentOptics.targetZone(body, charging = true, boltInnerEdge, rtl) ?: return
                } else {
                    body
                }
                val built = buildAlignedPath(
                    owner = owner,
                    preset = preset,
                    nativePaint = nativePaint,
                    text = text,
                    nativeSize = nativeSize,
                    charging = charging,
                    rtl = rtl,
                    zone = zone,
                    bodyWidth = body.width,
                    frameBounds = frameBounds,
                    boltEdgeBits = boltEdgeBits,
                ) ?: return
                owner.storeLayout(
                    font = preset.kind,
                    charging = charging,
                    text = text,
                    frameBounds = frameBounds,
                    nativeSizeBits = nativeSizeBits,
                    rtl = rtl,
                    flipY = flipY,
                    boltEdgeBits = boltEdgeBits,
                    path = built,
                )
                built
            }

            val drawPaint = owner.drawPaint
            drawPaint.set(nativePaint)
            drawPaint.isAntiAlias = true
            drawPaint.style = Paint.Style.FILL
            canvas.drawPath(path, drawPaint)
            call.result = null
        } catch (error: Throwable) {
            Hooks.unavailable(FEATURE, "drawAligned", error)
        }
    }

    private fun buildAlignedPath(
        owner: Owner,
        preset: BatteryPercentPreset,
        nativePaint: Paint,
        text: String,
        nativeSize: Float,
        charging: Boolean,
        rtl: Boolean,
        zone: BatteryPercentOptics.Box,
        bodyWidth: Float,
        frameBounds: Rect,
        boltEdgeBits: Int,
    ): Path? {
        val threeDigits = text.length >= 3
        val typeface = resolveTypeface(preset, nativePaint.typeface)
        val fitScale = resolveModeFitScale(
            owner = owner,
            preset = preset,
            nativePaint = nativePaint,
            typeface = typeface,
            text = text,
            nativeSize = nativeSize,
            charging = charging,
            threeDigits = threeDigits,
            zone = zone,
            bodyWidth = bodyWidth,
            frameBounds = frameBounds,
            boltEdgeBits = boltEdgeBits,
        )
        if (fitScale <= 0f) return null

        val targetSize = preset.textSize(nativeSize, threeDigits, charging) * fitScale
        val letterSpacing = preset.letterSpacing(threeDigits, charging)
        val measurePaint = configuredPaint(nativePaint, typeface, targetSize, letterSpacing, preset.fontFeatures)

        val path = Path()
        measurePaint.getTextPath(text, 0, text.length, 0f, 0f, path)
        var bounds = pathBounds(path) ?: return null

        val currentFit = BatteryPercentOptics.fitScale(
            bounds.width, bounds.height, zone, bodyWidth, charging
        )
        val finalPaint: Paint
        val finalSize: Float
        if (currentFit > 0f && currentFit < 0.999f) {
            finalSize = targetSize * currentFit
            finalPaint = configuredPaint(nativePaint, typeface, finalSize, letterSpacing, preset.fontFeatures)
            path.reset()
            finalPaint.getTextPath(text, 0, text.length, 0f, 0f, path)
            bounds = pathBounds(path) ?: return null
        } else {
            finalSize = targetSize
            finalPaint = measurePaint
        }

        val canonicalCy = resolveCanonicalCenterY(owner, preset.kind, finalPaint, finalSize, letterSpacing)
        val opticalOffsetX = BatteryPercentOptics.opticalOffsetX(
            text = text,
            profile = preset.optics(charging),
            textSize = finalSize,
            bodyWidth = bodyWidth,
            rtl = rtl,
        )
        val placement = BatteryPercentOptics.place(
            bounds = bounds,
            zone = zone,
            canonicalCenterY = canonicalCy,
            opticalOffsetX = opticalOffsetX,
            bodyWidth = bodyWidth,
            charging = charging,
        ) ?: return null
        path.offset(placement.x, placement.y)
        return path
    }

    // Shared vertical baseline across 0..9 using symmetric figures, cached per (font, size, letterSpacing).
    private fun resolveCanonicalCenterY(
        owner: Owner,
        font: BatteryFontKind,
        paint: Paint,
        textSize: Float,
        letterSpacing: Float,
    ): Float? {
        val sizeBits = textSize.toBits()
        val spacingBits = letterSpacing.toBits()
        if (owner.cachedCanonicalFont == font &&
            owner.cachedCanonicalSizeBits == sizeBits &&
            owner.cachedCanonicalSpacingBits == spacingBits &&
            owner.cachedCanonicalCy.isFinite()
        ) {
            return owner.cachedCanonicalCy
        }
        val refPath = Path()
        paint.getTextPath("08", 0, 2, 0f, 0f, refPath)
        val rect = RectF()
        refPath.computeBounds(rect, true)
        if (rect.isEmpty || !rect.top.isFinite() || !rect.bottom.isFinite()) return null
        val cy = (rect.top + rect.bottom) * 0.5f
        if (!cy.isFinite()) return null
        owner.cachedCanonicalFont = font
        owner.cachedCanonicalSizeBits = sizeBits
        owner.cachedCanonicalSpacingBits = spacingBits
        owner.cachedCanonicalCy = cy
        return cy
    }

    private fun resolveModeFitScale(
        owner: Owner,
        preset: BatteryPercentPreset,
        nativePaint: Paint,
        typeface: Typeface?,
        text: String,
        nativeSize: Float,
        charging: Boolean,
        threeDigits: Boolean,
        zone: BatteryPercentOptics.Box,
        bodyWidth: Float,
        frameBounds: Rect,
        boltEdgeBits: Int,
    ): Float {
        val frameW = frameBounds.width()
        val frameH = frameBounds.height()
        val nativeSizeBits = nativeSize.toBits()
        if (owner.matchesFit(preset.kind, charging, threeDigits, frameW, frameH, nativeSizeBits, boltEdgeBits)) {
            return owner.cachedFitScale
        }

        val baseSize = preset.textSize(nativeSize, threeDigits, charging)
        val letterSpacing = preset.letterSpacing(threeDigits, charging)
        val probePaint = configuredPaint(nativePaint, typeface, baseSize, letterSpacing, preset.fontFeatures)
        val samples = if (threeDigits) arrayOf("100", text) else arrayOf("00", "04", "22", "44", "46", "66", "88", "99")
        val probePath = Path()
        val rect = RectF()
        var maxW = 0f
        var maxH = 0f
        for (sample in samples) {
            probePath.reset()
            probePaint.getTextPath(sample, 0, sample.length, 0f, 0f, probePath)
            probePath.computeBounds(rect, true)
            if (rect.isEmpty || !rect.left.isFinite() || !rect.top.isFinite() ||
                !rect.right.isFinite() || !rect.bottom.isFinite()) continue
            val w = rect.width()
            val h = rect.height()
            if (w > maxW) maxW = w
            if (h > maxH) maxH = h
        }
        val scale = if (maxW > 0f && maxH > 0f) {
            BatteryPercentOptics.fitScale(maxW, maxH, zone, bodyWidth, charging)
        } else {
            1f
        }
        owner.storeFit(preset.kind, charging, threeDigits, frameW, frameH, nativeSizeBits, boltEdgeBits, scale)
        return scale
    }

    private fun configuredPaint(
        nativePaint: Paint,
        typeface: Typeface?,
        textSize: Float,
        letterSpacing: Float,
        fontFeatures: String,
    ): Paint = Paint(nativePaint).apply {
        this.typeface = typeface
        isFakeBoldText = false
        this.textSize = textSize
        this.letterSpacing = letterSpacing
        fontFeatureSettings = fontFeatures
        textAlign = Paint.Align.LEFT
        isAntiAlias = true
        style = Paint.Style.FILL
    }

    private fun pathBounds(path: Path): BatteryPercentOptics.Box? {
        val raw = RectF()
        path.computeBounds(raw, true)
        if (raw.isEmpty) return null
        return BatteryPercentOptics.Box(raw.left, raw.top, raw.right, raw.bottom).takeIf { it.valid }
    }

    private fun measureBoltLeftEdge(owner: Owner, parent: Drawable, frameBounds: Rect): Float {
        val fallback = frameBounds.left + (DEFAULT_BOLT_LEFT_VIEWPORT / owner.viewportWidth) * frameBounds.width()
        val attribution = fieldLayersAttribution?.get(parent) as? DrawableWrapper ?: return fallback
        val child = attribution.drawable ?: return fallback
        val childBounds = child.bounds
        val w = childBounds.width()
        val h = childBounds.height()
        if (w <= 0 || h <= 0 || w > MAX_MASK_DIM || h > MAX_MASK_DIM) return fallback

        val level = child.level
        val stateHash = child.state.contentHashCode()
        val normLeft = if (owner.cachedBoltRef?.get() === child &&
            owner.cachedBoltWidth == w &&
            owner.cachedBoltHeight == h &&
            owner.cachedBoltLevel == level &&
            owner.cachedBoltStateHash == stateHash &&
            owner.cachedBoltNormLeft.isFinite()
        ) {
            owner.cachedBoltNormLeft
        } else {
            val measured = measureNormalizedBoltLeft(child, w, h) ?: return fallback
            owner.cachedBoltRef = WeakReference(child)
            owner.cachedBoltWidth = w
            owner.cachedBoltHeight = h
            owner.cachedBoltLevel = level
            owner.cachedBoltStateHash = stateHash
            owner.cachedBoltNormLeft = measured
            measured
        }

        val edge = childBounds.left + normLeft * w
        return if (edge.isFinite() && edge > frameBounds.left && edge < frameBounds.right) edge else fallback
    }

    private fun measureNormalizedBoltLeft(drawable: Drawable, width: Int, height: Int): Float? {
        val clone = drawable.constantState?.newDrawable()?.mutate() ?: return null
        val scale = minOf(
            BOLT_MEASURE_OVERSAMPLE,
            MAX_MASK_DIM.toFloat() / maxOf(width, height).toFloat(),
        ).coerceAtLeast(1f)
        val bw = (width * scale).roundToInt().coerceIn(8, MAX_MASK_DIM)
        val bh = (height * scale).roundToInt().coerceIn(8, MAX_MASK_DIM)
        clone.setBounds(0, 0, bw, bh)
        clone.state = drawable.state
        clone.level = drawable.level
        clone.layoutDirection = View.LAYOUT_DIRECTION_LTR
        clone.alpha = 255
        clone.colorFilter = null

        val bitmap = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            clone.draw(canvas)
            val pixels = IntArray(bw * bh)
            bitmap.getPixels(pixels, 0, bw, 0, 0, bw, bh)
            val visible = BatteryPercentOptics.visibleAlphaBounds(pixels, bw, bh) ?: return null
            return (visible.left / bw.toFloat()).coerceIn(0f, 1f)
        } finally {
            bitmap.recycle()
        }
    }

    private fun resolvePreset(parent: Drawable, nativePaint: Paint, owner: Owner): BatteryPercentPreset {
        val parentContext = fieldLayersContext?.get(parent) as? Context
        val liveNtFont = readNtFont(owner.fontContext?.get())
            ?: readNtFont(parentContext)
            ?: readNtFont(Hooks.application?.get())
        if (liveNtFont != null) {
            owner.lastNtFont = liveNtFont
            return BatteryPercentPreset.forNtFont(liveNtFont)
        }
        if (owner.lastNtFont != 0) {
            return BatteryPercentPreset.forNtFont(owner.lastNtFont)
        }
        val persisted = readPersistedNtFont()
        if (persisted != null) {
            return BatteryPercentPreset.forNtFont(persisted)
        }
        val family = readFamilyName(nativePaint.typeface)
        return BatteryPercentPreset.forKind(BatteryFontKind.fromFamilyName(family))
    }

    private fun resolveTypeface(preset: BatteryPercentPreset, fallback: Typeface?): Typeface? {
        typefaces[preset.kind]?.let { return it }
        val resolved = try {
            val family = methodTypefaceGetTypeface?.invoke(null, preset.kind.ntFontId, "sans-serif") as? Typeface
            if (family != null) Typeface.create(family, BatteryPercentPreset.WEIGHT, false) else null
        } catch (_: Throwable) {
            null
        }
        if (resolved != null) {
            typefaces[preset.kind] = resolved
            return resolved
        }
        return if (fallback != null) {
            runCatching { Typeface.create(fallback, BatteryPercentPreset.WEIGHT, false) }.getOrDefault(fallback)
        } else {
            null
        }
    }

    private fun readNtFont(context: Context?): Int? {
        val field = fieldConfigNtFont ?: return null
        val config = context?.resources?.configuration ?: return null
        val value = try {
            field.getInt(config)
        } catch (_: Throwable) {
            return null
        }
        return if (value == BatteryFontKind.ROBOTO.ntFontId || value == BatteryFontKind.INTER.ntFontId) value else null
    }

    private fun readPersistedNtFont(): Int? {
        val method = methodSysPropGetInt ?: return null
        val value = runCatching { method.invoke(null, "persist.sys.ntfont", 0) as? Int }.getOrNull() ?: 0
        return if (value == BatteryFontKind.ROBOTO.ntFontId || value == BatteryFontKind.INTER.ntFontId) value else null
    }

    private fun readFamilyName(typeface: Typeface?): String? {
        if (typeface == null) return null
        val method = methodTypefaceGetFamilyName ?: return null
        return runCatching { method.invoke(typeface) as? String }.getOrNull()
    }

    private fun isActiveFill(parent: Drawable): Boolean = try {
        val fill = fieldLayersFill.get(parent) ?: return false
        val colors = fieldLayersColors?.get(parent) ?: return false
        val fillColor = methodFillGetFillColor?.invoke(fill) as? Int ?: return false
        val activeFill = methodColorsGetActiveFill?.invoke(colors) as? Int ?: return false
        fillColor == activeFill
    } catch (_: Throwable) {
        false
    }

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
        return null
    }
}
