package dev.tvremotr.protocol

import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/**
 * The small slice of the protobuf wire format the TV protocol needs: varints and
 * length-delimited fields. The messages are tiny, so this avoids a code generator and runtime.
 */
class ProtoWriter {
    private val out = ByteArrayOutputStream()

    /** Writes [value], skipping the proto3 default of 0. */
    fun int(field: Int, value: Int) = apply {
        if (value != 0) {
            tag(field, WIRE_VARINT)
            varint(value.toLong())
        }
    }

    fun long(field: Int, value: Long) = apply {
        if (value != 0L) {
            tag(field, WIRE_VARINT)
            varint(value)
        }
    }

    fun string(field: Int, value: String) = apply {
        if (value.isNotEmpty()) bytes(field, value.toByteArray(Charsets.UTF_8))
    }

    fun bytes(field: Int, value: ByteArray) = apply {
        tag(field, WIRE_LENGTH)
        varint(value.size.toLong())
        out.write(value, 0, value.size)
    }

    /** Writes a nested message. Written even when empty, because presence carries meaning. */
    fun message(field: Int, block: ProtoWriter.() -> Unit) =
        bytes(field, ProtoWriter().apply(block).toByteArray())

    fun toByteArray(): ByteArray = out.toByteArray()

    private fun tag(field: Int, wireType: Int) = varint(((field shl 3) or wireType).toLong())

    private fun varint(value: Long) {
        var rest = value
        while (rest and 0x7FL.inv() != 0L) {
            out.write(((rest and 0x7F) or 0x80).toInt())
            rest = rest ushr 7
        }
        out.write(rest.toInt())
    }
}

/** A parsed message. Unknown fields are kept but ignored. Reading a repeated field as one gives the last. */
class ProtoMessage private constructor(
    private val varints: Map<Int, Long>,
    private val blobs: Map<Int, List<ByteArray>>,
) {
    fun has(field: Int) = field in varints || field in blobs
    fun int(field: Int): Int = varints[field]?.toInt() ?: 0
    fun long(field: Int): Long = varints[field] ?: 0
    fun bool(field: Int): Boolean = varints[field] != null && varints[field] != 0L
    fun string(field: Int): String = bytes(field)?.toString(Charsets.UTF_8).orEmpty()
    fun bytes(field: Int): ByteArray? = blobs[field]?.last()
    fun message(field: Int): ProtoMessage? = bytes(field)?.let(::parse)
    fun messages(field: Int): List<ProtoMessage> = blobs[field].orEmpty().map(::parse)

    companion object {
        fun parse(data: ByteArray): ProtoMessage {
            val varints = HashMap<Int, Long>()
            val blobs = HashMap<Int, MutableList<ByteArray>>()
            var pos = 0

            fun varint(): Long {
                var result = 0L
                var shift = 0
                while (true) {
                    if (pos >= data.size || shift > 63) throw IOException("Malformed varint")
                    val b = data[pos++].toInt()
                    result = result or ((b and 0x7F).toLong() shl shift)
                    if (b and 0x80 == 0) return result
                    shift += 7
                }
            }

            fun take(length: Long): ByteArray {
                if (length < 0 || length > data.size - pos) throw IOException("Truncated field")
                val end = pos + length.toInt()
                return data.copyOfRange(pos, end).also { pos = end }
            }

            while (pos < data.size) {
                val tag = varint().toInt()
                val field = tag ushr 3
                when (tag and 7) {
                    WIRE_VARINT -> varints[field] = varint()
                    WIRE_LENGTH -> blobs.getOrPut(field) { mutableListOf() } += take(varint())
                    WIRE_FIXED64 -> take(8)
                    WIRE_FIXED32 -> take(4)
                    else -> throw IOException("Unsupported wire type ${tag and 7}")
                }
            }
            return ProtoMessage(varints, blobs)
        }
    }
}

private const val WIRE_VARINT = 0
private const val WIRE_FIXED64 = 1
private const val WIRE_LENGTH = 2
private const val WIRE_FIXED32 = 5

private const val MAX_FRAME = 4 * 1024 * 1024

/** Prefixes [message] with its varint length, which is how both ports delimit messages. */
fun frame(message: ByteArray): ByteArray {
    val out = ByteArrayOutputStream(message.size + 5)
    var rest = message.size
    while (rest and 0x7F.inv() != 0) {
        out.write((rest and 0x7F) or 0x80)
        rest = rest ushr 7
    }
    out.write(rest)
    out.write(message, 0, message.size)
    return out.toByteArray()
}

/** Reads one length-prefixed message, blocking until it has fully arrived. */
fun InputStream.readFrame(): ByteArray {
    var length = 0
    var shift = 0
    while (true) {
        val b = read()
        if (b < 0) throw EOFException("Connection closed by the TV")
        length = length or ((b and 0x7F) shl shift)
        if (b and 0x80 == 0) break
        shift += 7
        if (shift > 28) throw IOException("Malformed frame length")
    }
    if (length !in 0..MAX_FRAME) throw IOException("Unreasonable frame length $length")
    val data = ByteArray(length)
    var offset = 0
    while (offset < length) {
        val n = read(data, offset, length - offset)
        if (n < 0) throw EOFException("Connection closed mid-message")
        offset += n
    }
    return data
}
