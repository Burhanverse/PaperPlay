package io.max.paperplay.ui.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Devices
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.LinkOff
import androidx.compose.material.icons.rounded.LockReset
import androidx.compose.material.icons.rounded.Lan
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import io.max.paperplay.core.sync.AddressState
import io.max.paperplay.core.sync.ConnectResult
import io.max.paperplay.core.sync.DiscoveredDevice
import io.max.paperplay.core.sync.KnownAddress
import io.max.paperplay.core.sync.LanDevice
import io.max.paperplay.core.sync.LanFailure
import io.max.paperplay.core.sync.LanSync
import io.max.paperplay.core.sync.PairedDevice
import io.max.paperplay.core.sync.PairingPin
import io.max.paperplay.core.sync.SyncResult
import io.max.paperplay.ui.components.AppIcon
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.time.Clock

private fun nowMs() = Clock.System.now().toEpochMilliseconds()

/** Everything the Connection page shows about local network sync. [available] is false until sync has been turned on once. */
data class LanUi(
    val available: Boolean = false,
    val listening: Boolean = false,
    val port: Int = 47872,
    val name: String = "",
    val addresses: List<String> = emptyList(),
    val connected: List<LanDevice> = emptyList(),
    val saved: List<KnownAddress> = emptyList(),
    val paired: List<PairedDevice> = emptyList(),
    val discovered: List<DiscoveredDevice> = emptyList(),
    val pin: PairingPin? = null,
    val passwordSet: Boolean = false,
    val onlyPaired: Boolean = false,
    val tokenMode: Boolean = false,
    val discoveryOn: Boolean = true,
    val scanning: Boolean = false,
    val error: String? = null,
    val remoteNow: Map<String, io.max.paperplay.core.sync.RemoteNow> = emptyMap(),
    val blockVersions: Boolean = true,
    val qr: PairingPin? = null,
)

/** A result to show as text. */
data class LanOutcome(val ok: Boolean, val text: String)

/** What the page can do. Every default does nothing, so previews can use `LanActions()`. */
class LanActions(
    val setOn: (Boolean) -> Unit = {},
    val setName: (String) -> Unit = {},
    val setDiscovery: (Boolean) -> Unit = {},
    val setOnlyPaired: (Boolean) -> Unit = {},
    val setTokenMode: (Boolean) -> Unit = {},
    val setBlockVersions: (Boolean) -> Unit = {},
    val showPin: () -> Unit = {},
    val hidePin: () -> Unit = {},
    val showQr: () -> Unit = {},
    val hideQr: () -> Unit = {},
    val connectLink: suspend (String) -> LanOutcome = { LanOutcome(true, "Connected") },
    val setPassword: (String?) -> Unit = {},
    val resetCode: () -> Unit = {},
    val unpairAll: () -> Unit = {},
    val unpair: (String) -> Unit = {},
    val removeAddress: (String) -> Unit = {},
    val disconnect: (String) -> Unit = {},
    /** Asks a linked device to "play", "pause", "next" or "previous". */
    val control: (String, String) -> Unit = { _, _ -> },
    /** Adds an address; with a device id it becomes one more address of that device. */
    val addAddress: suspend (String, String?) -> Boolean = { _, _ -> true },
    /** Changes a saved address (its key) to new text. */
    val editAddress: suspend (String, String) -> Boolean = { _, _ -> true },
    val connectPaired: suspend (String) -> LanOutcome = { LanOutcome(true, "Connected") },
    val connectCode: suspend (String, Int, String) -> LanOutcome = { _, _, _ -> LanOutcome(true, "Connected") },
    val connectToken: suspend (String, Int) -> LanOutcome = { _, _ -> LanOutcome(true, "Connected") },
    val syncNow: suspend (String) -> LanOutcome = { LanOutcome(true, "Synced") },
    val forceSync: suspend (String) -> LanOutcome = { LanOutcome(true, "Synced") },
    /** Returns how many devices answered. */
    val scan: suspend () -> Int = { 0 },
)

private fun failureText(f: LanFailure?) = when (f) {
    LanFailure.Unreachable -> "Could not reach it"
    LanFailure.Protocol -> "It did not answer like a PaperPlay device"
    LanFailure.WrongCode -> "Wrong code or password"
    LanFailure.LockedOut -> "Too many wrong codes. Try again in a few minutes"
    LanFailure.NotPaired -> "That device is not accepting new devices. On it, turn off \"Only paired devices may link\" (Settings, Connection, Pairing), then try again"
    LanFailure.BadProof -> "The other device could not prove it knows the code"
    LanFailure.OldApp -> "That device has an older app. Update both, then pair again"
    LanFailure.NotReady -> "Not ready. Check that sync is on"
    LanFailure.VersionBlocked -> "Not synced: the app versions differ. Update both, or force the sync"
    LanFailure.VersionRefused -> "Not synced: the other device blocks this version. Update both, or force the sync there"
    null -> "Failed"
}

