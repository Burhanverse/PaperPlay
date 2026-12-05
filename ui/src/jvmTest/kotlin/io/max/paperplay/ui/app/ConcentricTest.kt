package io.max.paperplay.ui.app

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals

class ConcentricTest {
    @Test
    fun innerCornerIsOuterMinusPaddingButNeverSquare() {
        assertEquals(8.dp, concentric(12.dp, 4.dp))
        assertEquals(4.dp, concentric(12.dp, 8.dp))
        // Padding as large as the corner or larger: a small corner stays, never a square one inside a round one.
        assertEquals(4.dp, concentric(12.dp, 12.dp))
        assertEquals(4.dp, concentric(16.dp, 20.dp))
    }
}
