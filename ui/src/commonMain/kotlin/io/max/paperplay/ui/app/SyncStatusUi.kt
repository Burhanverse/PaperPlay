package io.max.paperplay.ui.app

import io.max.paperplay.core.sync.PeerState
import io.max.paperplay.core.sync.SyncProblem
import io.max.paperplay.core.sync.TgSyncStatus

/** What the sync indicator shows: the devices linked over the network and how Telegram sync stands. */
enum class SyncLight { Off, Syncing, Synced, Attention }

data class SyncSummary(val light: SyncLight, val text: String)

/** One line per source, for the indicator's tooltip and the snackbars. Pure, so it is tested without a screen. */
fun syncSummary(tg: TgSyncStatus, lanDevices: List<String>, now: Long): SyncSummary {
    val lan = if (lanDevices.isEmpty()) null else "Connected to ${lanDevices.joinToString()}"
    if (!tg.enabled) return SyncSummary(if (lan != null) SyncLight.Synced else SyncLight.Off, lan ?: "Not connected to another device. Telegram sync is off")
    val attention = tg.problem != null || tg.confirm != null || tg.peers.any { it.state != PeerState.Applied }
    val tgLine = when {
        tg.running -> "Telegram sync: syncing now"
        tg.confirm != null -> "Telegram sync: waiting for your answer about ${tg.confirm!!.count} deleted songs"
        tg.problem == SyncProblem.NotLoggedIn -> "Telegram sync: connecting to Telegram"
        tg.problem == SyncProblem.NoChannel -> "Telegram sync: the sync channel is not set"
        tg.problem == SyncProblem.NoPasscode -> "Telegram sync: set the passcode"
        tg.problem != null -> "Telegram sync: " + (tg.message ?: "could not reach Telegram")
        tg.peers.isEmpty() -> "Telegram sync: on, no other device has synced yet"
        else -> {
            val last = maxOf(tg.lastPull ?: 0, tg.lastPublish ?: 0)
            "Telegram sync: synced with ${tg.peers.joinToString { it.name.ifBlank { "another device" } }}" +
                (if (last > 0) ", ${agoText(now - last)}" else "") +
                tg.peers.firstOrNull { it.state == PeerState.VersionDiffers }?.let { ". ${it.name} (${it.appVersion}) stores data differently: update both" }.orEmpty()
        }
    }
    val light = when { tg.running -> SyncLight.Syncing; attention -> SyncLight.Attention; else -> SyncLight.Synced }
    return SyncSummary(light, listOfNotNull(lan, tgLine).joinToString("\n"))
}

private fun agoText(ms: Long): String {
    val min = ms / 60_000
    return when { min < 1 -> "just now"; min < 60 -> "$min min ago"; min < 48 * 60 -> "${min / 60} h ago"; else -> "${min / (24 * 60)} days ago" }
}

/**
 * The snackbar for a change of [before] to [after], or null: changes another device sent arrived, a problem started, sync worked
 * again. Quiet otherwise, so a sync every few minutes says nothing.
 */
fun syncNotice(before: TgSyncStatus?, after: TgSyncStatus): String? {
    if (!after.enabled || before == null) return null
    // The problem itself, not "syncing now": a run may still be going when the problem is set.
    // Not connected yet is how every start begins; it says nothing until it lasts (the page and the cloud show it).
    if (after.problem != null && after.problem != SyncProblem.NotLoggedIn && after.problem != before.problem) return syncSummary(after.copy(running = false), emptyList(), 0).text
    if (after.problem == null && before.problem != null && after.lastPull != before.lastPull) return "Telegram sync works again"
    if (after.confirm != null && before.confirm == null) return "Telegram sync: ${after.confirm!!.deviceName} deleted ${after.confirm!!.count} songs. Open Telegram sync to answer"
    val was = before.peers.associateBy { it.id }
    val fresh = after.peers.filter { p -> p.state == PeerState.Applied && (was[p.id]?.createdAt ?: 0) < p.createdAt && was.containsKey(p.id) }
    if (fresh.isNotEmpty()) return "Synced changes from ${fresh.joinToString { it.name.ifBlank { "another device" } }}"
    val joined = after.peers.filter { it.id !in was && it.state == PeerState.Applied }
    if (joined.isNotEmpty()) return "Synced with ${joined.joinToString { it.name.ifBlank { "another device" } }}"
    return null
}
