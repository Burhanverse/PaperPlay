package io.max.paperplay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import io.max.paperplay.core.app.AppServices
import io.max.paperplay.ui.app.CoreBackend
import io.max.paperplay.ui.app.MainShell
import io.max.paperplay.ui.app.SetupScreen
import io.max.paperplay.ui.app.ThemeMode
import io.max.paperplay.ui.app.UiPrefs
import io.max.paperplay.ui.theme.PaperPlayTheme

/** What a platform gives the app: restore access, a way to build the services, and whether a library exists yet. */
class AppEnv(
    val restore: RestoreHooks,
    val libraryExists: () -> Boolean,
    val createServices: () -> AppServices,
    /** Where a notification tap asked the app to go: "player" or "tasks". The shell clears it once handled. */
    val open: kotlinx.coroutines.flow.MutableStateFlow<String?> = kotlinx.coroutines.flow.MutableStateFlow(null),
    /** Starts or stops the background keep-alive notification; nothing on desktop. */
    val setKeepRunning: (Boolean) -> Unit = {},
    /** Opens a folder picker and calls back with the folder's path only, or null when that place has no path (a cloud folder); nothing inside is read. Null where unsupported. */
    val pickFolderPath: ((onPicked: (String?) -> Unit) -> Unit)? = null,
    /** Opens an image picker and calls back with a copied file path, or null if canceled. Null where unsupported. */
    val pickPhoto: ((onPicked: (String?) -> Unit) -> Unit)? = null,
    /** The error text of the last crash, if one was saved; null otherwise. */
    val lastCrash: () -> String? = { null },
    val clearCrash: () -> Unit = {},
    /** The developer option that records what filled the memory when the app runs out of it. Null where unsupported. */
    val crashDiagnostics: (() -> Boolean)? = null,
    val setCrashDiagnostics: (Boolean) -> Unit = {},
    /** Opens a multi-file audio picker; calls back with file paths and whether they are temporary copies. Null where unsupported. */
    val pickAudio: ((onPicked: (List<String>, Boolean) -> Unit) -> Unit)? = null,
    /** Opens a folder picker and calls back with what the folder holds: its own songs, and each subfolder's songs apart. Null where unsupported. */
    val pickAudioFolder: ((onPicked: (io.max.paperplay.ui.app.FolderScan) -> Unit) -> Unit)? = null,
    /** Opens an image picker and calls back with the image bytes, or null if canceled. Null where unsupported. */
    val pickImage: ((onPicked: (ByteArray?) -> Unit) -> Unit)? = null,
    /** Opens Spotify's login page and returns the callback on [authRedirectUri]. Null where unsupported. */
    val authRedirect: io.max.paperplay.core.integrations.AuthRedirect? = null,
    /** The redirect link to add in the Spotify dashboard for this platform. */
    val authRedirectUri: String = "",
    /** True once the first-launch tour was finished or skipped. */
    val onboarded: () -> Boolean = { true },
    val setOnboarded: () -> Unit = {},
    /** Set true (from Settings) to show the tour again. */
    val showTour: kotlinx.coroutines.flow.MutableStateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false),
    /** Set true (from Settings) to log out and delete all data; the app shuts down, erases, and starts over from the tour. */
    val eraseEverything: kotlinx.coroutines.flow.MutableStateFlow<Boolean> = kotlinx.coroutines.flow.MutableStateFlow(false),
    /** Set (from Settings) to the folder songs should move to ("" for the app folder); the services stop, move and start again. */
    val moveSongDir: kotlinx.coroutines.flow.MutableStateFlow<String?> = kotlinx.coroutines.flow.MutableStateFlow(null),
    /** Starts the app again in a new process; null where the services are rebuilt in place instead (the PC). */
    val restartApp: (() -> Unit)? = null,
    /** Asks for the notification permission; null where not needed. */
    val requestNotifications: (() -> Unit)? = null,
    /** Permission checker (Settings > Permissions); null where the platform needs none. */
    val permissions: PermissionHooks? = null,
    /** Desktop: tints the window title bar. Called with (dark, background ARGB, text ARGB). */
    val windowTheme: ((Boolean, Int, Int) -> Unit)? = null,
    /** Startup timing marks (desktop writes them to startup.log). */
    val mark: (String) -> Unit = {},
    /** One-time startup notice (e.g., Linux XDG migration summary); dismissed with [dismissStartupNotice]. */
    val startupNotice: () -> String? = { null },
    val dismissStartupNotice: () -> Unit = {},
    /** Desktop: live tray availability (null when platform has no tray-presence check). */
    val trayAvailable: (() -> Boolean)? = null,
    /** Desktop: autostart hooks (null where unsupported). */
    val autostartEnabled: (() -> Boolean)? = null,
    val setAutostartEnabled: ((Boolean) -> Boolean)? = null,
)

