package one.wabbit.mcworld.compat

import java.nio.file.Files
import kotlinx.io.files.Path
import one.wabbit.mcworld.chunk.ChunkCodec
import one.wabbit.mcworld.chunk.ChunkCoordinate
import one.wabbit.mcworld.entity.EntityChunkDataEnvelope
import one.wabbit.mcworld.poi.BlockPosition
import one.wabbit.mcworld.poi.PoiChunkDataEnvelope
import one.wabbit.mcworld.poi.PoiRecordData
import one.wabbit.mcworld.poi.PoiSectionData
import one.wabbit.mcworld.region.RegionCompression
import one.wabbit.mcworld.region.RegionCoordinate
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

    @Test
    fun `preferred write compression drives direct write defaults`() {
        val tempDir = Files.createTempDirectory("mcworld-compat-preferred-direct")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())), preferredLz4Profile())
        val dimension = session.dimension(DimensionId.OVERWORLD)
        val chunk = sampleChunk(6, -3)
        val entityChunk = sampleEntityChunk(6, -3)
        val poiChunk = samplePoiChunk(6, -3)
        val region = RegionCoordinate.fromChunk(6, -3)
        val local = region.localPositionOf(6, -3)

        dimension.writeChunk(chunk)
        dimension.writeEntityChunk(entityChunk)
        dimension.writePoiChunk(poiChunk)

        assertEquals(RegionCompression.LZ4, dimension.chunkStore(region).readChunk(local)?.payload?.compression)
        assertEquals(RegionCompression.LZ4, dimension.entities().regionStore(region).readChunk(local)?.payload?.compression)
        assertEquals(RegionCompression.LZ4, dimension.poi().regionStore(region).readChunk(local)?.payload?.compression)
    }

    @Test
    fun `preferred write compression drives transaction staging defaults`() {
        val tempDir = Files.createTempDirectory("mcworld-compat-preferred-tx")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())), preferredLz4Profile())
        val tx = session.beginWriteTransaction()
        val dimension = tx.dimension(DimensionId.OVERWORLD)
        val region = RegionCoordinate.fromChunk(7, -4)
        val local = region.localPositionOf(7, -4)

        dimension.stageChunk(sampleChunk(7, -4))
        dimension.stageEntityChunk(sampleEntityChunk(7, -4))
        dimension.stagePoiChunk(samplePoiChunk(7, -4))
        tx.commit()

        val sessionDimension = session.dimension(DimensionId.OVERWORLD)
        assertEquals(RegionCompression.LZ4, sessionDimension.chunkStore(region).readChunk(local)?.payload?.compression)
        assertEquals(RegionCompression.LZ4, sessionDimension.entities().regionStore(region).readChunk(local)?.payload?.compression)
        assertEquals(RegionCompression.LZ4, sessionDimension.poi().regionStore(region).readChunk(local)?.payload?.compression)
    }
}

private fun preferredLz4Profile(): WorldCompatibilityProfile =
    WorldCompatibilityProfile(
        id = "preferred-lz4",
        description = "Test profile that prefers LZ4 writes.",
        futureDataVersionBehavior = FutureDataVersionBehavior.ALLOW,
        maxSupportedDataVersion = null,
        allowedRegionCompressions = RegionCompression.entries.toSet(),
        preferredWriteCompression = RegionCompression.LZ4,
    )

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

private fun sampleEntityChunk(
    x: Int,
    z: Int,
) = EntityChunkDataEnvelope(
    chunkCoordinate = ChunkCoordinate(x, z),
    dataVersion = 4189,
    entities = listOf(compoundTagOf("id" to stringTagOf("minecraft:villager"))),
    preservedUnknownTopLevelFields = emptyMap(),
)

private fun samplePoiChunk(
    x: Int,
    z: Int,
) = PoiChunkDataEnvelope(
    chunkCoordinate = ChunkCoordinate(x, z),
    dataVersion = 4189,
    sections =
        listOf(
            PoiSectionData(
                y = 0,
                isValid = true,
                records =
                    listOf(
                        PoiRecordData(
                            position = BlockPosition((x shl 4), 64, (z shl 4)),
                            typeId = "minecraft:home",
                            freeTickets = 1,
                            preservedUnknownFields = emptyMap(),
                        ),
                    ),
                preservedUnknownFields = emptyMap(),
            ),
        ),
    preservedUnknownTopLevelFields = emptyMap(),
)
