package one.wabbit.mcworld.fixtures

import java.nio.file.Paths
import kotlinx.io.files.Path
import one.wabbit.mcworld.chunk.ChunkCodec
import one.wabbit.mcworld.chunk.ChunkDecodeException
import one.wabbit.mcworld.chunk.ChunkMetadata
import one.wabbit.mcworld.chunk.ChunkMetadataScanner
import one.wabbit.mcworld.region.RegionBlobStore
import one.wabbit.mcworld.region.RegionConstants
import one.wabbit.mcworld.region.RegionCoordinate
import one.wabbit.mcworld.region.RegionLocalChunkPosition
import one.wabbit.mcworld.world.DimensionId
import one.wabbit.mcworld.world.RegionDataKind
import one.wabbit.mcworld.world.WorldDirectory
import one.wabbit.nbt.CompoundTag
import one.wabbit.nbt.StringTag
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class RealWorldFixturesJvmTest {
    @Test
    fun `hephaistos fixture exposes real level dat and overworld region`() {
        val world = WorldDirectory(pathInFixtureSet("hephaistos-1.16-minimal"))

        val levelDat = world.readLevelDat()
        assertNotNull(levelDat)
        val data = levelDat.getMap("Data")
        assertNotNull(data)
        assertTrue((data["DataVersion"] as? one.wabbit.nbt.IntTag)?.value ?: 0 > 0)
        assertTrue(((data["LevelName"] as? StringTag)?.value ?: "").isNotBlank())

        assertEquals(listOf(DimensionId.OVERWORLD), world.discoverDimensions())

        val overworld = world.dimension(DimensionId.OVERWORLD)
        assertEquals(listOf(RegionCoordinate(0, 0)), overworld.listRegions(RegionDataKind.CHUNK))

        val store = overworld.chunkStore(RegionCoordinate(0, 0))
        val firstChunk = firstPresentChunk(store)
        val metadata = readScannedMetadata(store, firstChunk)

        val expectedChunk = RegionCoordinate(0, 0).globalChunkOf(firstChunk)
        metadata.xPos?.let { assertEquals(expectedChunk.x, it) }
        metadata.zPos?.let { assertEquals(expectedChunk.z, it) }
        assertTrue(
            metadata.xPos != null ||
                metadata.zPos != null ||
                metadata.status != null ||
                metadata.dataVersion != null ||
                metadata.sectionYValues.isNotEmpty(),
        )
    }

    @Test
    fun `real region fixtures scan through headers and chunk metadata`() {
        val regionPaths =
            listOf(
                pathInFixtureSet("hephaistos-1.16-minimal/region/r.0.0.mca"),
                pathInFixtureSet("prismarine-provider-anvil/1.11.2/region/r.-1.0.mca"),
                pathInFixtureSet("prismarine-provider-anvil/1.17.1/region/r.0.0.mca"),
                pathInFixtureSet("prismarine-provider-anvil/1.18.2/region/r.0.0.mca"),
                pathInFixtureSet("prismarine-provider-anvil/1.21.1/region/r.0.0.mca"),
            )

        for (regionPath in regionPaths) {
            val store = RegionBlobStore.fromRegionPath(regionPath)
            val presentChunk = firstPresentChunk(store)
            val entry = store.readHeader().entryAt(presentChunk)
            assertTrue(entry.isPresent, "Expected a present chunk in $regionPath")
            assertTrue(entry.timestampSeconds >= 0, "Expected non-negative timestamp for $regionPath")

            val metadata = readScannedMetadata(store, presentChunk)
            val expectedChunk = store.region.globalChunkOf(presentChunk)
            metadata.xPos?.let { assertEquals(expectedChunk.x, it, "xPos mismatch for $regionPath") }
            metadata.zPos?.let { assertEquals(expectedChunk.z, it, "zPos mismatch for $regionPath") }
            assertTrue(metadata.dataVersion == null || metadata.dataVersion > 0, "Unexpected DataVersion for $regionPath")
            assertTrue(
                metadata.xPos != null ||
                    metadata.zPos != null ||
                    metadata.status != null ||
                    metadata.dataVersion != null ||
                    metadata.sectionYValues.isNotEmpty(),
                "Expected at least one scanned field for $regionPath",
            )
        }
    }

    @Test
    fun `real decoded chunk round trips through chunk codec`() {
        val (store, local) = firstDecodableChunk(
            listOf(
                pathInFixtureSet("prismarine-provider-anvil/1.17.1/region/r.0.0.mca"),
                pathInFixtureSet("prismarine-provider-anvil/1.18.2/region/r.0.0.mca"),
                pathInFixtureSet("prismarine-provider-anvil/1.21.1/region/r.0.0.mca"),
            ),
        )
        val original = store.readDecodedChunk(local)
        assertNotNull(original)

        val roundTrip = ChunkCodec.decodeNamedChunkNbt(ChunkCodec.encodeNamedChunkNbt(original))

        assertEquals(original.chunkCoordinate, roundTrip.chunkCoordinate)
        assertEquals(original.dataVersion, roundTrip.dataVersion)
        assertEquals(original.status, roundTrip.status)
        assertEquals(original.minSectionY, roundTrip.minSectionY)
        assertEquals(original.lightCorrect, roundTrip.lightCorrect)
        assertEquals(original.sections.map { it.y }, roundTrip.sections.map { it.y })
        assertEquals(original.heightmaps.keys, roundTrip.heightmaps.keys)
        assertEquals(original.blockEntities.size, roundTrip.blockEntities.size)
        assertEquals(original.entities.size, roundTrip.entities.size)
        assertEquals(
            original.preservedUnknownTopLevelFields.keys,
            roundTrip.preservedUnknownTopLevelFields.keys,
        )
    }
}

private fun readScannedMetadata(
    store: RegionBlobStore,
    local: RegionLocalChunkPosition,
): ChunkMetadata {
    val stored = store.readChunk(local)
    assertNotNull(stored)
    return ChunkMetadataScanner.scanNamedChunkNbt(stored.payload.decompressedBytes())
}

private fun firstPresentChunk(store: RegionBlobStore): RegionLocalChunkPosition {
    val header = store.readHeader()
    for (index in 0 until RegionConstants.CHUNKS_PER_REGION) {
        val local = RegionLocalChunkPosition.fromIndex(index)
        if (header.entryAt(local).isPresent) {
            return local
        }
    }
    error("No present chunks found in ${store.path}")
}

private fun firstDecodableChunk(regionPaths: List<Path>): Pair<RegionBlobStore, RegionLocalChunkPosition> {
    for (regionPath in regionPaths) {
        val store = RegionBlobStore.fromRegionPath(regionPath)
        val header = store.readHeader()
        for (index in 0 until RegionConstants.CHUNKS_PER_REGION) {
            val local = RegionLocalChunkPosition.fromIndex(index)
            if (!header.entryAt(local).isPresent) {
                continue
            }
            try {
                if (store.readDecodedChunk(local) != null) {
                    return store to local
                }
            } catch (_: ChunkDecodeException) {
            }
        }
    }
    error("No decodable chunks found in fixture set")
}

private fun pathInFixtureSet(relativePath: String): Path =
    Path(
        Paths
            .get(System.getProperty("user.dir"))
            .resolve("../data-mc-worlds")
            .resolve(relativePath)
            .normalize()
            .toString(),
    )