private fun ConnectResult.outcome() = if (ok) LanOutcome(true, "Connected to ${device?.name ?: "the device"}") else LanOutcome(false, failureText(failure))
private fun SyncResult.outcome() =
    // The sync goes both ways: each side sends what it has and keeps the newer change for every song and playlist.
    if (ok) LanOutcome(true, "Synced both ways. Updated on this device: $songsChanged songs, $playlistsChanged playlists. Updated on the other: $otherChanged") else LanOutcome(false, failureText(failure))

private fun resultText(r: AddressState?) = when (r) {
    null -> "Not tried yet"
    AddressState.Connected -> "Connected"
    AddressState.Trying -> "Trying now"
    AddressState.Unreachable -> "Could not reach it"
    AddressState.Refused -> "Refused the link"
    AddressState.Seen -> "Seen on this network"
}

/** Settings > Devices > Connection, the local network part. Needs a backend; see [LanConnectionContent] for the screen itself. */
@Composable
internal fun LanConnectionPage(backend: CoreBackend) {
    var lan by remember { mutableStateOf(backend.lanSync) }
    val sync = lan
    if (sync == null) {
        LaunchedEffect(Unit) {
            while (backend.lanSync == null) delay(300)
            lan = backend.lanSync
        }
        LanConnectionContent(LanUi(), LanActions(setOn = { if (it) backend.setLanOn(true) }))
        return
    }
    val scope = rememberCoroutineScope()
    val ui = sync.collectUi()
    val actions = remember(sync) {
        LanActions(
            setOn = backend::setLanOn,
            setName = { scope.launch { sync.setDeviceName(it) } },
            setDiscovery = { scope.launch { sync.setDiscovery(it) } },
            setOnlyPaired = { scope.launch { sync.setOnlyPaired(it) } },
            setTokenMode = { scope.launch { sync.setTokenMode(it) } },
            setBlockVersions = { scope.launch { sync.setBlockVersions(it) } },
            showPin = { scope.launch { sync.showPin() } },
            hidePin = { scope.launch { sync.hidePin() } },
            showQr = { scope.launch { sync.showQr() } },
            hideQr = { scope.launch { sync.hideQr() } },
            connectLink = { sync.connectWithLink(it).outcome() },
            setPassword = { scope.launch { sync.setPassword(it) } },
            resetCode = { scope.launch { sync.resetCode() } },
            unpairAll = { scope.launch { sync.unpairAll() } },
            unpair = { scope.launch { sync.unpair(it) } },
            removeAddress = { scope.launch { sync.removeAddress(it) } },
            disconnect = { scope.launch { sync.disconnect(it) } },
            control = { id, action -> scope.launch { sync.sendControl(id, action) } },
            addAddress = { text, id -> sync.addAddress(text, null, id) },
            editAddress = { key, text -> sync.editAddress(key, text) },
            connectPaired = { sync.connect(it).outcome() },
            connectCode = { host, port, code -> sync.connectWithCode(host, port, code).outcome() },
            connectToken = { host, port -> sync.connectWithToken(host, port).outcome() },
            syncNow = { sync.syncNow(it).outcome() },
            forceSync = { sync.forceSync(it).outcome() },
            scan = { sync.scanNetwork().size },
        )
    }
    LanConnectionContent(ui, actions)
}

@Composable
private fun LanSync.collectUi(): LanUi {
    val l = this
    val listening by l.listening.collectAsState()
    val port by l.port.collectAsState()
    val name by l.deviceName.collectAsState()
    val addresses by l.localAddresses.collectAsState()
    val connected by l.connected.collectAsState()
    val saved by l.saved.collectAsState()
    val paired by l.paired.collectAsState()
    // Each announce from a nearby device only moves its "last seen" time; the page redrew everything for it, which made it lag.
    val discovered by remember(l) {
        l.discovered.map { list -> list.map { it.copy(lastSeen = 0L) } }.distinctUntilChanged()
    }.collectAsState(emptyList())
    val pin by l.pin.collectAsState()
    val passwordSet by l.passwordSet.collectAsState()
    val onlyPaired by l.onlyPaired.collectAsState()
    val tokenMode by l.tokenMode.collectAsState()
    val discoveryOn by l.discoveryOn.collectAsState()
    val scanning by l.scanning.collectAsState()
    val error by l.lastError.collectAsState()
    val remote by l.remoteNow.collectAsState()
    val blockVersions by l.blockVersions.collectAsState()
    val qr by l.qr.collectAsState()
    return LanUi(
        true, listening, port, name, addresses, connected, saved, paired, discovered, pin, passwordSet,
        onlyPaired, tokenMode, discoveryOn, scanning, error, remote, blockVersions, qr,
    )
}

