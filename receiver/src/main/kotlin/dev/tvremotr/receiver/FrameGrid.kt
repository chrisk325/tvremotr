package dev.tvremotr.receiver

/**
 * Spaces video frames perfectly evenly, however unevenly they get drawn. Each frame takes the next
 * free slot of a fixed rhythm; slots that were missed stay empty rather than delaying the rest.
 */
class FrameGrid(private val fps: Int) {
    private var start = 0L
    private var last = -1L

    /** The time to stamp on a frame drawn at [now], or null if its slot is taken. In nanoseconds. */
    fun stamp(now: Long): Long? {
        if (last < 0) start = now
        val slot = ((now - start) * fps + SECOND / 2) / SECOND
        if (slot <= last) return null
        last = slot
        return start + slot * SECOND / fps
    }

    /** How long after [now] the next slot begins. */
    fun untilNext(now: Long): Long = (start + (last + 1) * SECOND / fps - now).coerceAtLeast(0)

    private companion object {
        const val SECOND = 1_000_000_000L
    }
}