val LocalAppEnv = androidx.compose.runtime.staticCompositionLocalOf<AppEnv?> { null }

@Composable
fun App(env: AppEnv) {
    // The first launch of a fresh install runs the tour inside Main, where the bot can be set up for real.
    var firstRun by remember { mutableStateOf(!env.onboarded() && !env.libraryExists()) }
    var restoring by remember { mutableStateOf(!env.libraryExists() && !firstRun) }
    // Bumped after everything was erased, so Main starts from nothing.
    var generation by remember { mutableStateOf(0) }
    androidx.compose.runtime.CompositionLocalProvider(LocalAppEnv provides env) { PaperPlayTheme { Box(Modifier.fillMaxSize()) {
        if (restoring) {
            io.max.paperplay.ui.app.WindowTint(MaterialTheme.colorScheme.background)
            RestoreScreen(
                // After a restore the phone starts in a new process: the old services may still be inside a database call, which locked out the
                // new ones once (the same crash as the first song-place switch). The PC builds them again in place.
                env.restore, onContinue = { env.restartApp?.invoke() ?: run { restoring = false } }, onSkip = { restoring = false },
                skipLabel = "Set up without a backup",
            )
        } else {
            androidx.compose.runtime.key(generation) {
                Main(env, firstRun, onTourDone = { firstRun = false }, onRestore = { restoring = true }, onErased = { firstRun = true; generation++ }, onRestarted = { generation++ })
            }
        }
        // The desktop window's own caption buttons, over every screen; nothing on the phone.
        io.max.paperplay.ui.app.DesktopWindowControls(Modifier.align(Alignment.TopEnd))
    } } }
}

/**
 * The one backend of the running services. It outlives the window: the sleep timer, bulk jobs, scrobbling, the equalizer of each output
 * and the log go on while the window is in the tray or the phone app was swiped away and music plays. It ends with the services.
 */
private val backends = io.max.paperplay.ui.logic.OnePerOwner<io.max.paperplay.core.app.AppServices, CoreBackend>()