private sealed interface LanDialog {
    data object ConnectAddress : LanDialog
    data object Password : LanDialog
    data object Name : LanDialog
    data class AddAddress(val deviceId: String?, val deviceName: String?) : LanDialog
    data class EditAddress(val key: String, val current: String) : LanDialog
    data object ResetCode : LanDialog
    data object UnpairAll : LanDialog
    data class Force(val device: LanDevice) : LanDialog
    data class Code(val host: String, val port: Int, val name: String) : LanDialog
}

@Composable
internal fun LanConnectionContent(ui: LanUi, a: LanActions) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var note by remember { mutableStateOf<String?>(null) }
    var syncNotes by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var syncing by remember { mutableStateOf<Set<String>>(emptySet()) }
    var dialog by remember { mutableStateOf<LanDialog?>(null) }
    val pairedIds = ui.paired.map { it.id }.toSet()
    fun runSync(id: String, how: suspend (String) -> LanOutcome) {
        syncing = syncing + id
        scope.launch {
            val r = how(id)
            syncNotes = syncNotes + (id to r.text)
            syncing = syncing - id
        }
    }

    val ctx = LanCtx(ui, a, scope, { note = it }, { dialog = it }, syncNotes, syncing, ::runSync)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        // The phone gets one column; a PC window gets two when it is wide enough: devices on the left, adding one on the right.
        val wide = !io.max.paperplay.ui.isPhone && maxWidth >= 760.dp
        Column(Modifier.fillMaxWidth().padding(bottom = 16.dp)) {
            note?.let { Text(it, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), color = MaterialTheme.colorScheme.primary) }
            ctx.topCard()
            if (!ui.available) return@Column
            if (wide) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1.3f)) { ctx.devicesCard() }
                    Column(Modifier.weight(1f)) { ctx.addDeviceCard() }
                }
            } else {
                ctx.devicesCard()
                ctx.addDeviceCard()
            }
            ctx.advancedCard(clipboard::setText)
        }
    }

    val removePassword: (@Composable () -> Unit)? =
        if (ui.passwordSet) ({ TextButton({ a.setPassword(null); dialog = null }) { Text("Remove password") } }) else null
    val useToken: (@Composable () -> Unit)? =
        if (ui.tokenMode) ({
            val c = dialog as? LanDialog.Code
            if (c != null) TextButton({ dialog = null; scope.launch { note = a.connectToken(c.host, c.port).text } }) { Text("Use the bot token instead") }
        }) else null
    when (val d = dialog) {
        null -> {}
        LanDialog.ConnectAddress -> LanTextDialog(
            "Connect to a device", "Address", "Next", { if (dialog is LanDialog.ConnectAddress) dialog = null },
            message = "The address shown on the other device, for example 192.168.1.5 or 192.168.1.5:47872. Then enter its PIN.",
        ) { text ->
            val colon = text.lastIndexOf(':')
            val host = if (colon == -1) text else text.substring(0, colon)
            val port = if (colon == -1) ui.port else text.substring(colon + 1).toIntOrNull()
            if (host.isBlank() || host.any { it.isWhitespace() || it == '/' } || port == null || port !in 1..65535) "That is not an address"
            else { dialog = LanDialog.Code(host, port, host); null }
        }
        LanDialog.Name -> LanTextDialog("Device name", "Name", "Save", { dialog = null }, initial = ui.name) { a.setName(it); null }
        is LanDialog.AddAddress -> LanTextDialog(
            if (d.deviceName != null) "Add an address of ${d.deviceName}" else "Add address", "Address", "Add", { dialog = null },
            message = if (d.deviceName != null) "Another address this device answers at, for example on your office or home network." else "For example 192.168.1.5 or 192.168.1.5:47872",
        ) { if (a.addAddress(it, d.deviceId)) null else "That is not an address" }
        is LanDialog.EditAddress -> LanTextDialog(
            "Edit address", "Address", "Save", { dialog = null }, initial = d.current,
            message = "For example 192.168.1.5 or 192.168.1.5:47872",
        ) { if (a.editAddress(d.key, it)) null else "That is not an address" }
        LanDialog.Password -> LanTextDialog(
            "Password", "New password", "Save", { dialog = null }, secret = true,
            message = "At least 6 characters. A new device can enter it instead of a PIN.",
            extra = removePassword,
        ) { if (it.length < 6) "At least 6 characters" else { a.setPassword(it); null } }
        LanDialog.ResetCode -> ConfirmDialog(
            "Reset code", "The PIN and the password stop working and wrong code lockouts are cleared. Paired devices stay paired.", "Reset",
            { a.resetCode(); note = "Code reset" }, { dialog = null },
        )
        LanDialog.UnpairAll -> ConfirmDialog(
            "Unpair all", "Every paired device is forgotten and needs a code to link again.", "Unpair all",
            { a.unpairAll(); note = "All devices unpaired" }, { dialog = null },
        )
        is LanDialog.Force -> ConfirmDialog(
            "Force sync with ${d.device.name}?",
            "It runs ${d.device.appVersion ?: "an older version"}. Another version can send wrong data, and what it changes here stays. " +
                "It may then sync until the two disconnect.",
            "Force sync", { runSync(d.device.id, a.forceSync) }, { dialog = null },
        )
        is LanDialog.Code -> LanTextDialog(
            "Connect to ${d.name}", "PIN or password", "Connect", { dialog = null }, secret = true,
            message = "Enter the PIN shown on ${d.name}, or its password.",
            extra = useToken,
        ) { code ->
            val r = a.connectCode(d.host, d.port, code)
            if (r.ok) note = r.text
            if (r.ok) null else r.text
        }
    }
}


