package io.max.paperplay.ui.app

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.max.paperplay.ui.components.AppIcon

/**
 * The desktop's bar over the pages: back, home, and the profile picture with its menu
 * (profile, recently played, settings and a private session that leaves no trace in Recently played or in what mixes learn).
 */
@Composable
internal fun DesktopTopBar(
    prefs: UiPrefs, backend: CoreBackend, canBack: Boolean, onBack: () -> Unit, onGo: (String) -> Unit, modifier: Modifier = Modifier,
    onSync: () -> Unit = { onGo("settings") },
    extraActions: @Composable RowScope.() -> Unit = {},
) {
    val private by backend.privateSession.collectAsState()
    DesktopTopBarLayout(
        profilePhoto = prefs.profilePhoto,
        profileName = prefs.profileName,
        privateSession = private,
        onTogglePrivateSession = { backend.setPrivateSession(!private) },
        canBack = canBack,
        onBack = onBack,
        onGo = onGo,
        syncButton = { SyncIndicator(backend, onSync) },
        extraActions = extraActions,
        modifier = modifier,
    )
}

@Composable
internal fun DesktopTopBarLayout(
    profilePhoto: String?,
    profileName: String,
    privateSession: Boolean,
    onTogglePrivateSession: () -> Unit,
    canBack: Boolean,
    onBack: () -> Unit,
    onGo: (String) -> Unit,
    syncButton: @Composable RowScope.() -> Unit,
    extraActions: @Composable RowScope.() -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scheme = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    val ownFrame by DesktopWindowFrame.on.collectAsState()
    val full by WindowFullscreen.on.collectAsState()
    Row(modifier.fillMaxWidth().height(44.dp).titleBarDragArea(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        DesktopTooltip("Back (Alt+Left)", enabled = canBack, below = true) {
            IconButton(
                onBack,
                enabled = canBack,
                modifier = Modifier.size(40.dp).testTag("desktop_topbar_back").titleBarButton().desktopInteractive(CircleShape, enabled = canBack),
            ) { AppIcon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        }
        DesktopTooltip("Home", below = true) {
            IconButton(
                { onGo("home") },
                Modifier.size(40.dp).testTag("desktop_topbar_home").titleBarButton().desktopInteractive(CircleShape),
            ) { AppIcon(Icons.Rounded.Home, "Home", tint = scheme.onBackground) }
        }
        Box(Modifier.weight(1f))
        extraActions()
        syncButton()
        Box {
            DesktopTooltip("Account and settings", below = true) {
                Box(
                    Modifier.size(40.dp).testTag("desktop_topbar_profile").titleBarButton().clip(CircleShape).desktopInteractive(CircleShape).clickable { menu = true },
                    contentAlignment = Alignment.Center,
                ) {
                    Avatar(profilePhoto, profileName, 34.dp)
                    // A small dot says the session is private.
                    if (privateSession) Box(Modifier.align(Alignment.BottomEnd).size(10.dp).clip(CircleShape).background(scheme.primary))
                }
            }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem({ Text("Profile") }, { menu = false; onGo("profile") })
                DropdownMenuItem({ Text("Recently played") }, { menu = false; onGo("recent") })
                DropdownMenuItem({ Text("Settings") }, { menu = false; onGo("settings") })
                DropdownMenuItem(
                    { Text("Private session") },
                    onTogglePrivateSession,
                    trailingIcon = { if (privateSession) AppIcon(Icons.Rounded.Check, "On", Modifier.size(18.dp), tint = scheme.primary) },
                )
            }
        }
        // The window's own minimise, maximise and close sit over this space (DesktopWindowControls).
        if (ownFrame && !full) Box(Modifier.size(width = WindowControlsWidth, height = 1.dp).testTag("desktop_window_controls_spacer"))
    }
}

/** A cloud that says whether this device is linked and synced; its tooltip says with what and when. Opens Settings. */
@Composable
private fun SyncIndicator(backend: CoreBackend, open: () -> Unit) {
    val tg by backend.telegramSync.status.collectAsState()
    val lanList by (backend.services.lanSync?.connected ?: kotlinx.coroutines.flow.MutableStateFlow(emptyList())).collectAsState()
    // The "ago" in the tooltip is read again each minute, not every frame.
    var now by remember { mutableStateOf(kotlin.time.Clock.System.now().toEpochMilliseconds()) }
    androidx.compose.runtime.LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(60_000); now = kotlin.time.Clock.System.now().toEpochMilliseconds() } }
    val sum = syncSummary(tg, lanList.map { it.name }, now)
    if (sum.light == SyncLight.Off) return
    val scheme = MaterialTheme.colorScheme
    val (icon, tint) = when (sum.light) {
        SyncLight.Syncing -> Icons.Rounded.CloudSync to scheme.primary
        SyncLight.Attention -> Icons.Rounded.CloudOff to scheme.error
        else -> Icons.Rounded.CloudDone to scheme.onBackground
    }
    DesktopTooltip(sum.text, below = true) {
        IconButton(open, Modifier.size(40.dp).testTag("desktop_topbar_sync").titleBarButton().desktopInteractive(CircleShape)) { AppIcon(icon, sum.text, tint = tint) }
    }
}
