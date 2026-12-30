package dev.tvremotr.receiver

import kotlin.math.abs
import kotlin.math.hypot

/**
 * Where the picture sits in a captured frame, as fractions of the frame's size. Corners go top
 * left, top right, bottom right, bottom left; [points] alternates x and y, with y pointing down.
 *
 * Projectors bend their output to look straight on a wall at an angle (keystone correction), and
 * screen captures come out bent the same way.
 */
class Quad(val points: FloatArray) {
    private fun x(corner: Int) = points[corner * 2]
    private fun y(corner: Int) = points[corner * 2 + 1]

    /** True when the picture practically fills the frame, so there's nothing to straighten. */
    val isWholeFrame: Boolean
        get() = WHOLE.points.indices.all { abs(points[it] - WHOLE.points[it]) < 0.006f }

    fun isCloseTo(other: Quad) = points.indices.all { abs(points[it] - other.points[it]) < 0.004f }

    /** The covered share of the frame. */
    val area: Float
        get() = abs((0..3).sumOf { i ->
            val next = (i + 1) % 4
            (x(i) * y(next) - x(next) * y(i)).toDouble()
        }.toFloat()) / 2

    /** Pulls the corners in slightly, so that the blended edge pixels don't show. */
    fun inset(amount: Float): Quad {
        val centerX = (0..3).map(::x).average().toFloat()
        val centerY = (0..3).map(::y).average().toFloat()
        return Quad(FloatArray(8) { i ->
            val center = if (i % 2 == 0) centerX else centerY
            points[i] + (center - points[i]) * amount
        })
    }

    /** Whether a point lies clearly outside the picture. */
    fun isOutside(px: Float, py: Float, margin: Float): Boolean = (0..3).any { i ->
        val next = (i + 1) % 4
        val edgeX = x(next) - x(i)
        val edgeY = y(next) - y(i)
        val cross = edgeX * (py - y(i)) - edgeY * (px - x(i))
        cross < -margin * hypot(edgeX, edgeY)
    }

    /**
     * The perspective transform from positions in the straight picture (0 to 1) to positions in the
     * captured frame, as a 3x3 matrix in rows.
     */
    fun fromStraight(): FloatArray {
        val dx1 = x(1) - x(2)
        val dx2 = x(3) - x(2)
        val dx3 = x(0) - x(1) + x(2) - x(3)
        val dy1 = y(1) - y(2)
        val dy2 = y(3) - y(2)
        val dy3 = y(0) - y(1) + y(2) - y(3)
        val scale = dx1 * dy2 - dx2 * dy1
        val g = (dx3 * dy2 - dx2 * dy3) / scale
        val h = (dx1 * dy3 - dx3 * dy1) / scale
        return floatArrayOf(
            x(1) - x(0) + g * x(1), x(3) - x(0) + h * x(3), x(0),
            y(1) - y(0) + g * y(1), y(3) - y(0) + h * y(3), y(0),
            g, h, 1f,
        )
    }

    companion object {
        val WHOLE = Quad(floatArrayOf(0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f))

        /**
         * Finds the picture in a frame while the whole screen is white. Returns null unless the
         * bright area really is one solid four-cornered shape, e.g. because a dialog is still fading.
         */
        fun find(width: Int, height: Int, isBright: (x: Int, y: Int) -> Boolean): Quad? {
            var bright = 0
            var topLeft = Int.MAX_VALUE
            var topRight = Int.MIN_VALUE
            var bottomRight = Int.MIN_VALUE
            var bottomLeft = Int.MAX_VALUE
            val corners = FloatArray(8)
            fun corner(index: Int, x: Int, y: Int) {
                corners[index * 2] = x.toFloat()
                corners[index * 2 + 1] = y.toFloat()
            }
            for (y in 0 until height) for (x in 0 until width) {
                if (!isBright(x, y)) continue
                bright++
                if (x + y < topLeft) { topLeft = x + y; corner(0, x, y) }
                if (x - y > topRight) { topRight = x - y; corner(1, x + 1, y) }
                if (x + y > bottomRight) { bottomRight = x + y; corner(2, x + 1, y + 1) }
                if (x - y < bottomLeft) { bottomLeft = x - y; corner(3, x, y + 1) }
            }
            if (bright < width * height / 5) return null
            val quad = Quad(FloatArray(8) { corners[it] / if (it % 2 == 0) width else height })
            val expected = quad.area * width * height
            return quad.takeIf { abs(bright - expected) < expected * 0.04f }
        }

        fun parse(text: String?): Quad? = text?.split(',')?.mapNotNull { it.toFloatOrNull() }
            ?.takeIf { it.size == 8 }?.let { Quad(it.toFloatArray()) }
    }

    override fun toString() = points.joinToString(",")
}

/** Multiplies two 3x3 matrices given in rows. */
internal fun multiply(a: FloatArray, b: FloatArray) = FloatArray(9) { i ->
    val row = i / 3 * 3
    val column = i % 3
    a[row] * b[column] + a[row + 1] * b[column + 3] + a[row + 2] * b[column + 6]
}

/**
 * The matrix a texture lookup needs to straighten the picture: from positions in the output, via
 * the captured frame, to the coordinates of a SurfaceTexture, whose [textureTransform] is the 4x4
 * column-major matrix it reports and whose y axis points up.
 */
internal fun samplingMatrix(quad: Quad, textureTransform: FloatArray): FloatArray {
    val flip = floatArrayOf(1f, 0f, 0f, 0f, -1f, 1f, 0f, 0f, 1f)
    val t = textureTransform
    val texture = floatArrayOf(t[0], t[4], t[12], t[1], t[5], t[13], 0f, 0f, 1f)
    return multiply(texture, multiply(flip, quad.fromStraight()))
}