/** What the page's parts need from [LanConnectionContent]: the data, the actions, and the page's own note, dialog and sync state. */
private class LanCtx(
    val ui: LanUi, val a: LanActions, val scope: CoroutineScope, val setNote: (String?) -> Unit, val open: (LanDialog) -> Unit,
    val syncNotes: Map<String, String>, val syncing: Set<String>, val runSync: (String, suspend (String) -> LanOutcome) -> Unit,
)

@Composable
private fun LanCtx.topCard() {
    LanCard("Sync on this network") {
        SwitchRow(
            "Sync with nearby devices", ui.listening, a.setOn, Icons.Rounded.Wifi,
            subtitle = ui.error ?: if (ui.listening) "On. Other PaperPlay devices on this Wi-Fi can find this one" else "Off",
        )
        if (ui.available) SettingsRow("This device is called", icon = Icons.Rounded.Devices, subtitle = ui.name.ifBlank { "Not set" }) {
            TextButton({ open(LanDialog.Name) }) { Text("Rename") }
        }
    }
}

/** One device, whichever way this one knows it. */
private class DeviceEntry(
    val id: String?, val name: String, val desktop: Boolean?, val connected: LanDevice?, val paired: Boolean, val host: String?, val port: Int,
)

/** Connected, paired, found nearby and saved devices are one list: a device appears once, with what can be done with it now. */
private fun LanUi.deviceEntries(): List<DeviceEntry> {
    val out = ArrayList<DeviceEntry>()
    val seen = HashSet<String>()
    val pairedIds = paired.map { it.id }.toSet()
    for (d in connected) if (seen.add(d.id)) out += DeviceEntry(d.id, d.name, d.desktop, d, d.id in pairedIds, d.host, d.port)
    for (p in paired) if (seen.add(p.id)) {
        val near = discovered.firstOrNull { it.id == p.id }
        val addr = saved.firstOrNull { it.deviceId == p.id }
        out += DeviceEntry(p.id, p.name, near?.desktop, null, true, near?.host ?: addr?.host, near?.port ?: addr?.port ?: 47872)
    }
    for (d in discovered) if (seen.add(d.id)) out += DeviceEntry(d.id, d.name, d.desktop, null, false, d.host, d.port)
    for (k in saved) if (k.deviceId == null || k.deviceId !in seen) {
        if (k.deviceId != null) seen.add(k.deviceId!!)
        out += DeviceEntry(k.deviceId, k.name ?: k.host, null, null, false, k.host, k.port)
    }
    return out
}

@Composable
private fun LanCtx.devicesCard() {
    val list = ui.deviceEntries()
    LanCard("Your devices") {
        if (list.isEmpty()) SettingsRow("No devices yet", icon = Icons.Rounded.Info, subtitle = "Add one with the box ${if (io.max.paperplay.ui.isPhone) "below" else "on the right"}. Devices found on this network show up here too")
        for (e in list) {
            val kind = when (e.desktop) { true -> "PC"; false -> "Phone"; null -> null }
            val c = e.connected
            if (c != null) {
                ConnectedRow(
                    c, syncNotes[c.id], c.id in syncing,
                    onSync = { runSync(c.id, a.syncNow) },
                    onForce = { open(LanDialog.Force(c)) },
                    onDisconnect = { a.disconnect(c.id) },
                    now = ui.remoteNow[c.id],
                    onControl = { action -> a.control(c.id, action) },
                    onUnpair = if (e.paired) ({ a.unpair(c.id) }) else null,
                )
            } else if (e.paired && e.id != null) {
                SettingsRow(e.name, icon = Icons.Rounded.Devices, subtitle = listOfNotNull(kind, "Paired, not connected").joinToString(". ")) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button({ scope.launch { setNote(a.connectPaired(e.id).text) } }) { Text("Connect") }
                        IconButton({ a.unpair(e.id) }) { AppIcon(Icons.Rounded.LinkOff, "Unpair ${e.name}") }
                    }
                }
            } else {
                SettingsRow(e.name, icon = Icons.Rounded.Devices, subtitle = listOfNotNull(kind, "Not paired yet").joinToString(". ")) {
                    if (e.host != null) Button({ open(LanDialog.Code(e.host, e.port, e.name)) }) { Text("Pair") }
                }
            }
        }
    }
}

