package com.nothing.enhancer.hooks

import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import java.lang.reflect.Method

internal class NothingStackedSignalRenderer(private val loader: ClassLoader) {
    private fun native(name: String) = Reflect.findClass(name, loader)
    private val cellular = native("com.android.systemui.statusbar.pipeline.mobile.domain.model.SignalIconModel\$Cellular")
    private val level = cellular.getMethod("getLevel")
    private val levels = cellular.getMethod("getNumberOfLevels")
    private val error = cellular.getMethod("getShowExclamationMark")
    private val carrierChange = cellular.getMethod("getCarrierNetworkChange")
    private val roaming = cellular.getMethod("getRoaming")
    private val drawScope = native("androidx.compose.ui.graphics.drawscope.DrawScope")
    private val size = drawScope.method("getSize", java.lang.Long.TYPE)
    private val layoutDirection = drawScope.getMethod("getLayoutDirection")
    private val rtl = native("androidx.compose.ui.unit.LayoutDirection").getField("Rtl").get(null)
    private val drawContext = drawScope.getMethod("getDrawContext")
    private val composeCanvas = native("androidx.compose.ui.graphics.drawscope.DrawContext").getMethod("getCanvas")
    private val nativeCanvas = native("androidx.compose.ui.graphics.AndroidCanvas_androidKt")
        .getMethod("getNativeCanvas", native("androidx.compose.ui.graphics.Canvas"))
    private val toArgb = native("androidx.compose.ui.graphics.ColorKt")
        .method("toArgb", Integer.TYPE, java.lang.Long.TYPE)
    private val dimensions = native("com.android.systemui.statusbar.pipeline.shared.ui.composable.StackedMobileIconDimensions")
    private val padding = dimensions.method("getIconPaddingSp", java.lang.Long.TYPE)
    private val spacing = dimensions.method("getIconSpacingSp", java.lang.Long.TYPE)
    private val totalWidth = native("com.android.systemui.statusbar.pipeline.shared.ui.composable.BarsDependentDimensions")
        .method("getTotalWidth", java.lang.Long.TYPE)
    private val fiveBars = native("com.android.systemui.statusbar.pipeline.shared.ui.composable.FiveBarsDimensions")
    private val getSp = native("androidx.compose.ui.unit.TextUnitKt").getMethod("getSp", java.lang.Float.TYPE)
    private val spUnits = listOf(0f, 0.2f, 0.6f, 0.9f, 1f, 1.2f, 1.35f, 1.4f, 1.5f, 1.6f, 1.65f, 2f, 2.2f, 2.4f,
        3f, 3.85f, 15.65f, 16f, 17.65f, 18f).associateWith { getSp.invoke(null, it) as Long }
    private val toPx = drawScope.method("toPx", java.lang.Float.TYPE, java.lang.Long.TYPE)
    private val drawLambda = native(NativeSystemUiContract.STACKED_DRAW_LAMBDA)
    private val dualSim = native("com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.StackedMobileIconViewModel\$DualSim")
    private val modelField = drawLambda.declaredFields.single { it.type == dualSim }.apply { isAccessible = true }
    private val colorField = drawLambda.declaredFields.single { it.type == java.lang.Long.TYPE }.apply { isAccessible = true }
    private val primary = dualSim.getMethod("getPrimary")
    private val secondary = dualSim.getMethod("getSecondary")
    private val draw = drawLambda.declaredMethods.single {
        it.returnType == Void.TYPE && it.parameterTypes.contentEquals(arrayOf(drawScope))
    }
    private val stackedIconKt = native("com.android.systemui.statusbar.pipeline.shared.ui.composable.StackedMobileIconKt")
    private val stackedIconViewModel = native("com.android.systemui.statusbar.pipeline.mobile.ui.viewmodel.StackedMobileIconViewModel")
    private val stackedIconEntry = stackedIconKt.declaredMethods.single {
        it.name == "StackedMobileIcon" &&
            it.returnType == Void.TYPE && it.parameterTypes.firstOrNull() == stackedIconViewModel
    }
    private val composable = stackedIconKt.declaredMethods.single {
        it.name.startsWith("StackedMobileIcon-") &&
            it.returnType == Void.TYPE && it.parameterTypes.firstOrNull() == dualSim
    }
    private val composableAccess = stackedIconKt.declaredMethods.firstOrNull {
        it.name.startsWith("access\$StackedMobileIcon-") &&
            it.returnType == Void.TYPE && it.parameterTypes.firstOrNull() == dualSim
    }
    private val drawingField = "NothingEnhancer:stackedNothingPaint"
    private class Drawing {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val clear = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
        var size = 0L
        var scale = Float.NaN
        var layout: NothingStackedSignalGeometry.Layout? = null
    }
    @Volatile private var failed = false

