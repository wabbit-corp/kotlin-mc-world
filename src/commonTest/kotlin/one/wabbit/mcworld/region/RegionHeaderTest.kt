package one.wabbit.mcworld.region

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RegionHeaderTest {
    @Test
    fun `header round trips packed location and timestamp tables`() {
        val header =
            RegionHeader
                .empty()
                .withEntry(
                    RegionLocalChunkPosition(1, 2),
                    RegionHeaderEntry(
                        location = RegionLocation(sectorOffset = 17, sectorCount = 3),
                        timestampSeconds = 123456789L,
                    ),
                )
                .withEntry(
                    RegionLocalChunkPosition(31, 31),
                    RegionHeaderEntry(
                        location = RegionLocation(sectorOffset = 0x00ABCD, sectorCount = 0xFF),
                        timestampSeconds = MAX_REGION_TIMESTAMP_SECONDS,
                    ),
                )

        val reparsed = RegionHeader.parse(header.toByteArray())

        assertEquals(RegionLocation(sectorOffset = 17, sectorCount = 3), reparsed.locationAt(RegionLocalChunkPosition(1, 2)))
        assertEquals(123456789L, reparsed.entryAt(RegionLocalChunkPosition(1, 2)).timestampSeconds)
        assertEquals(RegionLocation(sectorOffset = 0x00ABCD, sectorCount = 0xFF), reparsed.locationAt(RegionLocalChunkPosition(31, 31)))
        assertEquals(MAX_REGION_TIMESTAMP_SECONDS, reparsed.entryAt(RegionLocalChunkPosition(31, 31)).timestampSeconds)
    }

    @Test
    fun `header rejects timestamps outside unsigned 32 bit range`() {
        assertFailsWith<IllegalArgumentException> {
            RegionHeader.empty().withEntry(
                RegionLocalChunkPosition(0, 0),
                RegionHeaderEntry(
                    location = RegionLocation(2, 1),
                    timestampSeconds = -1L,
                ),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            RegionHeader.empty().withEntry(
                RegionLocalChunkPosition(0, 0),
                RegionHeaderEntry(
                    location = RegionLocation(2, 1),
                    timestampSeconds = MAX_REGION_TIMESTAMP_SECONDS + 1L,
                ),
            )
        }
    }

    @Test
    fun `encoding round trips external flag and compression marker`() {
        val encoding = RegionChunkEncoding(RegionCompression.LZ4, external = true)
        val decoded = RegionChunkEncoding.decode(encoding.markerByte)

        assertEquals(encoding, decoded)
    }

    @Test
    fun `empty location is not present`() {
        assertFalse(RegionLocation.EMPTY.isPresent)
        assertTrue(RegionLocation(2, 1).isPresent)
    }

    @Test
    fun `region chunk payload uses structural equality and hash codes`() {
        val left = RegionChunkPayload(RegionCompression.ZLIB, byteArrayOf(1, 2, 3))
        val right = RegionChunkPayload(RegionCompression.ZLIB, byteArrayOf(1, 2, 3))

        assertEquals(left, right)
        assertEquals(left.hashCode(), right.hashCode())
        assertEquals(1, linkedSetOf(left, right).size)
        assertTrue(linkedMapOf(left to "value").containsKey(right))
    }
}
