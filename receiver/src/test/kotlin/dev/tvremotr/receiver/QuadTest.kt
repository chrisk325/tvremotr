package dev.tvremotr.receiver

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuadTest {
    /** Measured in a recording from a real projector. */
    private val projector = Quad(floatArrayOf(0.097f, 0.105f, 0.882f, 0.201f, 0.878f, 0.989f, 0.077f, 0.982f))

    @Test
    fun `finds a bent picture from a white screen`() {
        val found = render(projector)
        assertNotNull(found)
        assertTrue("$found", found!!.isCloseTo(projector))
        assertFalse(found.isWholeFrame)
    }

    @Test
    fun `an ordinary TV needs no straightening`() {
        assertTrue(Quad.find(640, 360) { _, _ -> true }!!.isWholeFrame)
    }

    @Test
    fun `anything but a solid white screen is rejected`() {
        assertNull("dark", Quad.find(640, 360) { _, _ -> false })
        assertNull("a small dialog", Quad.find(640, 360) { x, y -> x in 250..350 && y in 150..200 })
        assertNull("a dialog in front", Quad.find(640, 360) { x, y -> !(x in 200..440 && y in 100..260) })
    }

    @Test
    fun `corners of the straight picture land on the corners of the bent one`() {
        val matrix = projector.fromStraight()
        val corners = listOf(0f to 0f, 1f to 0f, 1f to 1f, 0f to 1f)
        corners.forEachIndexed { i, (u, v) ->
            val (x, y) = apply(matrix, u, v)
            assertEquals(projector.points[i * 2], x, 1e-4f)
            assertEquals(projector.points[i * 2 + 1], y, 1e-4f)
        }
    }

    @Test
    fun `texture lookups flip y and follow the texture's own transform`() {
        // What SurfaceTexture reports for an unscaled buffer: y flipped back.
        val transform = floatArrayOf(1f, 0f, 0f, 0f, 0f, -1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 1f, 0f, 1f)
        val (x, y) = apply(samplingMatrix(Quad.WHOLE, transform), 0.25f, 0.1f)
        assertEquals(0.25f, x, 1e-5f)
        assertEquals(0.1f, y, 1e-5f)
    }

    @Test
    fun `knows what is outside the picture`() {
        assertTrue(projector.isOutside(0.02f, 0.5f, 0.01f))
        assertTrue(projector.isOutside(0.5f, 0.05f, 0.01f))
        assertFalse(projector.isOutside(0.5f, 0.5f, 0.01f))
    }

    @Test
    fun `survives being saved`() {
        assertTrue(Quad.parse(projector.toString())!!.isCloseTo(projector))
        assertNull(Quad.parse(null))
        assertNull(Quad.parse("1,2,x"))
    }

    private fun render(quad: Quad, width: Int = 1280, height: Int = 720) =
        Quad.find(width, height) { x, y -> !quad.isOutside((x + 0.5f) / width, (y + 0.5f) / height, 0f) }

    private fun apply(m: FloatArray, u: Float, v: Float): Pair<Float, Float> {
        val w = m[6] * u + m[7] * v + m[8]
        return (m[0] * u + m[1] * v + m[2]) / w to (m[3] * u + m[4] * v + m[5]) / w
    }
}
