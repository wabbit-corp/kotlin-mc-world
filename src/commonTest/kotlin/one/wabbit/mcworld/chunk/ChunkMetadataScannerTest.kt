package one.wabbit.mcworld.chunk

import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.intTagOf
import one.wabbit.nbt.listTagOf
import one.wabbit.nbt.longTagOf
import one.wabbit.nbt.stringTagOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class ChunkMetadataScannerTest {
    @Test
    fun `scan reads the common chunk metadata fields`() {
        val namedBytes =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "Status" to stringTagOf("minecraft:full"),
                "xPos" to intTagOf(12),
                "zPos" to intTagOf(-3),
                "sections" to
                    listTagOf(
                        compoundTagOf("Y" to intTagOf(-4)),
                        compoundTagOf("Y" to intTagOf(0)),
                        compoundTagOf("Y" to intTagOf(9)),
                    ),
            ).toByteArray("chunk")

        val metadata = ChunkMetadataScanner.scanNamedChunkNbt(namedBytes)

        assertEquals(4189, metadata.dataVersion)
        assertEquals("minecraft:full", metadata.status)
        assertEquals(12, metadata.xPos)
        assertEquals(-3, metadata.zPos)
        assertEquals(listOf(-4, 0, 9), metadata.sectionYValues)
    }

    @Test
    fun `scan reads root sections from capitalized legacy alias when modern key is absent`() {
        val namedBytes =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "Status" to stringTagOf("minecraft:full"),
                "xPos" to intTagOf(12),
                "zPos" to intTagOf(-3),
                "Sections" to
                    listTagOf(
                        compoundTagOf("Y" to intTagOf(-4)),
                        compoundTagOf("Y" to intTagOf(0)),
                    ),
            ).toByteArray("chunk")

        val metadata = ChunkMetadataScanner.scanNamedChunkNbt(namedBytes)

        assertEquals(4189, metadata.dataVersion)
        assertEquals("minecraft:full", metadata.status)
        assertEquals(12, metadata.xPos)
        assertEquals(-3, metadata.zPos)
        assertEquals(listOf(-4, 0), metadata.sectionYValues)
    }

    @Test
    fun `scan reads legacy level wrapped chunk metadata fields`() {
        val namedBytes =
            compoundTagOf(
                "DataVersion" to intTagOf(2865),
                "Level" to
                    compoundTagOf(
                        "Status" to stringTagOf("full"),
                        "xPos" to intTagOf(12),
                        "zPos" to intTagOf(-3),
                        "Sections" to
                            listTagOf(
                                compoundTagOf("Y" to intTagOf(-1)),
                                compoundTagOf("Y" to intTagOf(0)),
                            ),
                    ),
            ).toByteArray("chunk")

        val metadata = ChunkMetadataScanner.scanNamedChunkNbt(namedBytes)

        assertEquals(2865, metadata.dataVersion)
        assertEquals("full", metadata.status)
        assertEquals(12, metadata.xPos)
        assertEquals(-3, metadata.zPos)
        assertEquals(listOf(-1, 0), metadata.sectionYValues)
    }

    @Test
    fun `scan prefers level wrapped metadata when both root and level fields exist`() {
        val namedBytes =
            compoundTagOf(
                "DataVersion" to intTagOf(2865),
                "Status" to stringTagOf("root-status"),
                "xPos" to intTagOf(99),
                "zPos" to intTagOf(98),
                "sections" to listTagOf(compoundTagOf("Y" to intTagOf(12))),
                "Level" to
                    compoundTagOf(
                        "Status" to stringTagOf("level-status"),
                        "xPos" to intTagOf(12),
                        "zPos" to intTagOf(-3),
                        "Sections" to
                            listTagOf(
                                compoundTagOf("Y" to intTagOf(-1)),
                                compoundTagOf("Y" to intTagOf(0)),
                            ),
                    ),
            ).toByteArray("chunk")

        val metadata = ChunkMetadataScanner.scanNamedChunkNbt(namedBytes)

        assertEquals("level-status", metadata.status)
        assertEquals(12, metadata.xPos)
        assertEquals(-3, metadata.zPos)
        assertEquals(listOf(-1, 0), metadata.sectionYValues)
    }

    @Test
    fun `scan rejects out of range integer like fields instead of wrapping`() {
        val overflowingDataVersion =
            compoundTagOf(
                "DataVersion" to longTagOf(Int.MAX_VALUE.toLong() + 1L),
                "xPos" to intTagOf(12),
                "zPos" to intTagOf(-3),
                "sections" to listTagOf(compoundTagOf("Y" to intTagOf(0))),
            ).toByteArray("chunk")
        val overflowingSectionY =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "xPos" to intTagOf(12),
                "zPos" to intTagOf(-3),
                "sections" to listTagOf(compoundTagOf("Y" to longTagOf(Int.MIN_VALUE.toLong() - 1L))),
            ).toByteArray("chunk")

        assertFailsWith<ChunkMetadataScanException> {
            ChunkMetadataScanner.scanNamedChunkNbt(overflowingDataVersion)
        }
        assertFailsWith<ChunkMetadataScanException> {
            ChunkMetadataScanner.scanNamedChunkNbt(overflowingSectionY)
        }
    }
}
