package io.max.paperplay.ui.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Checklist
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.CloudSync
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Forum
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.SignalCellularAlt
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import io.max.paperplay.core.sync.DeleteConfirm
import io.max.paperplay.core.sync.PeerState
import io.max.paperplay.core.sync.SyncPeer
import io.max.paperplay.core.sync.SyncProblem
import io.max.paperplay.core.sync.TelegramSync
import io.max.paperplay.core.sync.TgSyncStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlin.time.Clock

/** What the Telegram sync page shows. */
data class TgSyncUi(
    val status: TgSyncStatus = TgSyncStatus(),
    val loggedIn: Boolean = false,
    val hasChannel: Boolean = false,
    val hasPasscode: Boolean = false,
    val allowMetered: Boolean = false,
    val appVersion: String = "",
    /** The main bot reads and writes the channel instead of the own account. */
    val botMode: Boolean = false,
    val botConnected: Boolean = false,
    /** The main bot's @name, shown in bot mode. */
    val botName: String? = null,
)

/** What the page can do. Every default does nothing, so previews can use `TgSyncActions()`. */
class TgSyncActions(
    val setEnabled: (Boolean) -> Unit = {},
    val openAccount: () -> Unit = {},
    /** Returns a line to show. */
    val findChannel: suspend () -> String = { "" },
    val createChannel: suspend () -> String = { "" },
    val setPasscode: (String) -> Unit = {},
    val setAllowMetered: (Boolean) -> Unit = {},
    val syncNow: () -> Unit = {},
    val answer: (Boolean) -> Unit = {},
    val deleteAll: suspend () -> String = { "" },
    val setBotMode: (Boolean) -> Unit = {},
    /** Bot mode: the channel id or a post link; returns what is wrong, or null when set. */
    val setBotChannel: suspend (String) -> String? = { null },
)

private sealed interface TgDialog {
    data object Create : TgDialog
    data object Passcode : TgDialog
    data object Delete : TgDialog
    data object BotChannel : TgDialog
}

/** Settings > Devices > Telegram sync. */
@Composable
internal fun TelegramSyncPage(backend: CoreBackend, openAccount: () -> Unit) {
    val sync = backend.telegramSync
    val status by sync.status.collectAsState()
    val loggedIn by backend.accountLoggedIn.collectAsState()
    val botConnected by backend.services.ready.collectAsState()
    var botName by remember { mutableStateOf<String?>(null) }
    androidx.compose.runtime.LaunchedEffect(botConnected) { if (botConnected) botName = backend.services.mainBotUsername() }
    // The switches below change these; reading them again after every status change keeps the page in step.
    var tick by remember { mutableStateOf(0) }
    val ui = remember(status, loggedIn, botConnected, botName, tick) {
        TgSyncUi(
            status, loggedIn, sync.channel != null, sync.hasPasscode(), sync.allowMetered, backend.services.platform.appVersion,
            io.max.paperplay.core.sync.TgSyncKeys.botMode(backend.services.platform.settings), botConnected, botName,
        )
    }
    // Sync work outlives the page.
    val work = backend.services.scope
    val actions = remember(sync) {
        TgSyncActions(
            setEnabled = { sync.setEnabled(it); tick++ },
            openAccount = openAccount,
            findChannel = {
                runCatching { backend.findSyncChannel() }.fold(
                    { if (it == null) "No sync channel on this account yet. Create it on one device first" else "Found the sync channel" },
                    { it.message ?: "Could not look for the channel" },
                ).also { tick++ }
            },
            createChannel = {
                runCatching { backend.createSyncChannel() }.fold({ "Created the private channel PaperPlay Sync" }, { it.message ?: "Could not create the channel" })
                    .also { tick++ }
            },
            setPasscode = { sync.setPasscode(it); tick++ },
            setBotMode = { backend.services.setTelegramSyncBotMode(it); tick++ },
            setBotChannel = { input -> backend.services.setBotSyncChannel(input).also { tick++ } },
            setAllowMetered = { sync.setAllowMetered(it); tick++ },
            syncNow = { work.launch(Dispatchers.IO) { sync.syncNow() } },
            answer = { yes -> work.launch(Dispatchers.IO) { sync.answerConfirm(yes) } },
            deleteAll = {
                runCatching { sync.deleteAll() }.fold(
                    { n -> sync.setEnabled(false); "Deleted $n sync files from Telegram. Sync is off on this device" },
                    { it.message ?: "Could not delete" },
                ).also { tick++ }
            },
        )
    }
    TelegramSyncContent(ui, actions)
}

