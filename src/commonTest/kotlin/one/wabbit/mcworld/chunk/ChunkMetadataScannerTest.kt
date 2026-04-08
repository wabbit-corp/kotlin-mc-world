package one.wabbit.mcworld.chunk

import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.intTagOf
import one.wabbit.nbt.listTagOf
import one.wabbit.nbt.stringTagOf
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
