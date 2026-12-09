package com.nothing.enhancer.ui

import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Test

class EnhancerThemeTest {
    @Test fun extraDarkChangesSurfacesNotMonetAccentsOrForegrounds() {
        val original = darkColorScheme(primary = Color.Red, secondary = Color.Green, tertiary = Color.Blue)
        val page = Color.Black
        val container = Color(0xff191919)
        val raised = Color(0xff333333)
        val themed = original.extraDarkSurfaces(page, container, raised)
        assertEquals(page, themed.background)
        assertEquals(page, themed.surface)
        assertEquals(page, themed.surfaceContainerLowest)
        assertEquals(container, themed.surfaceContainer)
        assertEquals(container, themed.surfaceContainerHigh)
        assertEquals(raised, themed.surfaceContainerHighest)
        assertEquals(original.primary, themed.primary)
        assertEquals(original.onPrimary, themed.onPrimary)
        assertEquals(original.primaryContainer, themed.primaryContainer)
        assertEquals(original.secondary, themed.secondary)
        assertEquals(original.tertiary, themed.tertiary)
        assertEquals(original.onSurface, themed.onSurface)
        assertEquals(original.error, themed.error)
        assertEquals(original.surfaceTint, themed.surfaceTint)
        assertEquals(Color.Red, original.primary)
    }
}