@Composable
private fun LanCtx.addDeviceCard() {
    LanCard("Add a device") {
        val scan = io.max.paperplay.ui.rememberQrScanner { text ->
            scope.launch { setNote(if (text.startsWith("paperplay://pair?")) a.connectLink(text).text else "That is not a PaperPlay pairing code") }
        }
        if (scan != null) SettingsRow(
            "Scan a QR code", icon = Icons.Rounded.Key, onClick = scan,
            subtitle = "Point the camera at the code shown on the other device. Easiest",
        )
        CodePanel(ui, a)
        SettingsRow("Type an address", icon = Icons.Rounded.Lan, onClick = { open(LanDialog.ConnectAddress) }, subtitle = "For a device that does not show up above")
    }
}

/** "Show a code": the QR code and the PIN together, with the seconds left. Either one links the other device once. */
@Composable
private fun CodePanel(ui: LanUi, a: LanActions) {
    var now by remember { mutableStateOf(nowMs()) }
    val live = ui.qr != null || ui.pin != null
    LaunchedEffect(live) { while (live) { now = nowMs(); delay(1000) } }
    if (!live) {
        SettingsRow(
            "Show a code", icon = Icons.Rounded.Key,
            subtitle = "A QR code and a PIN for the other device. It works once, for two minutes",
            onClick = { a.showQr(); if (!ui.onlyPaired) a.showPin() },
        )
        return
    }
    val left = ((ui.qr ?: ui.pin)!!.expiresAt - now).div(1000).coerceAtLeast(0)
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ui.qr?.let { QrView(it.code) }
        ui.pin?.let {
            Text(it.code.chunked(3).joinToString(" "), style = MaterialTheme.typography.headlineMedium)
            Text("Or type this PIN on the other device", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (ui.onlyPaired) Text(
            "\"Only paired devices may link\" is on, so a typed PIN is refused. Use the QR code.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text("Expires in $left s", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedButton({ a.hideQr(); a.hidePin() }) { Text("Hide") }
    }
}

/** Everything most people never touch, in one fold. */
@Composable
private fun LanCtx.advancedCard(copy: (AnnotatedString) -> Unit) {
    val groupsList = ui.saved.groupBy { it.deviceId ?: it.name?.let { n -> "name:$n" } ?: "addr:${it.key}" }
    val pairedIds = ui.paired.map { it.id }.toSet()
    LanFold("Advanced", "Lock, password, versions, addresses", Icons.Rounded.Lock) {
        SwitchRow(
            "Only paired devices may link", ui.onlyPaired, a.setOnlyPaired, Icons.Rounded.Lock,
            subtitle = "No new device can link with a PIN, password or the bot token. Paired devices still can, and a QR code shown here can let one new device in",
        )
        SettingsRow(
            "Password", icon = Icons.Rounded.Key, onClick = { open(LanDialog.Password) },
            subtitle = if (ui.passwordSet) "A password is set. A new device can use it instead of a PIN" else "No password set",
        )
        SettingsRow("Reset codes", icon = Icons.Rounded.LockReset, subtitle = "Makes the PIN, QR code and password stop working. Paired devices stay paired") {
            OutlinedButton({ open(LanDialog.ResetCode) }) { Text("Reset") }
        }
        SwitchRow(
            "Wait when app versions differ", ui.blockVersions, a.setBlockVersions, Icons.Rounded.Sync,
            subtitle = "Nothing is taken from or given to a device with another app version, until both match. Playing and controls still work",
        )
        SwitchRow(
            "Find devices automatically", ui.discoveryOn, a.setDiscovery, Icons.Rounded.Search,
            subtitle = "Announces this device and listens for others on the network",
        )
        SettingsRow(
            "Scan this network", icon = Icons.Rounded.Wifi, enabled = !ui.scanning,
            subtitle = if (ui.scanning) "Scanning this network"
            else "Tries every address once, for when a device moved and isn't announcing. Network monitoring on shared networks may notice this.",
            onClick = { scope.launch { val n = a.scan(); setNote(if (n == 0) "Scan finished. No devices answered" else "Scan finished. $n answered") } },
        ) { if (ui.scanning) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp) }
        SwitchRow(
            "Only devices with my bot token", ui.tokenMode, a.setTokenMode, Icons.Rounded.Key,
            subtitle = "A device with the same bot token can link without a code. The token itself is never sent",
        )
        SectionLabel("This device's addresses")
        if (ui.addresses.isEmpty()) SettingsRow("No network address", icon = Icons.Rounded.Wifi, subtitle = "Join a Wi-Fi or wired network to be found by other devices")
        for (addr in ui.addresses) {
            SettingsRow("$addr:${ui.port}", icon = Icons.Rounded.Lan, subtitle = "Type this on the other device") {
                IconButton({ copy(AnnotatedString("$addr:${ui.port}")); setNote("Copied $addr:${ui.port}") }) { AppIcon(Icons.Rounded.ContentCopy, "Copy address") }
            }
        }
        SectionLabel("Saved addresses")
        if (groupsList.isEmpty()) SettingsRow("No saved addresses", icon = Icons.Rounded.Info, subtitle = "Add the address of a device to connect to it")
        for ((_, list) in groupsList) {
            val id = list.firstNotNullOfOrNull { it.deviceId }
            val title = id?.let { i -> ui.paired.firstOrNull { it.id == i }?.name ?: ui.connected.firstOrNull { it.id == i }?.name }
                ?: list.firstNotNullOfOrNull { it.name } ?: list.first().host
            val isConnected = id != null && ui.connected.any { it.id == id }
            DeviceGroup(
                title, list, isConnected, id != null && id in pairedIds,
                onConnect = {
                    if (id != null && id in pairedIds) scope.launch { setNote(a.connectPaired(id).text) }
                    else open(LanDialog.Code(list.first().host, list.first().port, title))
                },
                onEdit = { key -> open(LanDialog.EditAddress(key, key)) },
                onDelete = { key -> a.removeAddress(key) },
                onAdd = { open(LanDialog.AddAddress(id, title)) },
            )
        }
        OutlinedButton({ open(LanDialog.AddAddress(null, null)) }, Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) {
            AppIcon(Icons.Rounded.Add, null, Modifier.padding(end = 8.dp))
            Text("Add a device address")
        }
        SettingsRow("Unpair all", icon = Icons.Rounded.LinkOff, subtitle = if (ui.paired.isEmpty()) "No paired devices" else "${ui.paired.size} paired devices will need a code again") {
            OutlinedButton({ open(LanDialog.UnpairAll) }, enabled = ui.paired.isNotEmpty()) { Text("Unpair all") }
        }
        SettingsRow("Encryption is always on", icon = Icons.Rounded.Lock, subtitle = "Every connection is encrypted and can't be turned off. X25519 key exchange, AES-256-GCM, new keys each time.")
    }
}

/** A titled rounded group of rows, the card style of the settings pages. */
@Composable
internal fun LanCard(title: String, content: @Composable ColumnScope.() -> Unit) = SettingsSection(title, content = content)

/** A section that starts folded: the setup parts most people never change stay out of the way (and off the screen's work). */
@Composable
private fun LanFold(title: String, subtitle: String, icon: androidx.compose.ui.graphics.vector.ImageVector, content: @Composable ColumnScope.() -> Unit) {
    var open by remember { mutableStateOf(false) }
    SettingsSection(null) {
        SettingsRow(title, icon = icon, subtitle = subtitle, onClick = { open = !open }) {
            AppIcon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, if (open) "Close" else "Open")
        }
        androidx.compose.animation.AnimatedVisibility(open) { Column { RowDivider(); content() } }
    }
}