private fun ago(at: Long?): String {
    if (at == null || at <= 0) return "Never"
    val min = (Clock.System.now().toEpochMilliseconds() - at) / 60_000
    return when {
        min < 1 -> "Just now"
        min < 60 -> "$min min ago"
        min < 48 * 60 -> "${min / 60} h ago"
        else -> "${min / (24 * 60)} days ago"
    }
}

/** What travels, in one line. Each kind beyond the library has its own file and goes up only when it changed. */
internal const val SYNCED_DATA = "Favorites, plays, tags, lyrics, playlists, deleted songs, listening time for Stats, " +
    "the sound data the phone measures, so Smart Shuffle and mixes work on the computer too (at most every 6 hours, large files on Wi-Fi), " +
    "album covers you chose by hand, the list of chats you index (their songs are read again on each device), " +
    "and a few settings that suit every device: theme, colours, style, lyrics, sort order, Smart Shuffle and the index switches. The latest change wins"

private fun problemText(ui: TgSyncUi): String? = when (ui.status.problem) {
    null -> null
    SyncProblem.NotLoggedIn -> if (ui.botMode) "The bot is not connected yet" else "Not logged in. Telegram sync needs your own Telegram account, or choose Bot only"
    SyncProblem.NoChannel -> ui.status.message ?: "The sync channel is missing. Find it or create it again"
    SyncProblem.NoPasscode -> "Set the passcode on this device first"
    SyncProblem.Offline -> ui.status.message ?: "Telegram could not be reached. Trying again later"
    SyncProblem.Failed -> ui.status.message ?: "Sync failed. See the Activity log"
}

