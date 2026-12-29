package dev.tvremotr.app.ui

import androidx.compose.ui.geometry.Offset
import dev.tvremotr.app.protocol.TvKey
import dev.tvremotr.app.ui.components.dpadKeyAt
import dev.tvremotr.app.ui.screens.isAddress
import dev.tvremotr.app.ui.screens.suggestedName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UiLogicTest {
    @Test
    fun `d-pad regions`() {
        assertEquals(TvKey.Center, dpadKeyAt(Offset(50f, 50f), 100f))
        assertEquals(TvKey.Up, dpadKeyAt(Offset(50f, 8f), 100f))
        assertEquals(TvKey.Down, dpadKeyAt(Offset(50f, 92f), 100f))
        assertEquals(TvKey.Left, dpadKeyAt(Offset(8f, 50f), 100f))
        assertEquals(TvKey.Right, dpadKeyAt(Offset(92f, 50f), 100f))
        assertEquals("corners are outside the ring", null, dpadKeyAt(Offset(2f, 2f), 100f))
    }

    @Test
    fun `addresses`() {
        for (good in listOf("192.168.1.20", "living-room.local", "fe80::1")) assertTrue(good, isAddress(good))
        for (bad in listOf("", "192.168.1", "192.168.1.300", "has space", "http://x")) assertFalse(bad, isAddress(bad))
    }

    @Test
    fun `app names from packages`() {
        assertEquals("Netflix", suggestedName("com.netflix.ninja"))
        assertEquals("Youtube", suggestedName("com.google.android.youtube.tv"))
        assertEquals("Jellyfin", suggestedName("org.jellyfin.androidtv"))
    }
}
