package io.max.paperplay.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.max.paperplay.ui.components.AppIcon
import io.max.paperplay.ui.state.QueuePickBadgeUi
import io.max.paperplay.ui.state.ShuffleUi
import io.max.paperplay.ui.state.SmartShuffleModeUi
import io.max.paperplay.ui.theme.LocalModernTokens

/** App-wide toast dispatcher (message, optional action label, optional action callback). */
val LocalAppToast = compositionLocalOf<(String, String?, (() -> Unit)?) -> Unit> { { _, _, _ -> } }

internal fun nextShuffleMode(current: ShuffleUi): ShuffleUi = when (current) {
    ShuffleUi.Off -> ShuffleUi.Shuffle
    ShuffleUi.Shuffle -> ShuffleUi.Smart
    ShuffleUi.Smart -> ShuffleUi.Off
}

internal fun shuffleIcon(mode: ShuffleUi): ImageVector = when (mode) {
    ShuffleUi.Smart -> Icons.Rounded.AutoAwesome
    ShuffleUi.Off, ShuffleUi.Shuffle -> Icons.Rounded.Shuffle
}

internal fun shuffleStateDescription(mode: ShuffleUi, smartMode: SmartShuffleModeUi): String = when (mode) {
    ShuffleUi.Off -> "Off"
    ShuffleUi.Shuffle -> "Shuffle on"
    ShuffleUi.Smart -> "Smart Shuffle (${smartMode.label})"
}

internal fun shuffleToastMessage(mode: ShuffleUi, smartMode: SmartShuffleModeUi): String = when (mode) {
    ShuffleUi.Off -> "Shuffle off"
    ShuffleUi.Shuffle -> "Shuffle on"
    ShuffleUi.Smart -> "Smart Shuffle (${smartMode.label})"
}

internal fun shuffleTooltip(mode: ShuffleUi, smartMode: SmartShuffleModeUi): String = when (mode) {
    ShuffleUi.Off -> "Shuffle off (S)"
    ShuffleUi.Shuffle -> "Shuffle on (S)"
    ShuffleUi.Smart -> "Smart Shuffle · ${smartMode.label} (S)"
}

internal fun queueBadgeLabel(badge: QueuePickBadgeUi): String? = when (badge) {
    QueuePickBadgeUi.None -> null
    QueuePickBadgeUi.Flow -> "Smart pick"
    QueuePickBadgeUi.Rediscovery -> "Rediscovery"
}

/** Mode chooser opened by long-pressing the Shuffle button. */
@Composable
internal fun SmartShuffleModeMenu(
    expanded: Boolean,
    currentMode: SmartShuffleModeUi,
    isSmartActive: Boolean,
    onSelectMode: (SmartShuffleModeUi) -> Unit,
    onTurnOff: () -> Unit,
    onDismiss: () -> Unit,
) {
    val modernTokens = LocalModernTokens.current
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        containerColor = if (modernTokens.enabled) modernTokens.overlayBg else MenuDefaults.containerColor,
        tonalElevation = if (modernTokens.enabled) 0.dp else MenuDefaults.TonalElevation,
        shadowElevation = if (modernTokens.enabled) 0.dp else MenuDefaults.ShadowElevation,
    ) {
        for (mode in SmartShuffleModeUi.entries) {
            val selected = isSmartActive && currentMode == mode
            val subtitle = when (mode) {
                SmartShuffleModeUi.Flow -> "Smooth transitions"
                SmartShuffleModeUi.Rediscovery -> "Mixes in rarely played tracks"
            }
            DropdownMenuItem(
                text = { Text("${mode.label} · $subtitle", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                leadingIcon = {
                    if (selected) AppIcon(Icons.Rounded.Check, null)
                    else AppIcon(Icons.Rounded.AutoAwesome, null)
                },
                onClick = {
                    onDismiss()
                    onSelectMode(mode)
                },
            )
        }
        if (isSmartActive) {
            DropdownMenuItem(
                text = { Text("Turn off Smart Shuffle") },
                onClick = {
                    onDismiss()
                    onTurnOff()
                },
            )
        }
    }
}

/** Borderless, shadowless tonal badge for Smart Shuffle queue rows. */
@Composable
internal fun QueueSmartBadge(
    badge: QueuePickBadgeUi,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.72f),
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
) {
    val label = queueBadgeLabel(badge) ?: return
    val shape = RoundedCornerShape(6.dp)
    Text(
        text = label,
        modifier = modifier
            .clip(shape)
            .background(containerColor, shape)
            .padding(horizontal = 6.dp, vertical = 2.dp),
        style = MaterialTheme.typography.labelSmall,
        color = contentColor,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}
