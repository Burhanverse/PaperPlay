package io.max.paperplay.ui.app

import io.max.paperplay.player.NO_AUDIO_ENGINE_MESSAGE
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class StatusToastErrorTest {
    @Test
    fun playbackErrorTakesPriorityInStatusToastForDefaultAndModernStyles() {
        val conn = ConnectionUi(hasCredentials = false, state = "", ready = false, error = null)
        assertNull(statusToastText(conn, scan = null, songCount = 0, playbackError = null))

        val text = statusToastText(conn, scan = null, songCount = 0, playbackError = NO_AUDIO_ENGINE_MESSAGE)
        assertEquals("No audio engine found. Install mpv (libmpv2) or VLC.", text)

        // Even while connecting to Telegram, the missing-engine error remains visible
        val connecting = ConnectionUi(hasCredentials = true, state = "authorizationStateWaitTdlibParameters", ready = false)
        assertEquals(NO_AUDIO_ENGINE_MESSAGE, statusToastText(connecting, scan = null, songCount = 1, playbackError = NO_AUDIO_ENGINE_MESSAGE))
    }
}
