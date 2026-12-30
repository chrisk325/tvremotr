package dev.tvremotr.receiver

/**
 * Decides when the next video frame is due. Aims for [fps], but settles for 30 when the encoder
 * keeps falling behind: an even 30 looks smooth, a 60 that stutters doesn't.
 */
class FramePacer(fps: Int) {
    var fps = fps
        private set

    private var lastFrame = Long.MIN_VALUE / 2
    private var frames = 0
    private var slowFrames = 0

    /** How long to wait before drawing at time [now], in nanoseconds; 0 or less means right away. */
    fun waitTime(now: Long): Long = SECOND / fps - SLACK - (now - lastFrame)

    /** Records a frame that was drawn at [start] and handed to the encoder by [end]. */
    fun onFrame(start: Long, end: Long) {
        lastFrame = start
        if (fps <= STEADY_FPS) return
        frames++
        if (end - start > SECOND / fps * 9 / 10) slowFrames++
        if (frames < WINDOW) return
        if (slowFrames > WINDOW / 4) fps = STEADY_FPS
        frames = 0
        slowFrames = 0
    }

    private companion object {
        const val SECOND = 1_000_000_000L

        /** Frames never arrive exactly on time; without this, every other one would be skipped. */
        const val SLACK = 3_000_000L
        const val STEADY_FPS = 30
        const val WINDOW = 60
    }
}
