package one.wabbit.mcworld.compat

import java.nio.file.Files
import kotlinx.io.files.Path
import one.wabbit.mcworld.chunk.ChunkCodec
import one.wabbit.mcworld.chunk.ChunkCoordinate
import one.wabbit.mcworld.region.RegionCompression
import one.wabbit.mcworld.session.WorldSession
import one.wabbit.mcworld.world.DimensionId
import one.wabbit.mcworld.world.WorldDirectory
import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.intTagOf
import one.wabbit.nbt.listTagOf
import one.wabbit.nbt.stringTagOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class WorldCompatibilityJvmTest {
    @Test
    fun `vanilla strict rejects lz4 chunk writes and reads`() {
        val tempDir = Files.createTempDirectory("mcworld-compat-vanilla")
        val root = Path(tempDir.toString())
        val strictSession = WorldSession(WorldDirectory(root), WorldCompatibilityProfiles.VanillaStrict)
        val permissiveSession = WorldSession(WorldDirectory(root), WorldCompatibilityProfiles.PaperCompatible)
        val chunk = sampleChunk(5, 9)

        assertFailsWith<WorldCompatibilityException> {
            strictSession.dimension(DimensionId.OVERWORLD).writeChunk(chunk, compression = RegionCompression.LZ4)
        }

        permissiveSession.dimension(DimensionId.OVERWORLD).writeChunk(chunk, compression = RegionCompression.LZ4)

        assertFailsWith<WorldCompatibilityException> {
            strictSession.dimension(DimensionId.OVERWORLD).readChunk(ChunkCoordinate(5, 9))
        }
    }

    @Test
    fun `paper compatible allows lz4 chunk round trip`() {
        val tempDir = Files.createTempDirectory("mcworld-compat-paper")
        val session =
            WorldSession(
                WorldDirectory(Path(tempDir.toString())),
                WorldCompatibilityProfiles.PaperCompatible,
            )
        val chunk = sampleChunk(-12, 4)

        session.dimension(DimensionId.OVERWORLD).writeChunk(chunk, compression = RegionCompression.LZ4)
        val decoded = session.dimension(DimensionId.OVERWORLD).readChunk(ChunkCoordinate(-12, 4))

        assertNotNull(decoded)
        assertEquals(chunk.chunkCoordinate, decoded.chunkCoordinate)
        assertEquals(chunk.dataVersion, decoded.dataVersion)
        assertEquals(chunk.status, decoded.status)
    }
}

private fun sampleChunk(
    x: Int,
    z: Int,
) = ChunkCodec.decodeNamedChunkNbt(
    compoundTagOf(
        "DataVersion" to intTagOf(4189),
        "Status" to stringTagOf("minecraft:full"),
        "xPos" to intTagOf(x),
        "zPos" to intTagOf(z),
        "sections" to listTagOf(compoundTagOf("Y" to intTagOf(0))),
    ).toByteArray("chunk"),
)
