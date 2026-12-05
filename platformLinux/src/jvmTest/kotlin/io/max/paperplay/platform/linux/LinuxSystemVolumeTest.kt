package io.max.paperplay.platform.linux

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LinuxSystemVolumeTest {
    @Test
    fun parsesWpctlAndPactlOutputsAndFallsBackGracefully() {
        assertEquals(0.52f, LinuxSystemVolume.parseWpctlVolume("Volume: 0.52"))
        assertEquals(1.0f, LinuxSystemVolume.parseWpctlVolume("Volume: 1.00 [MUTED]"))
        assertEquals(0.65f, LinuxSystemVolume.parsePactlVolume("Volume: front-left: 42598 /  65% / -11.23 dB"))

        val vol = LinuxSystemVolume.getVolume { cmd ->
            when (cmd.first()) {
                "wpctl" -> null
                "pactl" -> "Volume: front-left: 32768 /  50% / -18.06 dB"
                else -> null
            }
        }
        assertEquals(0.50f, vol)

        assertNull(LinuxSystemVolume.getVolume { null })

        val commands = mutableListOf<List<String>>()
        assertTrue(LinuxSystemVolume.setVolume(0.75f) { cmd ->
            commands += cmd
            cmd.first() == "pactl"
        })
        assertEquals(listOf("wpctl", "set-volume", "@DEFAULT_AUDIO_SINK@", "0.75"), commands[0])
        assertEquals(listOf("pactl", "set-sink-volume", "@DEFAULT_SINK@", "75%"), commands[1])
    }
}