    fun supports(model: Any?): Boolean {
        if (failed || !cellular.isInstance(model) || carrierChange.invoke(model) != false ||
            roaming.invoke(model) != false) return false
        val bars = (levels.invoke(model) as Int) - 1
        return bars in 4..5 && (level.invoke(model) as Int) in 0..bars
    }

    fun install() {
        fun replace(method: Method, value: (HookCall) -> Float) {
            Hooks.hook(method, intercept(after = { param ->
                    param.result = spUnits.getValue(value(param))
                }))
        }
        replace(padding) { 0f }
        replace(spacing) { 3.85f }
        replace(totalWidth) { param ->
            if (fiveBars.isInstance(param.thisObject)) 18f else 16f
        }
        // Prevent ART from inlining dimension getters into StackedMobileIcon.
        check(Hooks.api.deoptimize(stackedIconEntry))
        check(Hooks.api.deoptimize(composable))
        composableAccess?.let { check(Hooks.api.deoptimize(it)) }
        Hooks.hook(draw, intercept(before = before@{ param ->
                param.result = null
                if (failed) return@before
                try {
                    paint(requireNotNull(param.thisObject), requireNotNull(param.args[0]))
                } catch (_: Throwable) {
                    failed = true
                    Hooks.log("NothingEnhancer:StackedMobile Nothing rendering unavailable")
                }
            }))
    }

    private fun paint(lambda: Any, scope: Any) {
        val model = modelField.get(lambda)
        val drawing = Reflect.getAdditionalInstanceField(lambda, drawingField) as? Drawing
            ?: Drawing().also { Reflect.setAdditionalInstanceField(lambda, drawingField, it) }
        val packedSize = size.invoke(scope) as Long
        val width = Float.fromBits((packedSize ushr 32).toInt())
        val height = Float.fromBits(packedSize.toInt())
        if (width <= 0f || height <= 0f) return
        fun px(sp: Float) = toPx.invoke(scope, spUnits.getValue(sp)) as Float
        val scale = px(1f)
        if (drawing.layout == null || drawing.size != packedSize || drawing.scale != scale) {
            fun signal(value: Any) = NothingStackedSignalGeometry.Signal(
                (levels.invoke(value) as Int) - 1, level.invoke(value) as Int)
            val first = requireNotNull(primary.invoke(model))
            drawing.layout = NothingStackedSignalGeometry.layout(signal(first), signal(requireNotNull(secondary.invoke(model))),
                height, error.invoke(first) == true, ::px)
            drawing.size = packedSize
            drawing.scale = scale
        }
        val layout = requireNotNull(drawing.layout)
        val color = toArgb.invoke(null, colorField.getLong(lambda)) as Int
        val canvas = nativeCanvas.invoke(null, composeCanvas.invoke(drawContext.invoke(scope))) as Canvas
        val saved = if (layout.exclamation != null) canvas.saveLayer(0f, 0f, width, height, null) else canvas.save()
        try {
            if (layoutDirection.invoke(scope) === rtl) {
                canvas.translate(width, 0f)
                canvas.scale(-1f, 1f)
            }
            fun rect(bar: NothingStackedSignalGeometry.Bar) {
                canvas.drawRect(bar.left, bar.top, bar.right, bar.bottom, drawing.paint)
            }
            layout.bars.forEach { bar ->
                drawing.paint.color = if (bar.active) color else (color and 0x00ffffff) or 0x4d000000
                rect(bar)
            }
            layout.exclamation?.let { marker ->
                drawing.paint.xfermode = drawing.clear
                rect(marker.cutout)
                drawing.paint.xfermode = null
                drawing.paint.color = color
                rect(marker.stem)
                canvas.drawCircle(marker.x, marker.y, marker.radius, drawing.paint)
            }
        } finally {
            drawing.paint.xfermode = null
            canvas.restoreToCount(saved)
        }
    }

    private fun Class<*>.method(prefix: String, result: Class<*>, vararg args: Class<*>): Method =
        methods.single { (it.name == prefix || it.name.startsWith("$prefix-")) &&
            it.returnType == result && it.parameterTypes.contentEquals(args) }.apply { isAccessible = true }
}
