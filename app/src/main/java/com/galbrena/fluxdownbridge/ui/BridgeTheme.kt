package com.galbrena.fluxdownbridge.ui

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import top.yukonga.miuix.kmp.theme.ColorSchemeMode
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.ThemeController

@Composable
internal fun FluxBridgeTheme(dynamic: Boolean, content: @Composable () -> Unit) {
    val mode = if (dynamic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        ColorSchemeMode.MonetSystem
    } else {
        ColorSchemeMode.System
    }
    val controller = remember(mode) { ThemeController(colorSchemeMode = mode) }
    MiuixTheme(controller = controller, content = content)
}
