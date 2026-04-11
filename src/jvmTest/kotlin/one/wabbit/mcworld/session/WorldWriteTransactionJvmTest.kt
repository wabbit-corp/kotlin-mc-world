package one.wabbit.mcworld.session

import java.nio.file.Files
import java.nio.file.attribute.FileTime
import kotlinx.io.files.Path
import one.wabbit.filesystem.Filesystem
import one.wabbit.mcworld.WorldJournalFormatException
import one.wabbit.mcworld.chunk.ChunkCodec
import one.wabbit.mcworld.chunk.ChunkCoordinate
import one.wabbit.mcworld.entity.EntityChunkDataEnvelope
import one.wabbit.mcworld.poi.BlockPosition
import one.wabbit.mcworld.poi.PoiChunkDataEnvelope
import one.wabbit.mcworld.poi.PoiRecordData
import one.wabbit.mcworld.poi.PoiSectionData
import one.wabbit.mcworld.region.RegionCoordinate
import one.wabbit.mcworld.world.DimensionId
import one.wabbit.mcworld.world.WorldDirectory
import one.wabbit.nbt.CompoundTag
import one.wabbit.nbt.Compression
import one.wabbit.nbt.NBTSerialization
import one.wabbit.nbt.StringTag
import one.wabbit.nbt.byteArrayTagOf
import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.intTagOf
import one.wabbit.nbt.listTagOf
import one.wabbit.nbt.stringTagOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class WorldWriteTransactionJvmTest {
    @Test
    fun `transaction commits mixed world and region writes`() {
        val tempDir = Files.createTempDirectory("mcworld-tx")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())))
        val overworld = DimensionId.OVERWORLD

        val tx = session.beginWriteTransaction()
        tx.stageLevelDat(levelDat("First"))
        tx.stagePlayerData("player-one", compoundTagOf("Health" to intTagOf(20)))
        val dim = tx.dimension(overworld)
        dim.stageSavedData("villages", compoundTagOf("seen" to intTagOf(3)))
        dim.stageChunk(sampleChunk(8, -5))
        dim.stageEntityChunk(sampleEntityChunk(8, -5))
        dim.stagePoiChunk(samplePoiChunk(8, -5))

        assertNull(session.readLevelDat())
        assertTrue(session.listPlayerIds().isEmpty())
        assertNull(session.dimension(overworld).readChunk(ChunkCoordinate(8, -5)))

        val result = tx.commit()

        assertEquals(WorldTransactionSafety.BEST_EFFORT, result.safety)
        assertEquals(3, result.regularFileCommits)
        assertEquals(3, result.regionCommits)
        assertEquals(0, result.deleteCommits)

        assertEquals("First", session.readLevelDat()?.dataField("LevelName"))
        assertEquals(listOf("player-one"), session.listPlayerIds())
        assertEquals(20, session.readPlayerData("player-one")?.getInt("Health"))
        assertEquals(3, session.dimension(overworld).dimension.readSavedData("villages")?.getInt("seen"))
        assertNotNull(session.dimension(overworld).readChunk(ChunkCoordinate(8, -5)))
        assertEquals("minecraft:villager", session.dimension(overworld).readEntityChunk(ChunkCoordinate(8, -5))?.entities?.single()?.getString("id"))
        assertEquals("minecraft:home", session.dimension(overworld).readPoiChunk(ChunkCoordinate(8, -5))?.sections?.single()?.records?.single()?.typeId)
    }

    @Test
    fun `transaction stages updates backups and deletions`() {
        val tempDir = Files.createTempDirectory("mcworld-tx-update")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())))
        val overworld = DimensionId.OVERWORLD

        session.beginWriteTransaction().apply {
            stageLevelDat(levelDat("Before"))
            stagePlayerData("player-one", compoundTagOf("Health" to intTagOf(20)))
            val dim = dimension(overworld)
            dim.stageSavedData("villages", compoundTagOf("seen" to intTagOf(3)))
            dim.stageChunk(sampleChunk(8, -5))
            dim.stageEntityChunk(sampleEntityChunk(8, -5))
            dim.stagePoiChunk(samplePoiChunk(8, -5))
        }.commit()

        val tx = session.beginWriteTransaction()
        tx.stageLevelDat(levelDat("After"), createOldBackup = true)
        tx.deletePlayerData("player-one")
        val dim = tx.dimension(overworld)
        dim.deleteSavedData("villages")
        dim.deleteChunk(ChunkCoordinate(8, -5))
        dim.deleteEntityChunk(ChunkCoordinate(8, -5))
        dim.deletePoiChunk(ChunkCoordinate(8, -5))

        val result = tx.commit()

        assertEquals(WorldTransactionSafety.BEST_EFFORT, result.safety)
        assertEquals(2, result.regularFileCommits)
        assertEquals(3, result.regionCommits)
        assertEquals(2, result.deleteCommits)

        assertEquals("After", session.readLevelDat()?.dataField("LevelName"))
        val backup =
            NBTSerialization.fromCompressedByteArray(
                Compression.GZIP,
                Files.readAllBytes(tempDir.resolve("level.dat_old")),
            ) as CompoundTag
        assertEquals("Before", backup.dataField("LevelName"))
        assertTrue(session.listPlayerIds().isEmpty())
        assertNull(session.dimension(overworld).dimension.readSavedData("villages"))
        assertNull(session.dimension(overworld).readChunk(ChunkCoordinate(8, -5)))
        assertNull(session.dimension(overworld).readEntityChunk(ChunkCoordinate(8, -5)))
        assertNull(session.dimension(overworld).readPoiChunk(ChunkCoordinate(8, -5)))
        assertEquals(listOf(RegionCoordinate(0, -1)), session.dimension(overworld).listRegions())
        assertEquals(listOf(RegionCoordinate(0, -1)), session.dimension(overworld).entities().listRegions())
        assertEquals(listOf(RegionCoordinate(0, -1)), session.dimension(overworld).poi().listRegions())
    }

    @Test
    fun `delete commits include implicit external payload cleanup from region rewrites`() {
        val tempDir = Files.createTempDirectory("mcworld-tx-delete-accounting")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())))
        val overworld = DimensionId.OVERWORLD

        session.beginWriteTransaction().apply {
            dimension(overworld).stageChunk(sampleOversizedChunk(8, -5), compression = one.wabbit.mcworld.region.RegionCompression.NONE)
        }.commit()

        assertTrue(Files.exists(tempDir.resolve("region").resolve("c.8.-5.mcc")))

        val result =
            session.beginWriteTransaction().apply {
                dimension(overworld).stageChunk(sampleChunk(8, -5), compression = one.wabbit.mcworld.region.RegionCompression.NONE)
            }.commit()

        assertEquals(1, result.regionCommits)
        assertEquals(1, result.deleteCommits)
        assertFalse(Files.exists(tempDir.resolve("region").resolve("c.8.-5.mcc")))
    }

    @Test
    fun `stale transaction commit fails when touched files changed since staging`() {
        val tempDir = Files.createTempDirectory("mcworld-tx-conflict")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())))

        val first = session.beginWriteTransaction()
        first.stageLevelDat(levelDat("First"))

        val second = session.beginWriteTransaction()
        second.stageLevelDat(levelDat("Second"))

        first.commit()

        val error =
            assertFailsWith<WorldWriteConflictException> {
                second.commit()
            }

        assertTrue(error.message?.contains("level.dat") == true)
        assertEquals("First", session.readLevelDat()?.dataField("LevelName"))
    }

    @Test
    fun `stale transaction commit fails on same-size rewrite with restored timestamp`() {
        val tempDir = Files.createTempDirectory("mcworld-tx-conflict-same-size")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())))

        session.writeLevelDat(levelDat("Before"))

        val tx = session.beginWriteTransaction()
        tx.stageLevelDat(levelDat("After"))

        val levelDatPath = tempDir.resolve("level.dat")
        val originalBytes = Files.readAllBytes(levelDatPath)
        val originalModifiedAt = Files.getLastModifiedTime(levelDatPath)
        val mutatedBytes = originalBytes.copyOf().also { bytes ->
            val index = bytes.indexOfLast { it != 0.toByte() }.takeIf { it >= 0 } ?: 0
            bytes[index] = (bytes[index].toInt() xor 0x01).toByte()
        }

        Files.write(levelDatPath, mutatedBytes)
        Files.setLastModifiedTime(levelDatPath, FileTime.fromMillis(originalModifiedAt.toMillis()))

        val error =
            assertFailsWith<WorldWriteConflictException> {
                tx.commit()
            }

        assertTrue(error.message?.contains("level.dat") == true)
        assertTrue(Files.readAllBytes(levelDatPath).contentEquals(mutatedBytes))
    }

    @Test
    fun `stale transaction commit fails when level dat backup target changed since staging`() {
        val tempDir = Files.createTempDirectory("mcworld-tx-level-backup-conflict")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())))

        session.writeLevelDat(levelDat("Before"))

        val tx = session.beginWriteTransaction()
        tx.stageLevelDat(levelDat("After"), createOldBackup = true)

        Files.write(
            tempDir.resolve("level.dat_old"),
            levelDat("Injected Backup").toCompressedByteArray(name = "", compression = Compression.GZIP),
        )

        val error =
            assertFailsWith<WorldWriteConflictException> {
                tx.commit()
            }

        assertTrue(error.message?.contains("level.dat_old") == true)
        assertEquals("Before", session.readLevelDat()?.dataField("LevelName"))
    }

    @Test
    fun `stale transaction commit fails when external chunk payload changed since staging`() {
        val tempDir = Files.createTempDirectory("mcworld-tx-external-conflict")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())))
        val overworld = DimensionId.OVERWORLD

        session.beginWriteTransaction().apply {
            dimension(overworld).stageChunk(sampleOversizedChunk(8, -5), compression = one.wabbit.mcworld.region.RegionCompression.NONE)
        }.commit()

        val tx = session.beginWriteTransaction()
        tx.dimension(overworld).stageChunk(sampleChunk(8, -5), compression = one.wabbit.mcworld.region.RegionCompression.NONE)

        Files.write(
            tempDir.resolve("region").resolve("c.8.-5.mcc"),
            "mutated-external-payload".encodeToByteArray(),
        )

        val error =
            assertFailsWith<WorldWriteConflictException> {
                tx.commit()
            }

        assertTrue(error.message?.contains("c.8.-5.mcc") == true)
        assertTrue(Files.exists(tempDir.resolve("region").resolve("c.8.-5.mcc")))
    }

    @Test
    fun `staging poi chunk writes rejects records outside the target chunk`() {
        val tempDir = Files.createTempDirectory("mcworld-tx-poi-invalid")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())))
        val tx = session.beginWriteTransaction()
        val dim = tx.dimension(DimensionId.OVERWORLD)
        val invalidPoiChunk =
            PoiChunkDataEnvelope(
                chunkCoordinate = ChunkCoordinate(8, -5),
                dataVersion = 4189,
                sections =
                    listOf(
                        PoiSectionData(
                            y = 4,
                            isValid = true,
                            records =
                                listOf(
                                    PoiRecordData(
                                        position = BlockPosition(0, 70, 0),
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
            dim.stagePoiChunk(invalidPoiChunk)
        }
    }

    @Test
    fun `journaled transaction commits and leaves no pending journal`() {
        val tempDir = Files.createTempDirectory("mcworld-tx-journaled")
        val session = WorldSession(WorldDirectory(Path(tempDir.toString())))

        val result =
            session.beginWriteTransaction(WorldTransactionSafety.JOURNALED).apply {
                stageLevelDat(levelDat("Journaled"))
                stagePlayerData("player-one", compoundTagOf("Health" to intTagOf(18)))
            }.commit()

        assertEquals(WorldTransactionSafety.JOURNALED, result.safety)
        assertEquals("Journaled", session.readLevelDat()?.dataField("LevelName"))
        assertEquals(18, session.readPlayerData("player-one")?.getInt("Health"))
        assertEquals(0, session.recoverJournaledTransactions().recoveredTransactions)
        val journalBase = child(Path(tempDir.toString()), ".mcworld-journal")
        val pendingEntries =
            if (Filesystem.stat(journalBase, followSymlinks = false).isDirectory) {
                Filesystem
                    .list(journalBase)
                    .filter {
                        Filesystem.stat(it, followSymlinks = false).isDirectory &&
                            it.toString().substringAfterLast('/').substringAfterLast('\\').startsWith("tx-")
                    }
            } else {
                emptyList()
            }
        assertTrue(pendingEntries.isEmpty())
    }

    @Test
    fun `recovery replays ready journals and ignores incomplete ones`() {
        val tempDir = Files.createTempDirectory("mcworld-tx-recovery")
        val root = Path(tempDir.toString())
        val session = WorldSession(WorldDirectory(root))

        session.writePlayerData("player-delete", compoundTagOf("Health" to intTagOf(4)))

        val journalBase = child(root, ".mcworld-journal")
        val readyTx = child(journalBase, "tx-ready")
        val readyPayloadRoot = child(readyTx, "payloads")
        val levelPayload = child(readyPayloadRoot, "level.dat")
        Filesystem.atomicReplaceBytes(
            levelPayload,
            levelDat("Recovered").toCompressedByteArray(name = "", compression = Compression.GZIP),
        )
        Filesystem.atomicReplaceBytes(
            child(readyTx, "journal.txt"),
            """
            MCWORLD-JOURNAL	1
            replace	level.dat	payloads/level.dat
            delete	playerdata/player-delete.dat
            """.trimIndent().encodeToByteArray(),
        )
        Filesystem.atomicReplaceBytes(child(readyTx, "READY"), ByteArray(0))

        val incompleteTx = child(journalBase, "tx-incomplete")
        Filesystem.atomicReplaceBytes(
            child(incompleteTx, "journal.txt"),
            """
            MCWORLD-JOURNAL	1
            replace	level.dat	payloads/ignored.dat
            """.trimIndent().encodeToByteArray(),
        )

        val recovery = session.recoverJournaledTransactions()

        assertEquals(1, recovery.recoveredTransactions)
        assertEquals(2, recovery.appliedOperations)
        assertEquals(1, recovery.ignoredIncompleteTransactions)
        assertEquals("Recovered", session.readLevelDat()?.dataField("LevelName"))
        assertNull(session.readPlayerData("player-delete"))
        assertTrue(Filesystem.exists(incompleteTx))
        assertFalse(Filesystem.exists(readyTx))
    }

    @Test
    fun `recovery replays conflicting ready journals in sequence order`() {
        val tempDir = Files.createTempDirectory("mcworld-tx-recovery-order")
        val root = Path(tempDir.toString())
        val session = WorldSession(WorldDirectory(root))

        val journalBase = child(root, ".mcworld-journal")
        writeReadyJournalLevelDat(journalBase, "tx-10", "Newer")
        writeReadyJournalLevelDat(journalBase, "tx-2", "Older")

        val recovery = session.recoverJournaledTransactions()

        assertEquals(2, recovery.recoveredTransactions)
        assertEquals(2, recovery.appliedOperations)
        assertEquals("Newer", session.readLevelDat()?.dataField("LevelName"))
    }

    @Test
    fun `recovery rejects journal targets that escape the world root`() {
        val tempDir = Files.createTempDirectory("mcworld-tx-escape")
        val root = Path(tempDir.toString())
        val session = WorldSession(WorldDirectory(root))
        val outside = tempDir.parent.resolve("mcworld-outside-${tempDir.fileName}.txt")
        Files.deleteIfExists(outside)

        val journalBase = child(root, ".mcworld-journal")
        val readyTx = child(journalBase, "tx-ready")
        val readyPayloadRoot = child(readyTx, "payloads")
        Filesystem.atomicReplaceBytes(child(readyPayloadRoot, "payload.dat"), "escape".encodeToByteArray())
        Filesystem.atomicReplaceBytes(
            child(readyTx, "journal.txt"),
            """
            MCWORLD-JOURNAL	1
            replace	../${outside.fileName}	payloads/payload.dat
            """.trimIndent().encodeToByteArray(),
        )
        Filesystem.atomicReplaceBytes(child(readyTx, "READY"), ByteArray(0))

        assertFailsWith<WorldJournalFormatException> {
            session.recoverJournaledTransactions()
        }
        assertFalse(Files.exists(outside))
        assertTrue(Filesystem.exists(readyTx))
    }

    @Test
    fun `recovery rejects malformed journal manifests with a format exception`() {
        val tempDir = Files.createTempDirectory("mcworld-tx-bad-journal")
        val root = Path(tempDir.toString())
        val session = WorldSession(WorldDirectory(root))

        val journalBase = child(root, ".mcworld-journal")
        val readyTx = child(journalBase, "tx-ready")
        Filesystem.atomicReplaceBytes(
            child(readyTx, "journal.txt"),
            "NOT-A-MCWORLD-JOURNAL".encodeToByteArray(),
        )
        Filesystem.atomicReplaceBytes(child(readyTx, "READY"), ByteArray(0))

        assertFailsWith<WorldJournalFormatException> {
            session.recoverJournaledTransactions()
        }
        assertTrue(Filesystem.exists(readyTx))
    }
}

private fun levelDat(name: String): CompoundTag =
    compoundTagOf(
        "Data" to compoundTagOf("LevelName" to stringTagOf(name)),
    )

private fun sampleChunk(
    x: Int,
    z: Int,
) =
    ChunkCodec.decodeNamedChunkNbt(
        compoundTagOf(
            "DataVersion" to intTagOf(4189),
            "Status" to stringTagOf("minecraft:full"),
            "xPos" to intTagOf(x),
            "zPos" to intTagOf(z),
            "sections" to listTagOf(compoundTagOf("Y" to intTagOf(0))),
        ).toByteArray("chunk"),
    )

private fun sampleOversizedChunk(
    x: Int,
    z: Int,
) = sampleChunk(x, z).copy(
    preservedUnknownTopLevelFields =
        mapOf(
            "blob" to
                byteArrayTagOf(
                    ByteArray(one.wabbit.mcworld.region.RegionConstants.EXTERNAL_CHUNK_THRESHOLD_SECTORS * one.wabbit.mcworld.region.RegionConstants.SECTOR_BYTES) { index ->
                        (index % 251).toByte()
                    },
                ),
        ),
)

private fun sampleEntityChunk(
    x: Int,
    z: Int,
) =
    EntityChunkDataEnvelope(
        chunkCoordinate = ChunkCoordinate(x, z),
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

private fun samplePoiChunk(
    x: Int,
    z: Int,
) =
    PoiChunkDataEnvelope(
        chunkCoordinate = ChunkCoordinate(x, z),
        dataVersion = 4189,
        sections =
            listOf(
                PoiSectionData(
                    y = 4,
                    isValid = true,
                    records =
                        listOf(
                            PoiRecordData(
                                position = BlockPosition((x shl 4) + 1, 70, (z shl 4) + 4),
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

private fun CompoundTag.dataField(name: String): String? =
    (getMap("Data")?.get(name) as? StringTag)?.value

private fun child(
    parent: Path,
    name: String,
): Path {
    val base = parent.toString().trimEnd('/', '\\')
    return Path("$base/$name")
}

private fun writeReadyJournalLevelDat(
    journalBase: Path,
    txDirectoryName: String,
    levelName: String,
) {
    val txDirectory = child(journalBase, txDirectoryName)
    val payloadRoot = child(txDirectory, "payloads")
    Filesystem.atomicReplaceBytes(
        child(payloadRoot, "level.dat"),
        levelDat(levelName).toCompressedByteArray(name = "", compression = Compression.GZIP),
    )
    Filesystem.atomicReplaceBytes(
        child(txDirectory, "journal.txt"),
        """
        MCWORLD-JOURNAL	1
        replace	level.dat	payloads/level.dat
        """.trimIndent().encodeToByteArray(),
    )
    Filesystem.atomicReplaceBytes(child(txDirectory, "READY"), ByteArray(0))
}
