package dev.tvremotr.media

/** Gives audio samples their place in time: evenly spaced, but catching up after gaps. */
internal class SampleClock(private val rate: Int) {
    private var start = Long.MIN_VALUE
    private var frames = 0L

    /** Call when [count] frames were read at [now]; returns when the first of them was heard. In nanoseconds. */
    fun next(count: Int, now: Long): Long {
        val length = nanos(count.toLong())
        if (start == Long.MIN_VALUE) start = now - length
        val late = now - (start + nanos(frames) + length)
        if (late > MAX_GAP) start += late
        return (start + nanos(frames)).also { frames += count }
    }

    private fun nanos(frames: Long) = frames * 1_000_000_000 / rate

    private companion object {
        /** Reads are jittery; only a real interruption takes this long. */
        const val MAX_GAP = 250_000_000L
    }
}
