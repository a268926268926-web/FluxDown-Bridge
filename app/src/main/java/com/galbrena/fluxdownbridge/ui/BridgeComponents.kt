package com.galbrena.fluxdownbridge.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp

/** Iconic M3E Settings section label anchored above a segmented group. */
@Composable
internal fun BridgeSectionHeader(
    text: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 28.dp, end = 24.dp, top = 20.dp, bottom = 8.dp),
    )
}

/** Container pairing segmented list items with official M3E gaps. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BridgeSegmentedGroup(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
    ) {
        content()
    }
}

@Composable
internal fun bridgeSegmentedColors(
    containerColor: Color = bridgeCardContainer(),
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    supportingContentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    leadingContentColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
): ListItemColors = ListItemDefaults.segmentedColors(
    containerColor = containerColor,
    contentColor = contentColor,
    supportingContentColor = supportingContentColor,
    leadingContentColor = leadingContentColor,
    trailingContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BridgeListRow(
    index: Int,
    count: Int,
    title: String,
    modifier: Modifier = Modifier,
    summary: String? = null,
    leadingIcon: ImageVector? = null,
    iconTint: Color = MaterialTheme.colorScheme.primary,
    iconContainer: Color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.72f),
    trailingContent: (@Composable () -> Unit)? = null,
    supportingContent: (@Composable () -> Unit)? = summary?.let { text ->
        { Text(text = text) }
    },
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    colors: ListItemColors = bridgeSegmentedColors(),
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val shapes = ListItemDefaults.segmentedShapes(index = index, count = count)
    val leading: (@Composable () -> Unit)? = leadingIcon?.let { icon ->
        {
            BridgeLeadingIcon(
                icon = icon,
                tint = iconTint,
                containerColor = iconContainer,
                enabled = enabled,
            )
        }
    }
    if (onClick != null) {
        SegmentedListItem(
            onClick = onClick,
            shapes = shapes,
            modifier = modifier.fillMaxWidth(),
            enabled = enabled,
            leadingContent = leading,
            supportingContent = supportingContent,
            trailingContent = trailingContent,
            colors = colors,
            content = { Text(text = title, color = if (enabled) titleColor else titleColor.copy(alpha = 0.38f)) },
        )
    } else {
        SegmentedListItem(
            shapes = shapes,
            modifier = modifier.fillMaxWidth(),
            enabled = enabled,
            leadingContent = leading,
            supportingContent = supportingContent,
            trailingContent = trailingContent,
            colors = colors,
            content = { Text(text = title, color = if (enabled) titleColor else titleColor.copy(alpha = 0.38f)) },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BridgeSwitchRow(
    index: Int,
    count: Int,
    title: String,
    summary: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    leadingIcon: ImageVector,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconTint: Color = if (checked) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
    iconContainer: Color = if (checked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh,
) {
    SegmentedListItem(
        checked = checked,
        onCheckedChange = onCheckedChange,
        shapes = ListItemDefaults.segmentedShapes(index = index, count = count),
        modifier = modifier.fillMaxWidth(),
        enabled = enabled,
        leadingContent = {
            BridgeLeadingIcon(
                icon = leadingIcon,
                tint = iconTint,
                containerColor = iconContainer,
                enabled = enabled,
            )
        },
        supportingContent = { Text(text = summary) },
        trailingContent = {
            BridgeExpressiveSwitch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
            )
        },
        colors = bridgeSegmentedColors(),
        content = { Text(text = title) },
    )
}

@Composable
internal fun BridgeExpressiveSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    enabled: Boolean = true,
    colors: androidx.compose.material3.SwitchColors = SwitchDefaults.colors(),
) {
    Switch(
        checked = checked,
        onCheckedChange = onCheckedChange,
        enabled = enabled,
        colors = colors,
        thumbContent = {
            Icon(
                imageVector = if (checked) BridgeIcons.Check else BridgeIcons.Close,
                contentDescription = null,
                modifier = Modifier.size(SwitchDefaults.IconSize),
            )
        },
    )
}

@Composable
internal fun BridgeLeadingIcon(
    icon: ImageVector,
    tint: Color,
    containerColor: Color,
    enabled: Boolean = true,
) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(CircleShape)
            .background(if (enabled) containerColor else containerColor.copy(alpha = 0.38f)),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = if (enabled) tint else tint.copy(alpha = 0.38f),
            modifier = Modifier.size(22.dp),
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun BridgeIcon(
    icon: ImageVector,
    description: String,
    action: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    mirrorInRtl: Boolean = false,
) {
    val layoutDirection = LocalLayoutDirection.current
    IconButton(
        onClick = action,
        shapes = IconButtonDefaults.shapes(),
        modifier = Modifier.size(48.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = description,
            tint = tint,
            modifier = Modifier
                .size(24.dp)
                .graphicsLayer { scaleX = if (mirrorInRtl && layoutDirection == LayoutDirection.Rtl) -1f else 1f },
        )
    }
}
