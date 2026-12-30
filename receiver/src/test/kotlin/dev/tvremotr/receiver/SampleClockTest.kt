package dev.tvremotr.receiver

import org.junit.Assert.assertEquals
import org.junit.Test

class SampleClockTest {
    private val clock = SampleClock(48_000)

    @Test
    fun `jittery reads still give evenly spaced samples`() {
        val times = listOf(1_010, 1_035, 1_038, 1_052).map { clock.next(480, ms(it)) }
        assertEquals(listOf(1_000, 1_010, 1_020, 1_030).map(::ms), times)
    }

    @Test
    fun `an interruption doesn't leave the sound behind the picture`() {
        clock.next(480, ms(1_010))
        assertEquals(ms(3_000), clock.next(480, ms(3_010)))
        assertEquals(ms(3_010), clock.next(480, ms(3_020)))
    }

    private fun ms(value: Int) = value * 1_000_000L
}
