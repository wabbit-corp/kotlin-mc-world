package one.wabbit.mcworld.internal.io

import kotlinx.io.files.Path
import one.wabbit.filesystem.BinaryWritableView

internal class ByteArrayBinaryView(
    private val bytes: ByteArray,
) : BinaryWritableView {
    override val path: Path = Path("<memory>")

    override val length: Long
        get() = bytes.size.toLong()

    override fun getByte(offset: Long): Byte = bytes[offset.toInt()]

    override fun readInto(
        destination: ByteArray,
        destinationOffset: Int,
        sourceOffset: Long,
        byteCount: Int,
    ): Int {
        val start = sourceOffset.toInt()
        val count = minOf(byteCount, bytes.size - start)
        if (count <= 0) {
            return 0
        }
        bytes.copyInto(
            destination = destination,
            destinationOffset = destinationOffset,
            startIndex = start,
            endIndex = start + count,
        )
        return count
    }

    override fun setByte(
        offset: Long,
        value: Byte,
    ) {
        bytes[offset.toInt()] = value
    }

    override fun writeFrom(
        source: ByteArray,
        sourceOffset: Int,
        destinationOffset: Long,
        byteCount: Int,
    ): Int {
        val start = destinationOffset.toInt()
        val count = minOf(byteCount, bytes.size - start)
        if (count <= 0) {
            return 0
        }
        source.copyInto(
            destination = bytes,
            destinationOffset = start,
            startIndex = sourceOffset,
            endIndex = sourceOffset + count,
        )
        return count
    }
}
