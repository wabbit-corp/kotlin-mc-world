package one.wabbit.mca

object MCAPackage {
    /**
     * Touches public declarations so static analysis sees the package as used.
     */
    fun forceLoad() {
        MCA.CHUNKS_PER_REGION
        RegionLocalChunkPosition(0, 0).hashCode()
    }
}

/**
 * Region-local chunk coordinates inside a single Anvil region file.
 */
data class RegionLocalChunkPosition(val x: Int, val z: Int) {
    init {
        require(x in 0 until MCA.CHUNKS_PER_AXIS) { "Chunk x must be in [0, 31], got $x" }
        require(z in 0 until MCA.CHUNKS_PER_AXIS) { "Chunk z must be in [0, 31], got $z" }
    }
}

/**
 * Shared constants and small helpers for Minecraft Anvil region files (`.mca`).
 */
object MCA {
    const val CHUNKS_PER_AXIS: Int = 32
    const val CHUNKS_PER_REGION: Int = CHUNKS_PER_AXIS * CHUNKS_PER_AXIS
    const val SECTOR_BYTES: Int = 4096
    const val LOCATION_ENTRY_BYTES: Int = 4
    const val TIMESTAMP_ENTRY_BYTES: Int = 4
    const val LOCATION_TABLE_BYTES: Int = CHUNKS_PER_REGION * LOCATION_ENTRY_BYTES
    const val TIMESTAMP_TABLE_BYTES: Int = CHUNKS_PER_REGION * TIMESTAMP_ENTRY_BYTES
    const val HEADER_BYTES: Int = LOCATION_TABLE_BYTES + TIMESTAMP_TABLE_BYTES

    /**
     * Computes the row-major slot index for a chunk inside a region.
     */
    fun chunkIndex(localChunkX: Int, localChunkZ: Int): Int {
        require(localChunkX in 0 until CHUNKS_PER_AXIS) {
            "Chunk x must be in [0, 31], got $localChunkX"
        }
        require(localChunkZ in 0 until CHUNKS_PER_AXIS) {
            "Chunk z must be in [0, 31], got $localChunkZ"
        }
        return localChunkX + localChunkZ * CHUNKS_PER_AXIS
    }

    /**
     * Maps global chunk coordinates to their local position inside a containing region.
     */
    fun regionLocalChunkPosition(globalChunkX: Int, globalChunkZ: Int): RegionLocalChunkPosition =
        RegionLocalChunkPosition(
            x = floorMod(globalChunkX, CHUNKS_PER_AXIS),
            z = floorMod(globalChunkZ, CHUNKS_PER_AXIS),
        )

    private fun floorMod(
        value: Int,
        modulus: Int,
    ): Int {
        val remainder = value % modulus
        return if (remainder >= 0) remainder else remainder + modulus
    }
}
