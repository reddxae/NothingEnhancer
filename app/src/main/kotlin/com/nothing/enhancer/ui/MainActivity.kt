package com.nothing.enhancer.ui

import android.content.SharedPreferences
import android.database.ContentObserver
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nothing.enhancer.hooks.RemotePreferenceProvider

class MainActivity : ComponentActivity() {
    private var extraDark by mutableStateOf(false)
    private var observing = false
    private lateinit var preferences: SharedPreferences
    private val themeObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) { extraDark = EnhancerTheme.extraDarkEnabled(this@MainActivity) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT))
        window.isNavigationBarContrastEnforced = false
        extraDark = EnhancerTheme.extraDarkEnabled(this)
        preferences = RemotePreferenceProvider.getDeviceProtectedPrefs(this)
        setContent { NothingEnhancerTheme(extraDark) { SettingsScreen(preferences) } }
    }

    override fun onStart() {
        super.onStart()
        try {
            contentResolver.registerContentObserver(Settings.Secure.getUriFor(EnhancerTheme.EXTRA_DARK_KEY), false, themeObserver)
            observing = true
        } catch (_: SecurityException) { /* onResume still refreshes this optional vendor setting. */ }
    }

    override fun onResume() {
        super.onResume()
        extraDark = EnhancerTheme.extraDarkEnabled(this)
        val appContext = applicationContext
        val shared = preferences
        Thread({
            runCatching { RemotePreferenceProvider.pruneRemovedEssentialApps(appContext, shared) }
        }, "NothingEnhancer-Prune").apply { isDaemon = true }.start()
    }

    override fun onStop() {
        if (observing) { contentResolver.unregisterContentObserver(themeObserver); observing = false }
        super.onStop()
    }
}