/** "Show a PIN" row; while a PIN is live it shows the digits, the seconds left and a Hide button. */
@Composable
internal fun PinRow(pin: PairingPin?, onShow: () -> Unit, onHide: () -> Unit) {
    var now by remember { mutableStateOf(nowMs()) }
    LaunchedEffect(pin) {
        while (pin != null) { now = nowMs(); delay(1000) }
    }
    val left = pin?.let { ((it.expiresAt - now) / 1000).coerceAtLeast(0) }
    if (pin == null || left == null || left == 0L) {
        SettingsRow("Show a PIN", icon = Icons.Rounded.Key, subtitle = "A 6 digit code for a new device. It works once, for two minutes", onClick = onShow)
    } else {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(pin.code.chunked(3).joinToString(" "), style = MaterialTheme.typography.headlineMedium)
                Text("Enter it on the other device. Expires in $left s", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onHide) { Text("Hide") }
        }
    }
}

/** "Show a QR code" row; while it is live it draws the code, the seconds left and a Hide button. */
@Composable
internal fun QrRow(qr: PairingPin?, onShow: () -> Unit, onHide: () -> Unit) {
    var now by remember { mutableStateOf(nowMs()) }
    LaunchedEffect(qr) {
        while (qr != null) { now = nowMs(); delay(1000) }
    }
    val left = qr?.let { ((it.expiresAt - now) / 1000).coerceAtLeast(0) }
    if (qr == null || left == null || left == 0L) {
        SettingsRow("Show a QR code", icon = Icons.Rounded.Key, subtitle = "Scan it on another device to pair. It works once, for two minutes, even if only paired devices may link", onClick = onShow)
    } else {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                QrView(qr.code)
                Text("Scan it with the other device. Expires in $left s", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onHide) { Text("Hide") }
        }
    }
}

