package one.wabbit.mcworld.compat

import one.wabbit.mcworld.chunk.ChunkCodec
import one.wabbit.mcworld.chunk.ChunkMetadataScanner
import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.intTagOf
import one.wabbit.nbt.listTagOf
import one.wabbit.nbt.stringTagOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WorldCompatibilityProfileTest {
    @Test
    fun `vanilla strict rejects future chunk data version during decode and scan`() {
        val namedBytes =
            compoundTagOf(
                "DataVersion" to intTagOf(WorldCompatibilityProfiles.CURRENT_SUPPORTED_DATA_VERSION + 1),
                "Status" to stringTagOf("minecraft:full"),
                "xPos" to intTagOf(2),
                "zPos" to intTagOf(3),
                "sections" to listTagOf(compoundTagOf("Y" to intTagOf(0))),
            ).toByteArray("chunk")

        assertFailsWith<WorldCompatibilityException> {
            ChunkCodec.decodeNamedChunkNbt(namedBytes, WorldCompatibilityProfiles.VanillaStrict)
        }
        assertFailsWith<WorldCompatibilityException> {
            ChunkMetadataScanner.scanNamedChunkNbt(namedBytes, WorldCompatibilityProfiles.VanillaStrict)
        }
    }

    @Test
    fun `opaque pass through allows future chunk data version`() {
        val expectedDataVersion = WorldCompatibilityProfiles.CURRENT_SUPPORTED_DATA_VERSION + 100
        val namedBytes =
            compoundTagOf(
                "DataVersion" to intTagOf(expectedDataVersion),
                "Status" to stringTagOf("minecraft:full"),
                "xPos" to intTagOf(4),
                "zPos" to intTagOf(-7),
                "sections" to listTagOf(compoundTagOf("Y" to intTagOf(-1))),
            ).toByteArray("chunk")

        val decoded = ChunkCodec.decodeNamedChunkNbt(namedBytes, WorldCompatibilityProfiles.OpaquePassThrough)
        val scanned = ChunkMetadataScanner.scanNamedChunkNbt(namedBytes, WorldCompatibilityProfiles.OpaquePassThrough)

        assertEquals(expectedDataVersion, decoded.dataVersion)
        assertEquals(expectedDataVersion, scanned.dataVersion)
    }
}
