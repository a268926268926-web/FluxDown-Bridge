package com.galbrena.fluxdownbridge.ui

import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import top.yukonga.miuix.kmp.basic.Card
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.IconButton
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun BridgeGroup(content: @Composable ColumnScope.() -> Unit) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp)
            .padding(bottom = 12.dp),
        content = content,
    )
}

@Composable
internal fun BridgeIcon(
    icon: ImageVector,
    description: String,
    action: () -> Unit,
    mirrorInRtl: Boolean = false,
) {
    val layoutDirection = LocalLayoutDirection.current
    IconButton(
        onClick = action,
        modifier = Modifier.size(48.dp),
        minWidth = 48.dp,
        minHeight = 48.dp,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            modifier = Modifier
                .size(24.dp)
                .graphicsLayer { scaleX = if (mirrorInRtl && layoutDirection == LayoutDirection.Rtl) -1f else 1f },
            tint = MiuixTheme.colorScheme.onSurface,
        )
    }
}
