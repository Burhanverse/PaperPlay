package io.max.paperplay.ui.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewSidebar
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import io.max.paperplay.ui.FakePlayerControls
import io.max.paperplay.ui.components.AppIcon
import io.max.paperplay.ui.previewActions
import io.max.paperplay.ui.previewPlayback
import io.max.paperplay.ui.previewPrefs
import io.max.paperplay.ui.theme.PaperPlayTheme
import java.io.File
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopLayoutRegressionTest {

    private fun Rect.intersectsStrict(other: Rect): Boolean {
        // Allow 0.5px rounding tolerance on adjacent edges.
        val eps = 0.5f
        return left + eps < other.right &&
            other.left + eps < right &&
            top + eps < other.bottom &&
            other.top + eps < bottom
    }

    private fun renderAndMeasure(
        widthDp: Int,
        heightDp: Int,
        density: Float,
        fontScale: Float,
        dark: Boolean,
        modern: Boolean,
        ownFrame: Boolean,
        savePngTo: File? = null,
    ) {
        val prevOwnFrame = DesktopWindowFrame.on.value
        val prevFull = WindowFullscreen.on.value
        DesktopWindowFrame.on.value = ownFrame
        WindowFullscreen.on.value = false
        try {
            val widthPx = (widthDp * density).roundToInt()
            val heightPx = (heightDp * density).roundToInt()
            val topBounds = linkedMapOf<String, Rect>()
            val barBounds = linkedMapOf<String, Rect>()
            val styleStr = if (modern) "modern" else "default"
            val prefs = UiPrefs({ k -> if (k == "player_style") styleStr else null }, { _, _ -> })

            val scene = ImageComposeScene(
                width = widthPx,
                height = heightPx,
                density = Density(density, fontScale),
            ) {
                PaperPlayTheme(dark = dark, dynamic = false) {
                    CompositionLocalProvider(LocalUiPrefs provides prefs) {
                        Box(Modifier.fillMaxSize()) {
                            Column(Modifier.fillMaxSize()) {
                                DesktopTopBarLayout(
                                    profilePhoto = null,
                                    profileName = "Listener",
                                    privateSession = false,
                                    onTogglePrivateSession = {},
                                    canBack = true,
                                    onBack = {},
                                    onGo = {},
                                    syncButton = {
                                        IconButton(
                                            {},
                                            Modifier.size(40.dp).onGloballyPositioned { topBounds["sync"] = it.boundsInRoot() },
                                        ) {
                                            AppIcon(Icons.Rounded.CloudDone, "Sync")
                                        }
                                    },
                                    extraActions = {
                                        IconButton(
                                            {},
                                            Modifier.size(40.dp).onGloballyPositioned { topBounds["now_playing_toggle"] = it.boundsInRoot() },
                                        ) {
                                            AppIcon(Icons.AutoMirrored.Rounded.ViewSidebar, "Show now playing panel")
                                        }
                                    },
                                    modifier = Modifier.padding(start = 12.dp, top = 8.dp, end = 12.dp)
                                        .onGloballyPositioned { topBounds["topbar_row"] = it.boundsInRoot() },
                                )
                                Spacer(Modifier.weight(1f))
                                PlayerBar(
                                    state = previewPlayback(),
                                    volume = 0.8f,
                                    backend = FakePlayerControls(),
                                    actions = previewActions(),
                                    onOpen = {},
                                    extras = {
                                        DevicePickerButton {}
                                        MiniPlayerToggle()
                                    },
                                    modifier = Modifier.onGloballyPositioned { barBounds["playerbar"] = it.boundsInRoot() },
                                )
                            }
                            if (ownFrame) {
                                DesktopWindowControls(
                                    Modifier.align(Alignment.TopEnd)
                                        .onGloballyPositioned { topBounds["window_controls"] = it.boundsInRoot() },
                                )
                            }
                        }
                    }
                }
            }
            try {
                val img = scene.render()
                if (savePngTo != null) {
                    savePngTo.parentFile?.mkdirs()
                    val data = img.encodeToData(org.jetbrains.skia.EncodedImageFormat.PNG)
                    if (data != null) savePngTo.writeBytes(data.bytes)
                }
            } finally {
                scene.close()
            }

            // 1. Top bar checks: all actions must be inside root bounds and must not overlap each other or window controls.
            val sync = topBounds["sync"]!!
            val toggle = topBounds["now_playing_toggle"]!!
            assertFalse(
                toggle.intersectsStrict(sync),
                "Now playing toggle $toggle overlapped sync indicator $sync at ${widthDp}dp d=$density fs=$fontScale ownFrame=$ownFrame",
            )
            for ((name, rect) in topBounds) {
                assertTrue(rect.left >= -0.5f && rect.top >= -0.5f, "$name clipped top/left: $rect")
                assertTrue(rect.right <= widthPx + 0.5f, "$name clipped right ($widthPx): $rect")
            }
            if (ownFrame) {
                val wc = topBounds["window_controls"]!!
                assertFalse(
                    sync.intersectsStrict(wc),
                    "Sync indicator $sync overlapped window controls $wc at ${widthDp}dp ownFrame=true",
                )
                assertFalse(
                    toggle.intersectsStrict(wc),
                    "Now playing toggle $toggle overlapped window controls $wc at ${widthDp}dp ownFrame=true",
                )
            }

            // 2. PlayerBar bounds check: must fit within root width and height.
            val pbRect = barBounds["playerbar"]!!
            assertTrue(pbRect.left >= -0.5f && pbRect.right <= widthPx + 0.5f, "PlayerBar clipped horizontally: $pbRect vs $widthPx")
            assertTrue(pbRect.bottom <= heightPx + 0.5f, "PlayerBar clipped bottom: $pbRect vs $heightPx")
        } finally {
            DesktopWindowFrame.on.value = prevOwnFrame
            WindowFullscreen.on.value = prevFull
        }
    }

    @Test
    fun desktopTopBarAndPlayerBarDoNotOverlapOrClipAcrossWidthsDensitiesStylesAndThemes() {
        val widths = listOf(1280, 1000, 952, 800)
        val densities = listOf(1.0f, 1.25f, 1.5f, 2.0f)
        val fontScales = listOf(1.0f, 1.3f, 2.0f)
        for (w in widths) {
            for (ownFrame in listOf(false, true)) {
                renderAndMeasure(w, 600, density = 1.0f, fontScale = 1.0f, dark = true, modern = false, ownFrame = ownFrame)
                renderAndMeasure(w, 600, density = 1.0f, fontScale = 1.0f, dark = false, modern = true, ownFrame = ownFrame)
            }
        }
        for (d in densities) {
            renderAndMeasure(952, 600, density = d, fontScale = 1.0f, dark = true, modern = false, ownFrame = false)
        }
        for (fs in fontScales) {
            renderAndMeasure(800, 600, density = 1.0f, fontScale = fs, dark = true, modern = false, ownFrame = false)
        }
        val scratch = File("/home/aqua/.gemini/antigravity/brain/39dde396-7b46-4d79-96aa-76b23e3c038c/scratch/linux-diag")
        if (scratch.isDirectory) {
            renderAndMeasure(
                952, 600, density = 1.0f, fontScale = 1.0f, dark = true, modern = false, ownFrame = false,
                savePngTo = File(scratch, "headless-linux-952.png"),
            )
            renderAndMeasure(
                1280, 600, density = 1.0f, fontScale = 1.0f, dark = false, modern = true, ownFrame = true,
                savePngTo = File(scratch, "headless-windows-1280.png"),
            )
        }
    }
}
