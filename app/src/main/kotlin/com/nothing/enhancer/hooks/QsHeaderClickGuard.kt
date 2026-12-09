package com.nothing.enhancer.hooks

import android.graphics.Rect
import android.view.View
import android.view.ViewGroup
import java.util.Collections
import java.util.WeakHashMap

internal object QsHeaderClickGuard {
    private val controls = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val headers = Collections.newSetFromMap(WeakHashMap<View, Boolean>())
    private val bounds = Rect()
    fun register(view: View) { controls.add(view) }
    fun remove(view: View) { controls.remove(view) }
    fun registerHeader(view: View) { headers.add(view) }
    fun removeHeader(view: View) { headers.remove(view) }
    fun inHeader(x: Float, y: Float): Boolean = headers.any { view ->
        view.isAttachedToWindow && view.isShown && view.getGlobalVisibleRect(bounds) &&
            bounds.contains(x.toInt(), y.toInt()) && !clickableChild(view, x, y, 0)
    }
    private fun clickableChild(view: View, x: Float, y: Float, depth: Int): Boolean {
        if (depth > 8 || view !is ViewGroup) return false
        for (i in 0 until view.childCount) {
            val child = view.getChildAt(i)
            if (!child.isShown) continue
            if (child.isClickable && child.getGlobalVisibleRect(bounds) && bounds.contains(x.toInt(), y.toInt())) return true
            if (clickableChild(child, x, y, depth + 1)) return true
        }
        return false
    }
    fun contains(x: Float, y: Float): Boolean = controls.any { view ->
        view.isAttachedToWindow && view.isShown && view.isClickable &&
            view.getGlobalVisibleRect(bounds) && bounds.contains(x.toInt(), y.toInt())
    }
}
