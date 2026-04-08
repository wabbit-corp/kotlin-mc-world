package one.wabbit.mca

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MCATest {
    @Test
    fun `chunk index uses anvil row major order`() {
        assertEquals(0, MCA.chunkIndex(0, 0))
        assertEquals(31, MCA.chunkIndex(31, 0))
        assertEquals(32, MCA.chunkIndex(0, 1))
        assertEquals(1023, MCA.chunkIndex(31, 31))
    }

    @Test
    fun `global coordinates wrap to region local coordinates`() {
        assertEquals(RegionLocalChunkPosition(0, 0), MCA.regionLocalChunkPosition(0, 0))
        assertEquals(RegionLocalChunkPosition(31, 0), MCA.regionLocalChunkPosition(-1, 32))
        assertEquals(RegionLocalChunkPosition(0, 31), MCA.regionLocalChunkPosition(32, -1))
    }

    @Test
    fun `invalid local coordinates are rejected`() {
        assertFailsWith<IllegalArgumentException> {
            MCA.chunkIndex(-1, 0)
        }
        assertFailsWith<IllegalArgumentException> {
            RegionLocalChunkPosition(0, 32)
        }
    }
}
