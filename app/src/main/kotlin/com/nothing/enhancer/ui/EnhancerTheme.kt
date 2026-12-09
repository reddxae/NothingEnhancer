package com.nothing.enhancer.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

internal object EnhancerTheme {
    const val EXTRA_DARK_KEY = "theme_extra_darkmode"
    fun extraDarkEnabled(context: Context): Boolean = try {
        Settings.Secure.getInt(context.contentResolver, EXTRA_DARK_KEY, 0) == 1
    } catch (_: SecurityException) { false }
}

@Composable
internal fun NothingEnhancerTheme(extraDark: Boolean, content: @Composable () -> Unit) {
    val context = LocalContext.current
    val dark = isSystemInDarkTheme()
    val dynamic = if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    val scheme = if (dark && extraDark) {
        val black = Color(context.getColor(android.R.color.system_neutral1_1000))
        val low = Color(context.getColor(android.R.color.system_neutral1_900))
        val high = Color(context.getColor(android.R.color.system_neutral1_800))
        dynamic.extraDarkSurfaces(black, low, high)
    } else dynamic
    MaterialTheme(colorScheme = scheme, content = content)
}

internal fun ColorScheme.extraDarkSurfaces(black: Color, low: Color, high: Color) = copy(
    background = black, surface = black, surfaceDim = black, surfaceBright = high,
    surfaceVariant = low, surfaceContainerLowest = black, surfaceContainerLow = low,
    surfaceContainer = low, surfaceContainerHigh = low, surfaceContainerHighest = high)
