package io.max.paperplay.compose

import android.content.Context
import android.os.Build
import app.cash.sqldelight.db.SqlDriver
import io.max.paperplay.core.app.BackedSecrets
import io.max.paperplay.core.app.BackedSettings
import io.max.paperplay.core.app.Platform
import io.max.paperplay.core.app.SecretStore
import io.max.paperplay.core.app.Settings
import io.max.paperplay.core.backup.androidSecretStore
import io.max.paperplay.core.db.libraryDriver
import io.max.paperplay.core.telegram.TdJsonNative
import io.max.paperplay.core.telegram.TdNative
import io.max.paperplay.player.PlayerEngine
import io.max.paperplay.player.createPlayerEngine
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import java.io.File
import java.util.concurrent.Executors

/** Library, TDLib state and secrets all live under the app's private files folder. */
class AndroidPlatform(private val context: Context) : Platform {
    private val store = androidSecretStore(File(context.filesDir, "secrets"))

    override val dataDir: String = context.filesDir.path.replace(File.separatorChar, '/')
    override val secrets: SecretStore = BackedSecrets(store)
    override val settings: Settings = BackedSettings(store)
    override val native: TdNative = TdJsonNative
    override val receiveDispatcher: CoroutineDispatcher =
        Executors.newSingleThreadExecutor { Thread(it, "td-receive").apply { isDaemon = true } }.asCoroutineDispatcher()

    override fun openDriver(path: String): SqlDriver = libraryDriver(context, path)
    override fun createPlayer(): PlayerEngine = createPlayerEngine()
    override val deviceModel: String get() = Build.MODEL
    // The name set under About phone ("Max's Nothing Phone"); the model when it is not set.
    override val deviceName: String get() = runCatching { android.provider.Settings.Global.getString(context.contentResolver, "device_name") }.getOrNull()
        ?.takeIf { it.isNotBlank() } ?: Build.MODEL
    override val updatePlatform = io.max.paperplay.core.update.UpdatePlatform.Android
    override val updateInstaller: io.max.paperplay.core.update.UpdateInstaller = io.max.paperplay.compose.update.AndroidUpdateInstaller(
        context,
        wantsShizuku = { settings.get("update_installer") == "shizuku" },
        chooseSystem = { settings.put("update_installer", "system") },
    )
    override val appVersion: String = context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "dev"

    override fun deleteAllData() {
        // The data folder holds the library, TDLib, covers, cached songs, secrets and settings; the cache folder holds copies made for uploads and updates.
        context.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
        // Songs kept on the SD card are in this app's own folder there.
        songPlaces().forEach { p -> File(p.path).listFiles()?.forEach { it.deleteRecursively() } }
        context.getSharedPreferences("permission_checker", Context.MODE_PRIVATE).edit().clear().apply()
    }

    // This app's folder on each mounted removable card; Android lets the app read, write and delete there without asking.
    override fun songPlaces(): List<io.max.paperplay.core.app.SongPlace> = context.getExternalFilesDirs(null).filterNotNull().filter {
        runCatching {
            android.os.Environment.isExternalStorageRemovable(it) &&
                android.os.Environment.getExternalStorageState(it) == android.os.Environment.MEDIA_MOUNTED
        }.getOrDefault(false)
    }.map { io.max.paperplay.core.app.SongPlace("SD card", it.path.replace(File.separatorChar, '/')) }

    override fun canRunBackground(): Boolean = runCatching {
        val battery = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val charging = (battery?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val unmetered = !cm.isActiveNetworkMetered
        (MainActivity.foreground || charging) && unmetered
    }.getOrDefault(true)

    override fun meteredNetwork(): Boolean = runCatching {
        (context.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager).isActiveNetworkMetered
    }.getOrDefault(false)

    // Measuring songs decodes each one in full: measured at about a third of a core while it ran beside playback.
    override fun canRunHeavy(): Boolean = runCatching {
        val battery = context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        (battery?.getIntExtra(android.os.BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    }.getOrDefault(false)
}