@Composable
internal fun ConnectedRow(
    d: LanDevice, syncNote: String?, syncing: Boolean, onSync: () -> Unit, onDisconnect: () -> Unit,
    now: io.max.paperplay.core.sync.RemoteNow? = null, onControl: ((String) -> Unit)? = null, onForce: () -> Unit = {},
    onUnpair: (() -> Unit)? = null,
) {
    Column {
        SettingsRow(
            d.name, icon = Icons.Rounded.Devices,
            subtitle = "${d.host}:${d.port}. ${if (d.desktop) "PC" else "Phone"}. ${if (d.paired) "Paired" else "Linked with the bot token"}. ${d.appVersion?.let { "Version $it" } ?: "Older version"}",
        )
        // What that device is playing, with its own controls. Only a paired device accepts them.
        if (onControl != null && d.paired) Row(Modifier.padding(start = 56.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(now?.title ?: "Nothing playing", maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                now?.artist?.let { Text(it, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            IconButton({ onControl("previous") }) { AppIcon(Icons.Rounded.SkipPrevious, "Previous on ${d.name}") }
            IconButton({ onControl(if (now?.playing == true) "pause" else "play") }) { AppIcon(if (now?.playing == true) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (now?.playing == true) "Pause on ${d.name}" else "Play on ${d.name}") }
            IconButton({ onControl("next") }) { AppIcon(Icons.Rounded.SkipNext, "Next on ${d.name}") }
        }
        Row(Modifier.padding(start = 56.dp, end = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (d.syncBlocked) OutlinedButton(onForce, enabled = !syncing) { Text(if (syncing) "Syncing" else "Force sync") }
            else Button(onSync, enabled = !syncing) { Text(if (syncing) "Syncing" else "Sync now") }
            TextButton(onDisconnect) { Text("Disconnect") }
            if (onUnpair != null) TextButton(onUnpair) { Text("Unpair", color = MaterialTheme.colorScheme.error) }
        }
        val state = if (d.syncBlocked) failureText(LanFailure.VersionBlocked) else if (d.syncRefused) failureText(LanFailure.VersionRefused) else null
        (state ?: syncNote)?.let { Text(it, Modifier.padding(start = 56.dp, end = 20.dp, top = 4.dp), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

/** One device with all its saved addresses, each of which can be edited or deleted, and a way to add another. */
@Composable
private fun DeviceGroup(
    title: String, addresses: List<KnownAddress>, connected: Boolean, paired: Boolean,
    onConnect: () -> Unit, onEdit: (String) -> Unit, onDelete: (String) -> Unit, onAdd: () -> Unit,
) {
    Column(Modifier.padding(bottom = 8.dp)) {
        SettingsRow(
            title, icon = Icons.Rounded.Devices,
            subtitle = if (connected) "Connected" else if (paired) "Paired, not connected" else "Not paired yet",
        ) { Button(onConnect, enabled = !connected) { Text(if (connected) "Connected" else "Connect") } }
        // The addresses sit in a dropdown: closed it shows the first one and how many there are.
        var open by remember { mutableStateOf(false) }
        if (addresses.isNotEmpty()) Row(
            Modifier.fillMaxWidth().clickable { open = !open }.padding(start = 56.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    if (open) "Addresses (${addresses.size})" else "${addresses.first().host}:${addresses.first().port}",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    if (open) "Tap to close" else "${resultText(addresses.first().lastResult)}${if (addresses.size > 1) ". ${addresses.size - 1} more" else ""}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            AppIcon(if (open) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown, if (open) "Hide addresses" else "Show addresses")
        }
        val reduce = io.max.paperplay.ui.theme.LocalReduceMotion.current
        androidx.compose.animation.AnimatedVisibility(
            visible = open,
            enter = expandSectionEnter(reduce),
            exit = expandSectionExit(reduce),
        ) {
            Column {
                for (k in addresses) {
                    Row(Modifier.padding(start = 56.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("${k.host}:${k.port}", style = MaterialTheme.typography.bodyMedium)
                            Text(resultText(k.lastResult), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        IconButton({ onEdit(k.key) }) { AppIcon(Icons.Rounded.Edit, "Edit address ${k.host}") }
                        IconButton({ onDelete(k.key) }) { AppIcon(Icons.Rounded.Delete, "Delete address ${k.host}") }
                    }
                }
                TextButton(onAdd, Modifier.padding(start = 48.dp)) { Text("Add an address of $title") }
            }
        }
        if (addresses.isEmpty()) TextButton(onAdd, Modifier.padding(start = 48.dp)) { Text("Add an address of $title") }
    }
}

@Composable
internal fun SavedRow(k: KnownAddress, onConnect: () -> Unit, onDelete: () -> Unit) {
    Column {
        SettingsRow(k.name ?: k.host, subtitle = "${k.host}:${k.port}. ${resultText(k.lastResult)}")
        Row(Modifier.padding(start = 20.dp, end = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onConnect) { Text("Connect") }
            OutlinedButton(onDelete) { Text("Delete") }
        }
    }
}

/** One text field in a dialog. [onSubmit] returns an error to show, or null to close. */
@Composable
internal fun LanTextDialog(
    title: String, label: String, action: String, onDismiss: () -> Unit,
    initial: String = "", secret: Boolean = false, message: String? = null, extra: (@Composable () -> Unit)? = null,
    onSubmit: suspend (String) -> String?,
) {
    var text by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = overlayRim(appShape(28.dp, CornerArea.Dialogs)), shape = appShape(28.dp, CornerArea.Dialogs), containerColor = overlayColor(),
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                message?.let { Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                OutlinedTextField(
                    text, { text = it; error = null }, Modifier.fillMaxWidth(), label = { Text(label) }, singleLine = true, isError = error != null,
                    visualTransformation = if (secret) PasswordVisualTransformation() else VisualTransformation.None,
                )
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                extra?.invoke()
            }
        },
        confirmButton = {
            TextButton({
                busy = true
                scope.launch {
                    val e = onSubmit(if (secret) text else text.trim())
                    busy = false
                    if (e == null) onDismiss() else error = e
                }
            }, enabled = text.isNotBlank() && !busy) { Text(if (busy) "Working" else action) }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

private val sampleDevice = LanDevice("a", "Living room PC", true, "192.168.1.20", 47872, true, 0)

private fun sampleUi() = LanUi(
    available = true, listening = true, name = "Pixel", addresses = listOf("192.168.1.42"),
    connected = listOf(sampleDevice),
    saved = listOf(
        KnownAddress("192.168.1.20", 47872, "Living room PC", "a", 0, AddressState.Connected, 0),
        KnownAddress("192.168.1.77", 47872, null, null, 0, null, 0),
    ),
    paired = listOf(PairedDevice("a", "Living room PC", "key", 0)),
    discovered = listOf(DiscoveredDevice("b", "Laptop", true, "192.168.1.31", 47872, 0, false)),
    pin = PairingPin("482913", nowMs() + 90_000),
    passwordSet = true,
)

@org.jetbrains.compose.ui.tooling.preview.Preview(name = "Connection", widthDp = 390, heightDp = 1800, showBackground = true)
@Composable
private fun LanConnectionPreview() = io.max.paperplay.ui.PreviewFrame { LanConnectionContent(sampleUi(), LanActions()) }

@org.jetbrains.compose.ui.tooling.preview.Preview(name = "Connection off", widthDp = 390, heightDp = 300, showBackground = true)
@Composable
private fun LanConnectionOffPreview() = io.max.paperplay.ui.PreviewFrame { LanConnectionContent(LanUi(), LanActions()) }

@org.jetbrains.compose.ui.tooling.preview.Preview(name = "Connection empty", widthDp = 390, heightDp = 1400, showBackground = true)
@Composable
private fun LanConnectionEmptyPreview() = io.max.paperplay.ui.PreviewFrame { LanConnectionContent(LanUi(available = true, name = "Pixel", scanning = true), LanActions()) }

@org.jetbrains.compose.ui.tooling.preview.Preview(name = "Lan card", widthDp = 390, heightDp = 200, showBackground = true)
@Composable
private fun LanCardPreview() = io.max.paperplay.ui.PreviewFrame { LanCard("Card") { SettingsRow("Row", subtitle = "Subtitle") } }

@org.jetbrains.compose.ui.tooling.preview.Preview(name = "Pin row", widthDp = 390, heightDp = 200, showBackground = true)
@Composable
private fun PinRowPreview() = io.max.paperplay.ui.PreviewFrame {
    Column {
        PinRow(PairingPin("482913", nowMs() + 90_000), {}, {})
        PinRow(null, {}, {})
    }
}

@org.jetbrains.compose.ui.tooling.preview.Preview(name = "Connected row", widthDp = 390, heightDp = 220, showBackground = true)
@Composable
private fun ConnectedRowPreview() = io.max.paperplay.ui.PreviewFrame { ConnectedRow(sampleDevice, "Synced both ways. Updated on this device: 3 songs, 0 playlists. Updated on the other: 1", false, {}, {}) }

@org.jetbrains.compose.ui.tooling.preview.Preview(name = "Connected row, blocked", widthDp = 390, heightDp = 220, showBackground = true)
@Composable
private fun ConnectedRowBlockedPreview() = io.max.paperplay.ui.PreviewFrame { ConnectedRow(sampleDevice.copy(syncBlocked = true), null, false, {}, {}) }

@org.jetbrains.compose.ui.tooling.preview.Preview(name = "Saved row", widthDp = 390, heightDp = 200, showBackground = true)
@Composable
private fun SavedRowPreview() = io.max.paperplay.ui.PreviewFrame { SavedRow(KnownAddress("192.168.1.77", 47872), {}, {}) }

@org.jetbrains.compose.ui.tooling.preview.Preview(name = "Text dialog", widthDp = 390, heightDp = 400, showBackground = true)
@Composable
private fun LanTextDialogPreview() = io.max.paperplay.ui.PreviewFrame {
    LanTextDialog("Add address", "Address", "Add", {}, message = "For example 192.168.1.5") { null }
}
