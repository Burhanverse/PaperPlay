package io.max.paperplay.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap

/**
 * Runs [onBack] on the system back gesture or key while [enabled]. While a swipe is under way [onProgress] gets how far
 * it has gone, 0 to 1, and [onCancel] runs if the gesture is cancelled. Desktop has no back gesture, so it does nothing there.
 */
@Composable
expect fun PlatformBackHandler(
    enabled: Boolean,
    onProgress: (Float) -> Unit = {},
    onCancel: () -> Unit = {},
    onBack: () -> Unit,
)

/** Updates status and navigation bar icon contrast (`true` = dark icons for light backgrounds). No-op on desktop. */
@Composable
expect fun SystemBarAppearanceEffect(darkIcons: Boolean)

/** True when the OS requests reduced motion (e.g., Android `ANIMATOR_DURATION_SCALE == 0`). */
@Composable
expect fun rememberSystemReduceMotion(): Boolean

/** A function that opens the camera to read one QR code and hands its text to [onResult]; null where there is no scanner (PC). */
@Composable
expect fun rememberQrScanner(onResult: (String) -> Unit): (() -> Unit)?

/** False while the app is in the background, so animations that run every frame can stop. Always true on desktop. */
@Composable
expect fun rememberAppForeground(): Boolean

/** Calls [onBack] when the mouse back button is pressed. Does nothing on a phone. */
expect fun androidx.compose.ui.Modifier.mouseBackButton(onBack: () -> Unit): androidx.compose.ui.Modifier

/** Decodes the image file at [path] to at most about [maxSide] pixels on its longer side; null if unreadable. */
expect fun decodeImageFile(path: String, maxSide: Int): ImageBitmap?

/** PNG bytes of [image], for sharing a picture the app drew; null if it could not be encoded. */
expect fun encodePng(image: ImageBitmap): ByteArray?

/**
 * A dialog that covers the whole window, edge to edge. On Android the shared constructor always fits the window inside the system bars,
 * so the screen behind showed under the gesture bar; the content pads itself with the window insets instead.
 */
expect fun edgeToEdgeDialogProperties(): androidx.compose.ui.window.DialogProperties

/** JPEG bytes of the image shrunk to at most [maxSide] pixels on its longer side, or null when it is already that small or unreadable. */
expect fun shrinkImageBytes(bytes: ByteArray, maxSide: Int): ByteArray?

/** Local hour of day, 0 to 23. */
expect fun currentHour(): Int

/** True on a phone, where the floating bar and glass settings apply; the desktop has a sidebar instead. */
expect val isPhone: Boolean

/** Local "dd/MM HH:mm:ss" for an epoch time in milliseconds. */
expect fun localTimeLabel(epochMs: Long): String

/** The local date and hour now, for planning the Home page. */
expect fun nowMoment(): io.max.paperplay.core.recs.Moment