@Composable
private fun Main(env: AppEnv, firstRun: Boolean, onTourDone: () -> Unit, onRestore: () -> Unit, onErased: () -> Unit, onRestarted: () -> Unit) {
    var closing by remember { mutableStateOf(false) }
    // The database, services and backend are built off the UI thread; a blank themed screen shows meanwhile.
    val built by produceState<CoreBackend?>(null) {
        val b = withContext(Dispatchers.Default) {
            // A restore or an erase started before this window was opened finishes first.
            io.max.paperplay.ui.logic.LifeWork.app.idle()
            run {
                val sv = env.createServices()
                // The last page is read while the backend is still being built, so it is ready as soon as the screen is.
                val saved = sv.scope.async { runCatching { io.max.paperplay.ui.app.loadSavedHome(sv) }.getOrNull() }
                backends.of(sv, alive = { it.alive }) { CoreBackend(sv).also { it.preloadedHome = saved; it.warmUp() } }
            }
        }
        value = b
        env.mark("services ready")
    }
    val backend = built
    if (backend == null || closing) {
        // A spinner only if starting takes long (a first run): while the first screen is being built it would freeze half way round.
        var slow by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { delay(2_000); slow = true }
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background), contentAlignment = Alignment.Center) {
            if (slow) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
        }
        return
    }
    LaunchedEffect(Unit) { env.mark("first composition of main shell") }
    val erase by env.eraseEverything.collectAsState()
    LaunchedEffect(erase) {
        if (!erase) return@LaunchedEffect
        // Like a restore: the services stop first, on a scope that outlives this screen.
        closing = true
        io.max.paperplay.ui.logic.LifeWork.app.launch {
            backend.services.eraseEverything()
            env.eraseEverything.value = false
            onErased()
        }
    }
    val moveTo by env.moveSongDir.collectAsState()
    LaunchedEffect(moveTo) {
        val dir = moveTo ?: return@LaunchedEffect
        closing = true
        io.max.paperplay.ui.logic.LifeWork.app.launch {
            val restart = env.restartApp
            if (restart != null) {
                backend.services.chooseSongDir(dir)
                restart()
            } else {
                backend.services.moveSongDir(dir)
                env.moveSongDir.value = null
                onRestarted()
            }
        }
    }
    val tour by env.showTour.collectAsState()
    val hasCredentials by backend.hasCredentials.collectAsState()
    val filesOnly by backend.filesOnly.collectAsState()
    LaunchedEffect(hasCredentials) {
        if (hasCredentials) backend.connect()
    }
    // Settings that Telegram sync brought are read again.
    val prefsSynced by backend.services.syncedPrefsApplied.collectAsState()
    val prefs = remember(backend, prefsSynced) { UiPrefs(backend::pref, backend::setPref) }
    val dark = when (prefs.themeMode) {
        ThemeMode.Dark -> true
        ThemeMode.Light -> false
        ThemeMode.System -> androidx.compose.foundation.isSystemInDarkTheme()
    }
    val restore = {
        // Everything holding the library file, a socket or TDLib must stop before a restore replaces the library.
        closing = true
        io.max.paperplay.ui.logic.LifeWork.app.launch {
            backend.services.shutdown()
            onRestore()
        }
        Unit
    }
    // Only the cover path is read here, so position ticks do not recompose the theme.
    val pb = backend.playback.collectAsState()
    val coverUri by remember { derivedStateOf { pb.value.current?.coverUri } }
    // The desktop has no wallpaper colour, so "dynamic" there follows the cover art of the playing song.
    val coverAccent = prefs.accent == "cover" || (prefs.accent == "dynamic" && !isPhone)
    val seed = if (coverAccent) io.max.paperplay.ui.app.CoverSeeds.seed(coverUri) else prefs.seed
    val reduceMotion = prefs.reduceMotion || rememberSystemReduceMotion()
    val effectiveUiStyle = io.max.paperplay.ui.app.resolveEffectiveUiStyle(prefs)
    PaperPlayTheme(dark = dark, seed = seed, dynamic = prefs.accent == "dynamic", amoled = prefs.amoled, uiStyle = effectiveUiStyle, solidOverlays = prefs.look(io.max.paperplay.ui.app.LookGroup.Overlays) != io.max.paperplay.ui.app.Look.Glass) {
        androidx.compose.runtime.CompositionLocalProvider(
            io.max.paperplay.ui.app.LocalUiPrefs provides prefs,
            io.max.paperplay.ui.theme.LocalReduceMotion provides reduceMotion,
            io.max.paperplay.ui.theme.LocalMotionTuning provides io.max.paperplay.ui.theme.MotionTuningState.current,
        ) {
            if (firstRun) {
                io.max.paperplay.ui.app.WindowTint(MaterialTheme.colorScheme.background)
                Onboarding(prefs, revisit = false, backend = backend, setPref = backend::setPref) { choice ->
                    env.setOnboarded()
                    onTourDone()
                    if (choice == OnboardingChoice.Restore) restore()
                    if (choice == OnboardingChoice.Files) backend.setFilesOnly(true)
                }
            } else {
                // "Just play my files" opens the app on the music folders, with no bot.
                if (hasCredentials || filesOnly) MainShell(backend, prefs, restore, env.open)
                else {
                    io.max.paperplay.ui.app.WindowTint(MaterialTheme.colorScheme.background)
                    SetupScreen(backend, onSaved = {}, onRestore = restore)
                }
                if (tour) Onboarding(prefs, revisit = true, backend = backend, setPref = backend::setPref) { env.showTour.value = false }
            }
            var shownNotice by remember { mutableStateOf(env.startupNotice()) }
            shownNotice?.let { msg ->
                androidx.compose.material3.AlertDialog(
                    onDismissRequest = { env.dismissStartupNotice(); shownNotice = null },
                    title = { androidx.compose.material3.Text("Data location updated") },
                    text = { androidx.compose.material3.Text(msg) },
                    confirmButton = {
                        androidx.compose.material3.TextButton(onClick = { env.dismissStartupNotice(); shownNotice = null }) {
                            androidx.compose.material3.Text("OK")
                        }
                    },
                )
            }
        }
    }
}


