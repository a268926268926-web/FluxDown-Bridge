package com.galbrena.fluxdownbridge.ui

import androidx.compose.ui.graphics.vector.ImageVector
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.symbol.ChevronBackward
import top.yukonga.miuix.kmp.icon.symbol.Copy
import top.yukonga.miuix.kmp.icon.symbol.Hide
import top.yukonga.miuix.kmp.icon.symbol.Settings
import top.yukonga.miuix.kmp.icon.symbol.Show
import top.yukonga.miuix.kmp.symbol.toImageVector

/** One Miuix symbol family for the app's direct actions and navigation. */
internal object BridgeIcons {
    val Back: ImageVector = MiuixIcons.Symbol.ChevronBackward.toImageVector()
    val Copy: ImageVector = MiuixIcons.Symbol.Copy.toImageVector()
    val Hide: ImageVector = MiuixIcons.Symbol.Hide.toImageVector()
    val Settings: ImageVector = MiuixIcons.Symbol.Settings.toImageVector()
    val Show: ImageVector = MiuixIcons.Symbol.Show.toImageVector()
}
