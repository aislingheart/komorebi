/*
 * Copyright (c) 2026 sameerasw.com
 * License: MIT License
 *
 * Feature Module: UI Module
 * File: Theme.kt
 * Description: UI layout element for Theme.kt.
 */

package com.aislingheart.komorebi.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalHapticFeedback
import com.aislingheart.komorebi.utils.HapticUtil
import androidx.compose.ui.platform.LocalContext

private val DarkColorScheme =
    darkColorScheme(
        primary = KomorebiSageDark,
        secondary = KomorebiMossDark,
        tertiary = KomorebiAmberDark,
        background = KomorebiCanvasDark,
        surface = KomorebiCanvasDark,
        surfaceContainer = KomorebiSurfaceDark,
    )

private val LightColorScheme =
    lightColorScheme(
        primary = KomorebiSageLight,
        secondary = KomorebiMossLight,
        tertiary = KomorebiAmberLight,
        background = KomorebiCanvasLight,
        surface = KomorebiCanvasLight,
        surfaceContainer = KomorebiSurfaceLight,
    )

@Composable
fun KomorebiTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    // Dynamic color is available on Android 12+
    dynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val colorScheme =
        when {
            dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                val context = LocalContext.current
                if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
            }

            darkTheme -> DarkColorScheme
            else -> LightColorScheme
        }

    val gatedHaptics = HapticUtil.gate(LocalContext.current, LocalHapticFeedback.current)
    CompositionLocalProvider(LocalHapticFeedback provides gatedHaptics) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = Shapes,
            content = content,
        )
    }
}
