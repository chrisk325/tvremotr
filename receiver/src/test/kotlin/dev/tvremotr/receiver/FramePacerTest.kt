package dev.tvremotr.receiver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FramePacerTest {
    @Test
    fun `takes every frame of a 60 Hz screen`() = assertEquals(120, framesPerTwoSeconds(FramePacer(60), workMs = 5.0))

    @Test
    fun `takes every other frame at 30`() = assertEquals(60, framesPerTwoSeconds(FramePacer(30), workMs = 5.0))

    @Test
    fun `settles for a steady 30 when the encoder can't keep up`() {
        val pacer = FramePacer(60)
        framesPerTwoSeconds(pacer, workMs = 16.0)
        assertEquals(30, pacer.fps)
    }

    @Test
    fun `a single hiccup changes nothing`() {
        val pacer = FramePacer(60)
        pacer.onFrame(0, ms(80.0))
        for (i in 1..200) pacer.onFrame(ms(i * 16.7), ms(i * 16.7 + 4))
        assertEquals(60, pacer.fps)
        assertTrue(pacer.waitTime(ms(200 * 16.7 + 5)) > 0)
    }

    private fun framesPerTwoSeconds(pacer: FramePacer, workMs: Double): Int {
        var drawn = 0
        for (i in 0 until 120) {
            // Real screens are a little early or late.
            val now = ms(i * 1000 / 60.0 + if (i % 2 == 0) 0.8 else -0.8)
            if (pacer.waitTime(now) <= 0) {
                pacer.onFrame(now, now + ms(workMs))
                drawn++
            }
        }
        return drawn
    }

    private fun ms(value: Double) = (value * 1_000_000).toLong()
}
