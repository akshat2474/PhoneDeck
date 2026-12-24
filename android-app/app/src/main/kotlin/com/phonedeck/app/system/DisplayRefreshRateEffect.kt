package com.phonedeck.app.system

import android.app.Activity
import android.os.Build
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Locks the Activity window to the highest supported refresh rate (120Hz on Galaxy S25),
 * manages FLAG_KEEP_SCREEN_ON while the Mac is awake, and configures immersive dark OLED bars.
 */
@Composable
fun DisplayRefreshRateEffect(
    keepScreenOn: Boolean,
    immersiveMode: Boolean
) {
    val view = LocalView.current
    DisposableEffect(view, keepScreenOn, immersiveMode) {
        val activity = view.context as? Activity
        val window = activity?.window

        if (window != null) {
            applyPeakRefreshRate(window)
            if (keepScreenOn) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                window.isNavigationBarContrastEnforced = false
            }

            val controller = WindowCompat.getInsetsController(window, view)
            controller.isAppearanceLightStatusBars = false
            controller.isAppearanceLightNavigationBars = false
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (immersiveMode) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }

        onDispose {
            window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }
}

private fun applyPeakRefreshRate(window: android.view.Window) {
    val display = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        window.context.display
    } else {
        @Suppress("DEPRECATION")
        window.windowManager.defaultDisplay
    } ?: return

    val peakMode = display.supportedModes.maxByOrNull { it.refreshRate } ?: return
    val params = window.attributes
    if (params.preferredDisplayModeId != peakMode.modeId) {
        params.preferredDisplayModeId = peakMode.modeId
        params.preferredRefreshRate = peakMode.refreshRate
        window.attributes = params
    }
}
