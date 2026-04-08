package one.wabbit.mcworld.region

import kotlinx.io.files.Path
import one.wabbit.mcworld.chunk.ChunkCoordinate as ChunkModelCoordinate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RegionTypesTest {
    @Test
    fun `chunk index uses anvil row major order`() {
        assertEquals(0, chunkIndex(0, 0))
        assertEquals(31, chunkIndex(31, 0))
        assertEquals(32, chunkIndex(0, 1))
        assertEquals(1023, chunkIndex(31, 31))
    }

    @Test
    fun `global coordinates wrap to region local coordinates`() {
        val region = RegionCoordinate.fromChunk(-1, 32)
        assertEquals(RegionCoordinate(-1, 1), region)
        assertEquals(RegionLocalChunkPosition(31, 0), region.localPositionOf(-1, 32))
        assertEquals(RegionLocalChunkPosition(0, 31), RegionCoordinate.fromChunk(32, -1).localPositionOf(32, -1))
    }

    @Test
    fun `region coordinate parses from standard region path`() {
        assertEquals(
            RegionCoordinate(-2, 7),
            RegionCoordinate.fromRegionFile(Path("/world/region/r.-2.7.mca")),
        )
        assertEquals(
            RegionCoordinate(-2, 7),
            RegionCoordinate.fromRegionFile(Path("""C:\world\region\r.-2.7.mca""")),
        )
    }

    @Test
    fun `invalid local coordinates are rejected`() {
        assertFailsWith<IllegalArgumentException> {
            chunkIndex(-1, 0)
        }
        assertFailsWith<IllegalArgumentException> {
            RegionLocalChunkPosition(0, 32)
        }
    }

    @Test
    fun `region and chunk packages share the same chunk coordinate type`() {
        val regionCoordinate: ChunkCoordinate = ChunkCoordinate(4, -7)
        val chunkCoordinate = ChunkModelCoordinate(4, -7)

        assertEquals(chunkCoordinate, regionCoordinate)
        assertEquals(chunkCoordinate::class, regionCoordinate::class)
    }
}
