package dev.tvremotr.receiver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FrameGridTest {
    private val grid = FrameGrid(60)

    @Test
    fun `an uneven 60 Hz screen gives perfectly even frames`() {
        val stamps = (0 until 600).mapNotNull {
            grid.stamp(ms(5_000 + it * 1000 / 60.0 + if (it % 2 == 0) 0.0 else 4.0))
        }
        assertEquals("every frame is kept", 600, stamps.size)
        val gaps = stamps.zipWithNext { a, b -> b - a }
        assertTrue(gaps.all { it in 16_666_666..16_666_667 })
    }

    @Test
    fun `a faster screen is brought down to 60`() =
        assertEquals(60, (0 until 120).count { grid.stamp(ms(it * 1000 / 120.0 + 0.1)) != null })

    @Test
    fun `a hiccup leaves a gap instead of slowing the video down`() {
        grid.stamp(0)
        assertEquals(ms(100.0), grid.stamp(ms(101.0)))
        assertNull("the slot is taken", grid.stamp(ms(102.0)))
        assertEquals(116_666_666L, grid.stamp(ms(117.0)))
    }

    @Test
    fun `tells how long to wait`() {
        grid.stamp(0)
        assertEquals(6_666_666L, grid.untilNext(ms(10.0)))
        assertEquals(0L, grid.untilNext(ms(40.0)))
    }

    private fun ms(value: Double) = (value * 1_000_000).toLong()
}
