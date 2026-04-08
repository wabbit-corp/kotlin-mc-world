package one.wabbit.mcworld.region

import kotlinx.io.files.Path

object RegionConstants {
    const val CHUNKS_PER_AXIS: Int = 32
    const val CHUNKS_PER_REGION: Int = CHUNKS_PER_AXIS * CHUNKS_PER_AXIS
    const val SECTOR_BYTES: Int = 4096
    const val LOCATION_ENTRY_BYTES: Int = 4
    const val TIMESTAMP_ENTRY_BYTES: Int = 4
    const val LOCATION_TABLE_BYTES: Int = CHUNKS_PER_REGION * LOCATION_ENTRY_BYTES
    const val TIMESTAMP_TABLE_BYTES: Int = CHUNKS_PER_REGION * TIMESTAMP_ENTRY_BYTES
    const val HEADER_BYTES: Int = LOCATION_TABLE_BYTES + TIMESTAMP_TABLE_BYTES
    const val HEADER_SECTORS: Int = HEADER_BYTES / SECTOR_BYTES
    const val CHUNK_HEADER_BYTES: Int = 5
    const val EXTERNAL_STREAM_FLAG: Int = 0x80
    const val EXTERNAL_CHUNK_THRESHOLD_SECTORS: Int = 256
}

typealias ChunkCoordinate = one.wabbit.mcworld.chunk.ChunkCoordinate

data class RegionCoordinate(
    val x: Int,
    val z: Int,
) {
    fun chunkOrigin(): ChunkCoordinate =
        ChunkCoordinate(
            x = x * RegionConstants.CHUNKS_PER_AXIS,
            z = z * RegionConstants.CHUNKS_PER_AXIS,
        )

    fun localPositionOf(
        chunkX: Int,
        chunkZ: Int,
    ): RegionLocalChunkPosition =
        RegionLocalChunkPosition(
            x = floorMod(chunkX, RegionConstants.CHUNKS_PER_AXIS),
            z = floorMod(chunkZ, RegionConstants.CHUNKS_PER_AXIS),
        )

    fun localPositionOf(chunk: ChunkCoordinate): RegionLocalChunkPosition = localPositionOf(chunk.x, chunk.z)

    fun globalChunkOf(local: RegionLocalChunkPosition): ChunkCoordinate =
        ChunkCoordinate(
            x = x * RegionConstants.CHUNKS_PER_AXIS + local.x,
            z = z * RegionConstants.CHUNKS_PER_AXIS + local.z,
        )

    companion object {
        private val regionFileRegex = Regex("""(?:^|.*/)r\.(-?\d+)\.(-?\d+)\.mca$""")

        fun fromChunk(
            chunkX: Int,
            chunkZ: Int,
        ): RegionCoordinate =
            RegionCoordinate(
                x = floorDiv(chunkX, RegionConstants.CHUNKS_PER_AXIS),
                z = floorDiv(chunkZ, RegionConstants.CHUNKS_PER_AXIS),
            )

        fun fromRegionFile(path: Path): RegionCoordinate? {
            val normalizedPath = path.toString().replace('\\', '/')
            val match = regionFileRegex.matchEntire(normalizedPath) ?: return null
            return RegionCoordinate(
                x = match.groupValues[1].toInt(),
                z = match.groupValues[2].toInt(),
            )
        }
    }
}

data class RegionLocalChunkPosition(
    val x: Int,
    val z: Int,
) {
    init {
        require(x in 0 until RegionConstants.CHUNKS_PER_AXIS) {
            "Chunk x must be in [0, ${RegionConstants.CHUNKS_PER_AXIS - 1}], got $x"
        }
        require(z in 0 until RegionConstants.CHUNKS_PER_AXIS) {
            "Chunk z must be in [0, ${RegionConstants.CHUNKS_PER_AXIS - 1}], got $z"
        }
    }

    val index: Int
        get() = chunkIndex(x, z)

    companion object {
        fun fromIndex(index: Int): RegionLocalChunkPosition {
            require(index in 0 until RegionConstants.CHUNKS_PER_REGION) {
                "Chunk index must be in [0, ${RegionConstants.CHUNKS_PER_REGION - 1}], got $index"
            }
            return RegionLocalChunkPosition(
                x = index and 31,
                z = index ushr 5,
            )
        }
    }
}

fun chunkIndex(
    localChunkX: Int,
    localChunkZ: Int,
): Int {
    require(localChunkX in 0 until RegionConstants.CHUNKS_PER_AXIS) {
        "Chunk x must be in [0, ${RegionConstants.CHUNKS_PER_AXIS - 1}], got $localChunkX"
    }
    require(localChunkZ in 0 until RegionConstants.CHUNKS_PER_AXIS) {
        "Chunk z must be in [0, ${RegionConstants.CHUNKS_PER_AXIS - 1}], got $localChunkZ"
    }
    return localChunkX + localChunkZ * RegionConstants.CHUNKS_PER_AXIS
}

internal fun floorDiv(
    value: Int,
    divisor: Int,
): Int {
    val quotient = value / divisor
    val remainder = value % divisor
    return if (remainder != 0 && (remainder < 0) != (divisor < 0)) quotient - 1 else quotient
}

internal fun floorMod(
    value: Int,
    divisor: Int,
): Int {
    val remainder = value % divisor
    return if (remainder >= 0) remainder else remainder + divisor
}

internal fun sectorsForByteCount(byteCount: Long): Int {
    require(byteCount >= 0L) { "byteCount must be non-negative" }
    if (byteCount == 0L) {
        return 0
    }
    return ((byteCount + RegionConstants.SECTOR_BYTES - 1L) / RegionConstants.SECTOR_BYTES).toInt()
}