private fun peerText(p: SyncPeer, appVersion: String): String {
    val state = when (p.state) {
        PeerState.Applied -> "Synced"
        PeerState.VersionDiffers -> "Waiting: version ${p.appVersion} stores its data differently from this device ($appVersion). Update both to the same version"
        PeerState.WrongPasscode -> "Wrong passcode: its file could not be opened. Nothing was changed"
        PeerState.Damaged -> "Its file is damaged. Nothing was changed"
        PeerState.Incomplete -> "Its newest file is not complete yet"
        PeerState.NeedsConfirm -> "Waiting for your answer about deleted songs"
        PeerState.Declined -> "Its deletions were not applied"
    }
    return "Version ${p.appVersion}. Last file ${ago(p.createdAt).lowercase()}. $state"
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Buttons(content: @Composable () -> Unit) =
    FlowRow(Modifier.fillMaxWidth().padding(start = 56.dp, end = 20.dp, bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }

@Composable
internal fun TelegramSyncContent(ui: TgSyncUi, a: TgSyncActions) {
    var dialog by remember { mutableStateOf<TgDialog?>(null) }
    var note by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    fun run(block: suspend () -> String) {
        busy = true
        scope.launch { note = block(); busy = false }
    }
    val s = ui.status

    Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Text(
            "Keeps your library the same on your devices, through a private Telegram channel. Songs themselves are not copied. " +
                "The files are encrypted with a passcode you choose.",
            Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        note?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 4.dp), color = MaterialTheme.colorScheme.primary) }

        if (s.enabled) SettingsSection("Now") {
            val sum = syncSummary(s, emptyList(), kotlin.time.Clock.System.now().toEpochMilliseconds())
            val link = if (ui.botMode) {
                if (ui.botConnected) "Connected through ${ui.botName?.let { "@$it" } ?: "the bot"}" else "The bot is not connected"
            } else if (ui.loggedIn) "Connected through your account" else "Your account is not logged in"
            val (title, icon) = when (sum.light) {
                SyncLight.Syncing -> "Syncing" to Icons.Rounded.CloudSync
                SyncLight.Attention -> (if (s.problem == SyncProblem.NotLoggedIn) "Connecting" else "Needs attention") to Icons.Rounded.CloudOff
                SyncLight.Synced -> (if (s.peers.isEmpty()) "Connected" else "Connected and synced") to Icons.Rounded.CloudDone
                SyncLight.Off -> "Off" to Icons.Rounded.CloudOff
            }
            SettingsRow(title, icon = icon, subtitle = "$link. ${sum.text.removePrefix("Telegram sync: ").replaceFirstChar { it.uppercase() }}")
        }

        SettingsSection("Telegram sync") {
            SwitchRow(
                "Sync through Telegram", s.enabled, a.setEnabled, Icons.Rounded.CloudSync,
                subtitle = if (s.enabled) "On. Changes go up about 10 minutes after they are made, and when you leave the app" else "Off",
            )
            RowDivider()
            SettingsRow("What syncs", icon = Icons.Rounded.Checklist, subtitle = SYNCED_DATA)
            RowDivider()
            SettingsRow(
                "Sync with", icon = Icons.Rounded.SmartToy,
                subtitle = if (ui.botMode) "The bot only. New files are seen within 15 minutes while the app is open" else "Your own Telegram account. New files are seen at once",
            )
            Buttons {
                FilterChip(!ui.botMode, { a.setBotMode(false) }, label = { Text("Your account") })
                FilterChip(ui.botMode, { a.setBotMode(true) }, label = { Text("Bot only") })
            }
            if (!ui.botMode && !ui.loggedIn) {
                RowDivider()
                SettingsRow("Your account is not logged in", icon = Icons.Rounded.Person, subtitle = "Log in, or choose Bot only")
                Buttons { Button(a.openAccount) { Text("Log in") } }
            }
            if (ui.botMode && !ui.botConnected) {
                RowDivider()
                SettingsRow("The bot is not connected", icon = Icons.Rounded.SmartToy, subtitle = "Bot only sync starts once the bot is connected")
            }
        }

        if (ui.botMode) SettingsSection("Channel") {
            SettingsRow(
                "Sync channel", icon = Icons.Rounded.Forum,
                subtitle = if (ui.hasChannel) "Set. Use the same channel on every device. Only sync files go there"
                else "Not set. In Telegram, make a new private channel and add ${ui.botName?.let { "@$it" } ?: "your main bot"} to it as an admin " +
                    "that may post, edit and delete messages. Post any message there, then paste that post's link here. Do the same on every device",
            )
            Buttons { OutlinedButton({ dialog = TgDialog.BotChannel }, enabled = ui.botConnected && !busy) { Text(if (ui.hasChannel) "Change the channel" else "Set the channel") } }
        } else SettingsSection("Channel") {
            SettingsRow(
                "Sync channel", icon = Icons.Rounded.Forum,
                subtitle = if (ui.hasChannel) "PaperPlay Sync, a private channel on your account. Only sync files go there"
                else "Not chosen. On a second device, find the channel the first one made",
            )
            Buttons {
                OutlinedButton({ run(a.findChannel) }, enabled = ui.loggedIn && !busy) { Text("Find the channel") }
                OutlinedButton({ dialog = TgDialog.Create }, enabled = ui.loggedIn && !busy) { Text("Create the channel") }
            }
        }

        SettingsSection("Passcode") {
            SettingsRow(
                "Passcode", icon = Icons.Rounded.Key,
                subtitle = if (ui.hasPasscode) "Set on this device. Use the same one on every device" else "Not set. Sync needs it",
            ) { TextButton({ dialog = TgDialog.Passcode }) { Text(if (ui.hasPasscode) "Change" else "Set") } }
        }

        SettingsSection("Status") {
            problemText(ui)?.let { SettingsRow("Problem", icon = Icons.Rounded.ErrorOutline, subtitle = it); RowDivider() }
            s.confirm?.let { c -> ConfirmRows(c, a.answer); RowDivider() }
            if (s.waitingForWifi) { SettingsRow("Waiting for Wi-Fi", icon = Icons.Rounded.SignalCellularAlt, subtitle = "The file is large. It goes up on Wi-Fi, or allow mobile data below"); RowDivider() }
            SettingsRow("Last check", icon = Icons.Rounded.Info, subtitle = "Read from Telegram: ${ago(s.lastPull).lowercase()}. Sent: ${ago(s.lastPublish).lowercase()}")
            for (p in s.peers.sortedBy { it.name }) {
                RowDivider()
                SettingsRow(p.name.ifBlank { "Another device" }, icon = Icons.Rounded.Devices, subtitle = peerText(p, ui.appVersion))
            }
            RowDivider()
            SettingsRow("Sync now", icon = Icons.Rounded.Sync, subtitle = if (s.running) "Syncing" else "Reads the other devices' files, then sends this device's") {
                Button(a.syncNow, enabled = s.enabled && !s.running) { Text(if (s.running) "Syncing" else "Sync now") }
            }
        }

        SettingsSection("More") {
            SwitchRow(
                "Send large files on mobile data", ui.allowMetered, a.setAllowMetered, Icons.Rounded.SignalCellularAlt,
                subtitle = "Off: a file over 1 MB waits for Wi-Fi",
            )
            RowDivider()
            SettingsRow("Delete sync data from Telegram", icon = Icons.Rounded.Delete, subtitle = "Removes every sync file from the channel and turns sync off here. Your songs and library stay") {
                OutlinedButton({ dialog = TgDialog.Delete }, enabled = (if (ui.botMode) ui.botConnected else ui.loggedIn) && ui.hasChannel && !busy) { Text("Delete") }
            }
        }
    }

    when (dialog) {
        null -> {}
        TgDialog.Create -> ConfirmDialog(
            "Create the sync channel?",
            "A private channel named PaperPlay Sync is made on your Telegram account. Only PaperPlay's encrypted sync files go there; it is never read for songs. Do this on one device only; the others find it.",
            "Create", { run(a.createChannel) }, { dialog = null },
        )
        TgDialog.Delete -> ConfirmDialog(
            "Delete sync data from Telegram?",
            "Every PaperPlay sync file in the channel is deleted, for all your devices. Other posts stay. Your library on each device is not changed.",
            "Delete", { run(a.deleteAll) }, { dialog = null },
        )
        TgDialog.BotChannel -> LanTextDialog(
            "Sync channel", "Channel id or post link", "Use", { dialog = null },
            message = "A new channel used only for sync, with your bot as an admin. For example -1001234567890 or https://t.me/c/1234567890/2",
        ) { input -> a.setBotChannel(input).also { if (it == null) note = "The bot will sync through that channel" } }
        TgDialog.Passcode -> LanTextDialog(
            "Sync passcode", "Passcode", "Save", { dialog = null }, secret = true,
            message = "At least ${TelegramSync.MIN_PASSCODE} characters, the same on every device. It cannot be recovered: if you lose it, the sync files " +
                "cannot be read, and you set a new one on every device. It stays on this device and is never sent.",
        ) {
            if (it.length < TelegramSync.MIN_PASSCODE) "At least ${TelegramSync.MIN_PASSCODE} characters" else { a.setPasscode(it); note = "Passcode saved"; null }
        }
    }
}

