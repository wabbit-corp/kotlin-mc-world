package one.wabbit.mcworld.world

import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlinx.io.files.Path
import one.wabbit.filesystem.Filesystem
import one.wabbit.filesystem.FilesystemErrorCode
import one.wabbit.filesystem.FilesystemException
import one.wabbit.filesystem.LockKind
import one.wabbit.filesystem.use
import one.wabbit.mcworld.chunk.ChunkCodec
import one.wabbit.mcworld.chunk.ChunkCoordinate
import one.wabbit.mcworld.entity.EntityChunkDataEnvelope
import one.wabbit.mcworld.entity.EntityChunkDecodeException
import one.wabbit.mcworld.poi.BlockPosition
import one.wabbit.mcworld.poi.PoiChunkDataEnvelope
import one.wabbit.mcworld.poi.PoiChunkDecodeException
import one.wabbit.mcworld.poi.PoiRecordData
import one.wabbit.mcworld.poi.PoiSectionData
import one.wabbit.mcworld.region.RegionChunkPayload
import one.wabbit.mcworld.region.RegionCompression
import one.wabbit.mcworld.region.RegionCoordinate
import one.wabbit.mcworld.session.WorldSession
import one.wabbit.nbt.CompoundTag
import one.wabbit.nbt.Compression
import one.wabbit.nbt.NBTSerialization
import one.wabbit.nbt.StringTag
import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.intTagOf
import one.wabbit.nbt.listTagOf
import one.wabbit.nbt.stringTagOf
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class WorldSessionJvmTest {
    @Test
    fun `world directory reads writes and discovers world storage`() {
        val tempDir = Files.createTempDirectory("mcworld-world")
        val world = WorldDirectory(Path(tempDir.toString()))

        val firstLevelDat =
            compoundTagOf(
                "Data" to compoundTagOf("LevelName" to stringTagOf("First")),
            )
        val secondLevelDat =
            compoundTagOf(
                "Data" to compoundTagOf("LevelName" to stringTagOf("Second")),
            )

        world.writeLevelDat(firstLevelDat, createOldBackup = true)
        world.writeLevelDat(secondLevelDat, createOldBackup = true)

        assertEquals("Second", world.readLevelDat()?.dataField("LevelName"))
        assertEquals(
            "First",
            (NBTSerialization.fromCompressedByteArray(Compression.GZIP, Files.readAllBytes(tempDir.resolve("level.dat_old"))) as CompoundTag)
                .dataField("LevelName"),
        )

        world.writePlayerData("player-one", compoundTagOf("Health" to intTagOf(20)))
        assertEquals(listOf("player-one"), world.listPlayerIds())
        assertEquals(20, world.readPlayerData("player-one")?.getInt("Health"))

        Files.createDirectories(tempDir.resolve("DIM-1").resolve("region"))

        val customDimension = DimensionId("example", "moons/alpha")
        val customSession = WorldSession(world).dimension(customDimension)
        customSession.dimension.writeSavedData("villages", compoundTagOf("seen" to intTagOf(3)))

        val decodedChunk =
            ChunkCodec.decodeNamedChunkNbt(
                compoundTagOf(
                    "DataVersion" to intTagOf(4189),
                    "Status" to stringTagOf("minecraft:full"),
                    "xPos" to intTagOf(40),
                    "zPos" to intTagOf(-2),
                    "sections" to listTagOf(compoundTagOf("Y" to intTagOf(0))),
                ).toByteArray("chunk"),
            )
        customSession.writeChunk(decodedChunk, timestampSeconds = 321L)

        assertEquals(3, customSession.dimension.readSavedData("villages")?.getInt("seen"))
        assertEquals(listOf("villages"), customSession.dimension.listSavedDataNames())

        val roundTrip = customSession.readChunk(ChunkCoordinate(40, -2))
        assertNotNull(roundTrip)
        assertEquals("minecraft:full", roundTrip.status)
        assertEquals(listOf(RegionCoordinate(1, -1)), customSession.listRegions())

        val discovered = world.discoverDimensions()
        assertTrue(DimensionId.OVERWORLD in discovered)
        assertTrue(DimensionId.THE_NETHER in discovered)
        assertTrue(customDimension in discovered)
    }

    @Test
    fun `world session reads and writes entity and poi chunks`() {
        val tempDir = Files.createTempDirectory("mcworld-entity-poi")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())))
        val overworld = session.dimension(DimensionId.OVERWORLD)

        val entityChunk =
            EntityChunkDataEnvelope(
                chunkCoordinate = ChunkCoordinate(3, -1),
                dataVersion = 4189,
                entities =
                    listOf(
                        compoundTagOf(
                            "id" to stringTagOf("minecraft:villager"),
                            "CustomName" to stringTagOf("Bob"),
                        ),
                    ),
                preservedUnknownTopLevelFields = mapOf("entity_chunk_extra" to stringTagOf("keep")),
            )
        overworld.writeEntityChunk(entityChunk, timestampSeconds = 111L)

        val poiChunk =
            PoiChunkDataEnvelope(
                chunkCoordinate = ChunkCoordinate(3, -1),
                dataVersion = 4189,
                sections =
                    listOf(
                        PoiSectionData(
                            y = 4,
                            isValid = true,
                            records =
                                listOf(
                                    PoiRecordData(
                                        position = BlockPosition(49, 70, -12),
                                        typeId = "minecraft:home",
                                        freeTickets = 1,
                                        preservedUnknownFields = mapOf("poi_record_extra" to stringTagOf("keep")),
                                    ),
                                ),
                            preservedUnknownFields = mapOf("poi_section_extra" to stringTagOf("keep")),
                        ),
                    ),
                preservedUnknownTopLevelFields = mapOf("poi_chunk_extra" to stringTagOf("keep")),
            )
        overworld.writePoiChunk(poiChunk, timestampSeconds = 222L)

        val readEntity = overworld.readEntityChunk(ChunkCoordinate(3, -1))
        assertNotNull(readEntity)
        assertEquals(4189, readEntity.dataVersion)
        assertEquals("minecraft:villager", readEntity.entities.single().getString("id"))
        assertEquals("keep", (readEntity.preservedUnknownTopLevelFields["entity_chunk_extra"] as? StringTag)?.value)
        assertEquals(listOf(RegionCoordinate(0, -1)), overworld.entities().listRegions())

        val readPoi = overworld.readPoiChunk(ChunkCoordinate(3, -1))
        assertNotNull(readPoi)
        assertEquals(4189, readPoi.dataVersion)
        assertEquals("minecraft:home", readPoi.sections.single().records.single().typeId)
        assertEquals(BlockPosition(49, 70, -12), readPoi.sections.single().records.single().position)
        assertEquals("keep", (readPoi.preservedUnknownTopLevelFields["poi_chunk_extra"] as? StringTag)?.value)
        assertEquals(listOf(RegionCoordinate(0, -1)), overworld.poi().listRegions())
    }

    @Test
    fun `poi write paths reject records that do not belong to the target chunk`() {
        val tempDir = Files.createTempDirectory("mcworld-poi-invalid")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())))
        val overworld = session.dimension(DimensionId.OVERWORLD)
        val invalidPoiChunk =
            PoiChunkDataEnvelope(
                chunkCoordinate = ChunkCoordinate(3, -1),
                dataVersion = 4189,
                sections =
                    listOf(
                        PoiSectionData(
                            y = 4,
                            isValid = true,
                            records =
                                listOf(
                                    PoiRecordData(
                                        position = BlockPosition(80, 70, -12),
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

        assertFailsWith<IllegalArgumentException> {
            overworld.poi().writeChunk(invalidPoiChunk, timestampSeconds = 222L)
        }
        assertFailsWith<IllegalArgumentException> {
            overworld.writePoiChunk(invalidPoiChunk, timestampSeconds = 222L)
        }
    }

    @Test
    fun `entity chunk reads surface chunk coordinate corruption as entity decode exceptions`() {
        val tempDir = Files.createTempDirectory("mcworld-entity-corrupt")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())))
        val overworld = session.dimension(DimensionId.OVERWORLD)
        val targetChunk = ChunkCoordinate(3, -1)
        val region = RegionCoordinate.fromChunk(targetChunk.x, targetChunk.z)
        val local = region.localPositionOf(targetChunk.x, targetChunk.z)

        val mismatchedChunk =
            EntityChunkDataEnvelope(
                chunkCoordinate = ChunkCoordinate(4, -1),
                dataVersion = 4189,
                entities = emptyList(),
                preservedUnknownTopLevelFields = emptyMap(),
            )

        overworld
            .entities()
            .regionStore(region)
            .writeChunk(
                local = local,
                payload =
                    RegionChunkPayload.fromUncompressed(
                        one.wabbit.mcworld.entity.EntityChunkCodec.encodeNamedChunkNbt(mismatchedChunk),
                        compression = RegionCompression.ZLIB,
                    ),
                timestampSeconds = 111L,
            )

        assertFailsWith<EntityChunkDecodeException> {
            overworld.readEntityChunk(targetChunk)
        }
    }

    @Test
    fun `poi chunk reads surface record membership corruption as poi decode exceptions`() {
        val tempDir = Files.createTempDirectory("mcworld-poi-corrupt")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())))
        val overworld = session.dimension(DimensionId.OVERWORLD)
        val targetChunk = ChunkCoordinate(3, -1)
        val region = RegionCoordinate.fromChunk(targetChunk.x, targetChunk.z)
        val local = region.localPositionOf(targetChunk.x, targetChunk.z)

        val invalidPoiChunk =
            PoiChunkDataEnvelope(
                chunkCoordinate = targetChunk,
                dataVersion = 4189,
                sections =
                    listOf(
                        PoiSectionData(
                            y = 4,
                            isValid = true,
                            records =
                                listOf(
                                    PoiRecordData(
                                        position = BlockPosition(80, 70, -12),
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

        overworld
            .poi()
            .regionStore(region)
            .writeChunk(
                local = local,
                payload =
                    RegionChunkPayload.fromUncompressed(
                        one.wabbit.mcworld.poi.PoiChunkCodec.encodeNamedChunkNbt(invalidPoiChunk),
                        compression = RegionCompression.ZLIB,
                    ),
                timestampSeconds = 222L,
            )

        assertFailsWith<PoiChunkDecodeException> {
            overworld.readPoiChunk(targetChunk)
        }
    }

    @Test
    fun `public chunk entity and poi reads attempt to take the world lock`() {
        val tempDir = Files.createTempDirectory("mcworld-read-lock")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())))
        val overworld = session.dimension(DimensionId.OVERWORLD)
        val chunk = sampleChunk(3, -1)
        val entityChunk =
            EntityChunkDataEnvelope(
                chunkCoordinate = ChunkCoordinate(3, -1),
                dataVersion = 4189,
                entities = listOf(compoundTagOf("id" to stringTagOf("minecraft:villager"))),
                preservedUnknownTopLevelFields = emptyMap(),
            )
        val poiChunk =
            PoiChunkDataEnvelope(
                chunkCoordinate = ChunkCoordinate(3, -1),
                dataVersion = 4189,
                sections =
                    listOf(
                        PoiSectionData(
                            y = 4,
                            isValid = true,
                            records =
                                listOf(
                                    PoiRecordData(
                                        position = BlockPosition(49, 70, -12),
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

        overworld.writeChunk(chunk, timestampSeconds = 111L)
        overworld.writeEntityChunk(entityChunk, timestampSeconds = 112L)
        overworld.writePoiChunk(poiChunk, timestampSeconds = 113L)

        val lockPath = Path(tempDir.resolve(".mcworld.lock").toString())
        Filesystem.openReadWrite(lockPath, create = true).use { handle ->
            handle.lock(kind = LockKind.EXCLUSIVE).use {
                assertOverlappingReadLock {
                    overworld.readChunk(ChunkCoordinate(3, -1))
                }
                assertOverlappingReadLock {
                    overworld.entities().readChunk(ChunkCoordinate(3, -1))
                }
                assertOverlappingReadLock {
                    overworld.poi().readChunk(ChunkCoordinate(3, -1))
                }
            }
        }
    }
}

private fun CompoundTag.dataField(name: String): String? =
    (getMap("Data")?.get(name) as? StringTag)?.value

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

private fun assertOverlappingReadLock(action: () -> Any?) {
    val failure = AtomicReference<Throwable?>(null)
    val finished = AtomicBoolean(false)
    val worker =
        thread(start = true) {
            try {
                action()
            } catch (t: Throwable) {
                failure.set(t)
            } finally {
                finished.set(true)
            }
        }
    worker.join()
    assertTrue(finished.get())
    val error = failure.get()
    assertTrue(error is FilesystemException)
    assertEquals(FilesystemErrorCode.WOULD_BLOCK, error.code)
    assertFalse(error.message.isNullOrBlank())
}
