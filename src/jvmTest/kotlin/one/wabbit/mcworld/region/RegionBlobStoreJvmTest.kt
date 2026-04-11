package one.wabbit.mcworld.region

import java.nio.file.Files
import java.nio.file.StandardOpenOption
import kotlinx.io.files.Path
import one.wabbit.mcworld.chunk.BlockStateRef
import one.wabbit.mcworld.chunk.ChunkCodec
import one.wabbit.mcworld.chunk.ChunkCoordinate
import one.wabbit.mcworld.chunk.ChunkMetadataScanner
import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.intTagOf
import one.wabbit.nbt.listTagOf
import one.wabbit.nbt.stringTagOf
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RegionBlobStoreJvmTest {
    @Test
    fun `writes and reads an internal chunk payload`() {
        val tempDir = Files.createTempDirectory("mcworld-region")
        val regionPath = Path(tempDir.resolve("region").resolve("r.0.0.mca").toString())
        val store = RegionBlobStore.fromRegionPath(regionPath)
        val payloadBytes =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "Status" to stringTagOf("minecraft:full"),
                "xPos" to intTagOf(4),
                "zPos" to intTagOf(9),
                "sections" to listTagOf(compoundTagOf("Y" to intTagOf(0))),
            ).toByteArray("chunk")

        store.writeChunk(
            local = RegionLocalChunkPosition(4, 9),
            payload = RegionChunkPayload.fromUncompressed(payloadBytes, compression = RegionCompression.ZLIB),
            timestampSeconds = 123L,
        )

        val stored = store.readChunk(RegionLocalChunkPosition(4, 9))
        assertNotNull(stored)
        assertFalse(stored.external)
        assertEquals(RegionCompression.ZLIB, stored.payload.compression)
        assertContentEquals(payloadBytes, stored.payload.decompressedBytes())

        val metadata = ChunkMetadataScanner.scanNamedChunkNbt(stored.payload.decompressedBytes())
        assertEquals(4189, metadata.dataVersion)
        assertEquals("minecraft:full", metadata.status)
        assertEquals(4, metadata.xPos)
        assertEquals(9, metadata.zPos)
    }

    @Test
    fun `writes oversized chunks to external mcc files`() {
        val tempDir = Files.createTempDirectory("mcworld-external")
        val regionPath = Path(tempDir.resolve("region").resolve("r.0.0.mca").toString())
        val store = RegionBlobStore.fromRegionPath(regionPath)
        val oversizedPayload = ByteArray(RegionConstants.EXTERNAL_CHUNK_THRESHOLD_SECTORS * RegionConstants.SECTOR_BYTES) { index -> (index % 251).toByte() }

        store.writeChunk(
            local = RegionLocalChunkPosition(1, 1),
            payload = RegionChunkPayload.fromUncompressed(oversizedPayload, compression = RegionCompression.NONE),
            timestampSeconds = 456L,
        )

        val stored = store.readChunk(RegionLocalChunkPosition(1, 1))
        assertNotNull(stored)
        assertTrue(stored.external)
        assertContentEquals(oversizedPayload, stored.payload.decompressedBytes())
        assertTrue(Files.exists(tempDir.resolve("region").resolve("c.1.1.mcc")))
    }

    @Test
    fun `deleting a chunk clears the header entry and deletes external payloads`() {
        val tempDir = Files.createTempDirectory("mcworld-delete")
        val regionPath = Path(tempDir.resolve("region").resolve("r.0.0.mca").toString())
        val store = RegionBlobStore.fromRegionPath(regionPath)
        val oversizedPayload = ByteArray(RegionConstants.EXTERNAL_CHUNK_THRESHOLD_SECTORS * RegionConstants.SECTOR_BYTES) { 7 }

        store.writeChunk(
            local = RegionLocalChunkPosition(2, 3),
            payload = RegionChunkPayload.fromUncompressed(oversizedPayload, compression = RegionCompression.NONE),
            timestampSeconds = 789L,
        )
        store.deleteChunk(RegionLocalChunkPosition(2, 3))

        assertEquals(null, store.readChunk(RegionLocalChunkPosition(2, 3)))
        assertFalse(Files.exists(tempDir.resolve("region").resolve("c.2.3.mcc")))
        assertFalse(store.readHeader().entryAt(RegionLocalChunkPosition(2, 3)).isPresent)
    }

    @Test
    fun `read decoded chunk validates slot coordinates and exposes typed envelope`() {
        val tempDir = Files.createTempDirectory("mcworld-decoded")
        val regionPath = Path(tempDir.resolve("region").resolve("r.0.0.mca").toString())
        val store = RegionBlobStore.fromRegionPath(regionPath)
        val payloadBytes =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "Status" to stringTagOf("minecraft:full"),
                "xPos" to intTagOf(4),
                "zPos" to intTagOf(9),
                "sections" to listTagOf(compoundTagOf("Y" to intTagOf(0))),
            ).toByteArray("chunk")

        store.writeChunk(
            local = RegionLocalChunkPosition(4, 9),
            payload = RegionChunkPayload.fromUncompressed(payloadBytes, compression = RegionCompression.ZLIB),
            timestampSeconds = 123L,
        )

        val decoded = store.readDecodedChunk(RegionLocalChunkPosition(4, 9))
        assertNotNull(decoded)
        assertEquals(ChunkCoordinate(4, 9), decoded.chunkCoordinate)
        assertEquals("minecraft:full", decoded.status)
        assertEquals(1, decoded.sections.size)
    }

    @Test
    fun `read decoded chunk rejects mismatched nbt coordinates`() {
        val tempDir = Files.createTempDirectory("mcworld-invalid-slot")
        val regionPath = Path(tempDir.resolve("region").resolve("r.0.0.mca").toString())
        val store = RegionBlobStore.fromRegionPath(regionPath)
        val payloadBytes =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "Status" to stringTagOf("minecraft:full"),
                "xPos" to intTagOf(1),
                "zPos" to intTagOf(2),
            ).toByteArray("chunk")

        store.writeChunk(
            local = RegionLocalChunkPosition(4, 9),
            payload = RegionChunkPayload.fromUncompressed(payloadBytes, compression = RegionCompression.ZLIB),
            timestampSeconds = 123L,
        )

        assertFailsWith<RegionFormatException> {
            store.readDecodedChunk(RegionLocalChunkPosition(4, 9))
        }
    }

    @Test
    fun `extended sector entries reject impossible declared lengths before allocation`() {
        val tempDir = Files.createTempDirectory("mcworld-invalid-extended")
        val regionPath = tempDir.resolve("region").resolve("r.0.0.mca")
        Files.createDirectories(regionPath.parent)

        val header = ByteArray(RegionConstants.HEADER_BYTES)
        header[2] = RegionConstants.HEADER_SECTORS.toByte()
        header[3] = 0xFF.toByte()
        Files.write(regionPath, header, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)

        val chunkHeader = ByteArray(4)
        val declaredLength = 2_000_000_000
        chunkHeader[0] = ((declaredLength ushr 24) and 0xFF).toByte()
        chunkHeader[1] = ((declaredLength ushr 16) and 0xFF).toByte()
        chunkHeader[2] = ((declaredLength ushr 8) and 0xFF).toByte()
        chunkHeader[3] = (declaredLength and 0xFF).toByte()
        Files.write(regionPath, chunkHeader, StandardOpenOption.APPEND)

        val store = RegionBlobStore.fromRegionPath(Path(regionPath.toString()))
        assertFailsWith<RegionFormatException> {
            store.readChunk(RegionLocalChunkPosition(0, 0))
        }
    }

    @Test
    fun `truncated region headers fail with region format exceptions`() {
        val tempDir = Files.createTempDirectory("mcworld-short-header")
        val regionPath = tempDir.resolve("region").resolve("r.0.0.mca")
        Files.createDirectories(regionPath.parent)
        Files.write(regionPath, byteArrayOf(0x01), StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)

        val store = RegionBlobStore.fromRegionPath(Path(regionPath.toString()))
        assertFailsWith<RegionFormatException> {
            store.readHeader()
        }
    }

    @Test
    fun `mutable chunk edits write back through region store`() {
        val tempDir = Files.createTempDirectory("mcworld-writeback")
        val regionPath = Path(tempDir.resolve("region").resolve("r.0.0.mca").toString())
        val store = RegionBlobStore.fromRegionPath(regionPath)
        val payloadBytes =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "Status" to stringTagOf("minecraft:full"),
                "xPos" to intTagOf(4),
                "zPos" to intTagOf(9),
                "sections" to
                    listTagOf(
                        compoundTagOf(
                            "Y" to one.wabbit.nbt.byteTagOf(0),
                            "block_states" to
                                compoundTagOf(
                                    "palette" to listTagOf(compoundTagOf("Name" to stringTagOf("minecraft:stone"))),
                                ),
                        ),
                    ),
            ).toByteArray("chunk")

        store.writeChunk(
            local = RegionLocalChunkPosition(4, 9),
            payload = RegionChunkPayload.fromUncompressed(payloadBytes, compression = RegionCompression.ZLIB),
            timestampSeconds = 123L,
        )

        val mutable = store.readMutableChunk(RegionLocalChunkPosition(4, 9))
        assertNotNull(mutable)
        val section = mutable.getOrCreateSection(0)
        section.setBlockStateAt(
            1,
            0,
            0,
            BlockStateRef(
                name = "minecraft:oak_log",
                properties = mapOf("axis" to "y"),
                preservedUnknownFields = emptyMap(),
                rawTag = compoundTagOf("Name" to stringTagOf("minecraft:oak_log")),
            ),
        )

        store.writeMutableChunk(RegionLocalChunkPosition(4, 9), mutable, compression = RegionCompression.ZLIB, timestampSeconds = 124L)

        val decoded = store.readDecodedChunk(RegionLocalChunkPosition(4, 9))
        assertNotNull(decoded)
        assertEquals("minecraft:stone", decoded.section(0)?.blockStateAt(0, 0, 0)?.name)
        assertEquals("minecraft:oak_log", decoded.section(0)?.blockStateAt(1, 0, 0)?.name)
        assertEquals("y", decoded.section(0)?.blockStateAt(1, 0, 0)?.properties?.get("axis"))
        assertEquals(124L, store.readHeader().entryAt(RegionLocalChunkPosition(4, 9)).timestampSeconds)
    }

    @Test
    fun `typed chunk writes reject coordinates that do not match the target slot`() {
        val tempDir = Files.createTempDirectory("mcworld-wrong-slot")
        val regionPath = Path(tempDir.resolve("region").resolve("r.0.0.mca").toString())
        val store = RegionBlobStore.fromRegionPath(regionPath)

        val decoded =
            ChunkCodec.decodeNamedChunkNbt(
                compoundTagOf(
                    "DataVersion" to intTagOf(4189),
                    "Status" to stringTagOf("minecraft:full"),
                    "xPos" to intTagOf(1),
                    "zPos" to intTagOf(2),
                    "sections" to listTagOf(compoundTagOf("Y" to intTagOf(0))),
                ).toByteArray("chunk"),
            )

        assertFailsWith<IllegalArgumentException> {
            store.writeDecodedChunk(RegionLocalChunkPosition(4, 9), decoded)
        }

        val mutable = decoded.toMutable()
        assertFailsWith<IllegalArgumentException> {
            store.writeMutableChunk(RegionLocalChunkPosition(4, 9), mutable)
        }
    }

    @Test
    fun `same size chunk rewrites reuse the existing sector allocation`() {
        val tempDir = Files.createTempDirectory("mcworld-reuse-sector")
        val regionPath = Path(tempDir.resolve("region").resolve("r.0.0.mca").toString())
        val store = RegionBlobStore.fromRegionPath(regionPath)
        val payloadBytes =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "Status" to stringTagOf("minecraft:full"),
                "xPos" to intTagOf(4),
                "zPos" to intTagOf(9),
                "sections" to listTagOf(compoundTagOf("Y" to intTagOf(0))),
            ).toByteArray("chunk")
        val local = RegionLocalChunkPosition(4, 9)

        store.writeChunk(
            local = local,
            payload = RegionChunkPayload.fromUncompressed(payloadBytes, compression = RegionCompression.ZLIB),
            timestampSeconds = 123L,
        )
        val firstLocation = store.readHeader().entryAt(local).location
        val firstFileSize = Files.size(tempDir.resolve("region").resolve("r.0.0.mca"))

        store.writeChunk(
            local = local,
            payload = RegionChunkPayload.fromUncompressed(payloadBytes, compression = RegionCompression.ZLIB),
            timestampSeconds = 124L,
        )
        val secondHeader = store.readHeader().entryAt(local)
        val secondFileSize = Files.size(tempDir.resolve("region").resolve("r.0.0.mca"))

        assertEquals(firstLocation, secondHeader.location)
        assertEquals(124L, secondHeader.timestampSeconds)
        assertEquals(firstFileSize, secondFileSize)
    }
}
