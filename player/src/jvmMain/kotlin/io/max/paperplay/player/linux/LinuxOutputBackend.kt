package io.max.paperplay.player.linux

import io.max.paperplay.platform.linux.AudioDeviceReservation
import io.max.paperplay.platform.linux.LinuxAlsaProbe
import io.max.paperplay.platform.linux.LinuxAudioDeviceReservation
import io.max.paperplay.player.DesktopOutputDevice
import io.max.paperplay.player.OutputBackend
import java.io.File

/**
 * Linux desktop [OutputBackend]:
 * - Parses mpv `audio-device-list` JSON and deduplicates `pipewire/` / `pulse/` / `alsa/` entries
 * - Uses mpv device specs verbatim (no `wasapi/` prefix)
 * - Derives stable device keys from ALSA card IDs and USB `vendor:product` (never card index)
 * - Enumerates direct `hw:` PCMs and manages `org.freedesktop.ReserveDevice1` for bit-perfect ALSA
 */
class LinuxOutputBackend(
    private val asoundRoot: File = File("/proc/asound"),
    val reservation: AudioDeviceReservation = LinuxAudioDeviceReservation(),
) : OutputBackend {
    override val name: String = "linux"
    override val defaultDeviceLabel: String = "System default"
    override val standardOutputNote: String = "PipeWire/PulseAudio mixes sound at the sound server's rate."

    override val bitPerfectUnavailableReason: String?
        get() = if (LinuxAlsaProbe.findDirectHwDevices(asoundRoot).isEmpty()) {
            "No direct hardware audio device found"
        } else null

    @Volatile
    private var lastMpvJson: String? = null

    @Volatile
    private var cachedDevices: List<DesktopOutputDevice> = emptyList()

    @Volatile
    private var stableKeysById: Map<String, String> = emptyMap()

    override fun refreshFromMpvJson(json: String) {
        if (json == lastMpvJson) return
        lastMpvJson = json
        val cards = LinuxAlsaProbe.listCards(asoundRoot)
        val parsed = parseAndDeduplicateMpvDevices(json, cards)
        cachedDevices = parsed.devices
        stableKeysById = parsed.stableKeysById
    }

    override fun current(): DesktopOutputDevice? = all().firstOrNull()

    override fun all(): List<DesktopOutputDevice> {
        val currentJson = lastMpvJson
        if (currentJson != null && cachedDevices.isNotEmpty()) {
            return cachedDevices
        }
        val hw = LinuxAlsaProbe.findDirectHwDevices(asoundRoot)
        if (hw.isEmpty()) return emptyList()
        val devices = hw.map { d ->
            val lower = d.displayName.lowercase()
            DesktopOutputDevice(
                id = d.mpvDeviceSpec,
                name = d.displayName,
                headphones = "headphone" in lower || "dac" in lower || "usb" in lower,
                bluetooth = false,
            )
        }
        val keys = hw.associate { it.mpvDeviceSpec to "desktop:${it.stableKey}" }
        cachedDevices = devices
        stableKeysById = keys
        return devices
    }

    override fun mpvDeviceSpec(device: DesktopOutputDevice): String = device.id

    override fun stableDeviceKey(device: DesktopOutputDevice): String =
        stableKeysById[device.id] ?: "desktop:${device.id.substringAfter('/')}"

    /**
     * Resolves the direct ALSA hardware PCM matching [selectedDeviceId] (if any), falling back to the
     * first USB/analog direct PCM if [selectedDeviceId] is null or a PipeWire/Pulse sink.
     */
    fun resolveDirectAlsaDevice(selectedDeviceId: String?): LinuxAlsaProbe.DirectPcmDevice? {
        val hwDevices = LinuxAlsaProbe.findDirectHwDevices(asoundRoot)
        if (hwDevices.isEmpty()) return null
        if (!selectedDeviceId.isNullOrBlank()) {
            hwDevices.firstOrNull {
                selectedDeviceId == it.mpvDeviceSpec || selectedDeviceId == it.alsaHwId
            }?.let { return it }
            // Match PipeWire/Pulse ALSA sink name against card id when possible.
            val lowerSel = selectedDeviceId.lowercase()
            hwDevices.firstOrNull { d -> d.cardId.lowercase() in lowerSel }?.let { return it }
        }
        return hwDevices.firstOrNull { it.usbId != null } ?: hwDevices.first()
    }

    data class ParsedMpvDevices(
        val devices: List<DesktopOutputDevice>,
        val stableKeysById: Map<String, String>,
    )

    companion object {
        private val mpvPairRegex = Regex("""\{"name":"((?:[^"\\]|\\.)*)","description":"((?:[^"\\]|\\.)*)"\}""")
        private val ignoredDrivers = setOf("auto", "pipewire", "pulse", "alsa", "jack", "openal", "sdl", "sndio")
        private val ignoredAlsaPlugins = setOf(
            "alsa/lavrate", "alsa/samplerate", "alsa/speexrate", "alsa/jack", "alsa/oss",
            "alsa/pipewire", "alsa/speex", "alsa/upmix", "alsa/vdownmix",
        )

        fun parseAndDeduplicateMpvDevices(
            json: String,
            cards: List<LinuxAlsaProbe.AlsaCard> = emptyList(),
        ): ParsedMpvDevices {
            data class RawEntry(val id: String, val desc: String, val priority: Int, val dedupKey: String)

            val raw = mutableListOf<RawEntry>()
            for (m in mpvPairRegex.findAll(json)) {
                val id = unescapeJson(m.groupValues[1])
                val desc = unescapeJson(m.groupValues[2]).ifBlank { id }
                if (id in ignoredDrivers || id in ignoredAlsaPlugins) continue
                if (id.startsWith("alsa/usbstream:") || id.startsWith("alsa/sysdefault:")) continue

                val priority = when {
                    id.startsWith("pipewire/") -> 0
                    id.startsWith("pulse/") -> 1
                    id.startsWith("alsa/hw:") || id.startsWith("alsa/plughw:") -> 2
                    else -> 3
                }
                val suffix = id.substringAfter('/', id)
                val dedupKey = when {
                    id.startsWith("pipewire/") || id.startsWith("pulse/") -> "pw:$suffix"
                    else -> "raw:$id"
                }
                raw += RawEntry(id, desc, priority, dedupKey)
            }

            val bestByKey = linkedMapOf<String, RawEntry>()
            for (entry in raw) {
                val prev = bestByKey[entry.dedupKey]
                if (prev == null || entry.priority < prev.priority) {
                    bestByKey[entry.dedupKey] = entry
                }
            }

            val devices = mutableListOf<DesktopOutputDevice>()
            val keys = mutableMapOf<String, String>()
            for (entry in bestByKey.values) {
                val lower = "${entry.id} ${entry.desc}".lowercase()
                val bt = "bluez" in lower || "bluetooth" in lower || "a2dp" in lower
                val hp = "headphone" in lower || "headset" in lower || "earbud" in lower || "dac" in lower || bt
                val dev = DesktopOutputDevice(
                    id = entry.id,
                    name = entry.desc,
                    headphones = hp,
                    bluetooth = bt,
                )
                devices += dev
                val matchedCard = cards.firstOrNull { c -> c.id.lowercase() in lower }
                val stableKey = when {
                    matchedCard != null -> "desktop:${matchedCard.stableKey}:${entry.id.substringBefore('/')}"
                    entry.id.startsWith("pipewire/") || entry.id.startsWith("pulse/") ->
                        "desktop:${entry.id.substringAfter('/')}"
                    else -> "desktop:${entry.id}"
                }
                keys[entry.id] = stableKey
            }
            return ParsedMpvDevices(devices, keys)
        }

        private fun unescapeJson(s: String): String =
            s.replace("\\\"", "\"").replace("\\\\", "\\").replace("\\/", "/")
    }
}