@Composable
private fun ConfirmRows(c: DeleteConfirm, answer: (Boolean) -> Unit) {
    Column {
        SettingsRow(
            "Delete ${c.count} songs?", icon = Icons.Rounded.Delete,
            subtitle = "${c.deviceName.ifBlank { "Another device" }} deleted ${c.count} of the ${c.total} songs here. That is a lot, so nothing was removed yet",
        )
        Buttons {
            Button({ answer(true) }) { Text("Delete them here too") }
            OutlinedButton({ answer(false) }) { Text("Keep them") }
        }
    }
}

private fun sampleTgUi() = TgSyncUi(
    TgSyncStatus(
        enabled = true, lastPull = Clock.System.now().toEpochMilliseconds() - 120_000, lastPublish = Clock.System.now().toEpochMilliseconds() - 600_000,
        peers = listOf(
            SyncPeer("a", "Living room PC", "1.26.0", 1, 16, Clock.System.now().toEpochMilliseconds() - 3_600_000, PeerState.Applied),
            SyncPeer("b", "Old phone", "1.25.3", 1, 16, Clock.System.now().toEpochMilliseconds() - 86_400_000 * 3, PeerState.VersionDiffers),
        ),
        confirm = DeleteConfirm("a", "Living room PC", 1, 120, 900),
    ),
    loggedIn = true, hasChannel = true, hasPasscode = true, appVersion = "1.26.0",
)

@org.jetbrains.compose.ui.tooling.preview.Preview(name = "Telegram sync", widthDp = 390, heightDp = 1500, showBackground = true)
@Composable
private fun TelegramSyncPreview() = io.max.paperplay.ui.PreviewFrame { TelegramSyncContent(sampleTgUi(), TgSyncActions()) }

@org.jetbrains.compose.ui.tooling.preview.Preview(name = "Telegram sync dark", widthDp = 1024, heightDp = 1200, showBackground = true)
@Composable
private fun TelegramSyncDarkPreview() = io.max.paperplay.ui.PreviewFrame(dark = true) { TelegramSyncContent(sampleTgUi(), TgSyncActions()) }

@org.jetbrains.compose.ui.tooling.preview.Preview(name = "Telegram sync, logged out", widthDp = 390, heightDp = 900, showBackground = true)
@Composable
private fun TelegramSyncLoggedOutPreview() = io.max.paperplay.ui.PreviewFrame {
    TelegramSyncContent(TgSyncUi(TgSyncStatus(problem = SyncProblem.NotLoggedIn)), TgSyncActions())
}
