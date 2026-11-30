package io.max.paperplay.ui.app

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Shuffle
import io.max.paperplay.ui.state.QueuePickBadgeUi
import io.max.paperplay.ui.state.ShuffleUi
import io.max.paperplay.ui.state.SmartShuffleModeUi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SmartShuffleUiTest {
    @Test
    fun shuffleCyclesThroughThreeStatesAndMapsIconsAndLabels() {
        assertEquals(ShuffleUi.Shuffle, nextShuffleMode(ShuffleUi.Off))
        assertEquals(ShuffleUi.Smart, nextShuffleMode(ShuffleUi.Shuffle))
        assertEquals(ShuffleUi.Off, nextShuffleMode(ShuffleUi.Smart))

        assertEquals(Icons.Rounded.Shuffle, shuffleIcon(ShuffleUi.Off))
        assertEquals(Icons.Rounded.Shuffle, shuffleIcon(ShuffleUi.Shuffle))
        assertEquals(Icons.Rounded.AutoAwesome, shuffleIcon(ShuffleUi.Smart))

        assertEquals("Off", shuffleStateDescription(ShuffleUi.Off, SmartShuffleModeUi.Flow))
        assertEquals("Shuffle on", shuffleStateDescription(ShuffleUi.Shuffle, SmartShuffleModeUi.Flow))
        assertEquals("Smart Shuffle (Flow)", shuffleStateDescription(ShuffleUi.Smart, SmartShuffleModeUi.Flow))
        assertEquals("Smart Shuffle (Rediscovery)", shuffleStateDescription(ShuffleUi.Smart, SmartShuffleModeUi.Rediscovery))

        assertEquals("Shuffle off", shuffleToastMessage(ShuffleUi.Off, SmartShuffleModeUi.Flow))
        assertEquals("Shuffle on", shuffleToastMessage(ShuffleUi.Shuffle, SmartShuffleModeUi.Flow))
        assertEquals("Smart Shuffle (Rediscovery)", shuffleToastMessage(ShuffleUi.Smart, SmartShuffleModeUi.Rediscovery))
    }

    @Test
    fun queueBadgeLabelsMatchPickKinds() {
        assertNull(queueBadgeLabel(QueuePickBadgeUi.None))
        assertEquals("Smart pick", queueBadgeLabel(QueuePickBadgeUi.Flow))
        assertEquals("Rediscovery", queueBadgeLabel(QueuePickBadgeUi.Rediscovery))
    }
}
