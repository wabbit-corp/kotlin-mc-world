package one.wabbit.mcworld.poi

import one.wabbit.mcworld.chunk.ChunkCoordinate
import one.wabbit.mcworld.compat.WorldCompatibilityException
import one.wabbit.mcworld.compat.WorldCompatibilityProfiles
import one.wabbit.nbt.ByteTag
import one.wabbit.nbt.CompoundTag
import one.wabbit.nbt.IntTag
import one.wabbit.nbt.ListTag
import one.wabbit.nbt.NBTSerialization
import one.wabbit.nbt.StringTag
import one.wabbit.nbt.byteTagOf
import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.intArrayTagOf
import one.wabbit.nbt.intTagOf
import one.wabbit.nbt.listTagOf
import one.wabbit.nbt.longTagOf
import one.wabbit.nbt.stringTagOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class PoiCodecTest {
    @Test
    fun `poi chunk codec decodes sections and preserves unknown data`() {
        val root =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "Sections" to
                    compoundTagOf(
                        "-1" to
                            compoundTagOf(
                                "Valid" to byteTagOf(1),
                                "Records" to
                                    listTagOf(
                                        compoundTagOf(
                                            "pos" to intArrayTagOf(intArrayOf(16, 63, 31)),
                                            "type" to stringTagOf("minecraft:home"),
                                            "free_tickets" to intTagOf(1),
                                            "custom_record" to stringTagOf("keep-me"),
                                        ),
                                    ),
                                "custom_section" to intTagOf(9),
                            ),
                    ),
                "custom_root" to stringTagOf("keep-root"),
            )

        val decoded = PoiChunkCodec.decode(root, ChunkCoordinate(1, 1))
        val section = decoded.section(-1)
        assertNotNull(section)
        val record = section.records.single()

        assertEquals(4189, decoded.dataVersion)
        assertEquals(true, section.isValid)
        assertEquals(BlockPosition(16, 63, 31), record.position)
        assertEquals("minecraft:home", record.typeId)
        assertEquals(1, record.freeTickets)
        assertEquals("keep-root", (decoded.preservedUnknownTopLevelFields["custom_root"] as? StringTag)?.value)
        assertEquals(9, (section.preservedUnknownFields["custom_section"] as? IntTag)?.value)
        assertEquals("keep-me", (record.preservedUnknownFields["custom_record"] as? StringTag)?.value)
    }

    @Test
    fun `poi chunk codec round trips encoded data`() {
        val original =
            PoiChunkDataEnvelope(
                chunkCoordinate = ChunkCoordinate(1, 1),
                dataVersion = 4189,
                sections =
                    listOf(
                        PoiSectionData(
                            y = 0,
                            isValid = true,
                            records =
                                listOf(
                                    PoiRecordData(
                                        position = BlockPosition(16, 64, 20),
                                        typeId = "minecraft:home",
                                        freeTickets = 1,
                                        preservedUnknownFields = mapOf("record_extra" to byteTagOf(1)),
                                    ),
                                ),
                            preservedUnknownFields = mapOf("section_extra" to stringTagOf("keep")),
                        ),
                    ),
                preservedUnknownTopLevelFields = mapOf("root_extra" to stringTagOf("keep-root")),
            )

        val roundTrip =
            PoiChunkCodec.decodeNamedChunkNbt(
                PoiChunkCodec.encodeNamedChunkNbt(original),
                original.chunkCoordinate,
            )

        val section = roundTrip.section(0)
        assertNotNull(section)
        val record = section.records.single()

        assertEquals(original.chunkCoordinate, roundTrip.chunkCoordinate)
        assertEquals(original.dataVersion, roundTrip.dataVersion)
        assertEquals(true, section.isValid)
        assertEquals(BlockPosition(16, 64, 20), record.position)
        assertEquals("minecraft:home", record.typeId)
        assertEquals(1, record.freeTickets)
        assertNotNull(roundTrip.preservedUnknownTopLevelFields["root_extra"])
        assertEquals("keep", (section.preservedUnknownFields["section_extra"] as? StringTag)?.value)
        assertEquals(1, (record.preservedUnknownFields["record_extra"] as? ByteTag)?.value)
    }

    @Test
    fun `missing or wrong typed valid flag decodes as false`() {
        val missingValid =
            compoundTagOf(
                "Sections" to
                    compoundTagOf(
                        "0" to compoundTagOf("Records" to listTagOf<CompoundTag>()),
                    ),
            )
        val wrongTypedValid =
            compoundTagOf(
                "Sections" to
                    compoundTagOf(
                        "1" to
                            compoundTagOf(
                                "Valid" to stringTagOf("yes"),
                                "Records" to listTagOf<CompoundTag>(),
                            ),
                    ),
            )

        val missingDecoded = PoiChunkCodec.decode(missingValid, ChunkCoordinate(0, 0))
        val wrongTypedDecoded = PoiChunkCodec.decode(wrongTypedValid, ChunkCoordinate(0, 0))

        assertEquals(false, missingDecoded.section(0)?.isValid)
        assertEquals(false, wrongTypedDecoded.section(1)?.isValid)
    }

    @Test
    fun `decode preserves unknown and wrong typed sections entries`() {
        val root =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "Sections" to
                    compoundTagOf(
                        "0" to
                            compoundTagOf(
                                "Valid" to byteTagOf(1),
                                "Records" to listTagOf<CompoundTag>(),
                            ),
                        "future_meta" to stringTagOf("keep-key"),
                        "2" to stringTagOf("keep-value"),
                    ),
            )

        val decoded = PoiChunkCodec.decode(root, ChunkCoordinate(0, 0))

        assertEquals(listOf(0), decoded.sections.map { it.y })
        assertEquals("keep-key", (decoded.preservedUnknownSectionEntries["future_meta"] as? StringTag)?.value)
        assertEquals("keep-value", (decoded.preservedUnknownSectionEntries["2"] as? StringTag)?.value)

        val roundTrip =
            PoiChunkCodec.decodeNamedChunkNbt(
                PoiChunkCodec.encodeNamedChunkNbt(decoded),
                decoded.chunkCoordinate,
            )

        assertEquals(listOf(0), roundTrip.sections.map { it.y })
        assertEquals("keep-key", (roundTrip.preservedUnknownSectionEntries["future_meta"] as? StringTag)?.value)
        assertEquals("keep-value", (roundTrip.preservedUnknownSectionEntries["2"] as? StringTag)?.value)
    }

    @Test
    fun `poi round trip preserves omitted defaults and list position encoding`() {
        val root =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "Sections" to
                    compoundTagOf(
                        "0" to
                            compoundTagOf(
                                "Records" to
                                    listTagOf(
                                        compoundTagOf(
                                            "pos" to listTagOf(intTagOf(16), intTagOf(63), intTagOf(31)),
                                            "type" to stringTagOf("minecraft:home"),
                                        ),
                                    ),
                            ),
                    ),
            )

        val decoded = PoiChunkCodec.decode(root, ChunkCoordinate(1, 1))
        val encodedBytes = PoiChunkCodec.encodeNamedChunkNbt(decoded)
        val roundTrip = PoiChunkCodec.decodeNamedChunkNbt(encodedBytes, decoded.chunkCoordinate)
        val encodedRoot = NBTSerialization.fromByteArray(encodedBytes) as CompoundTag
        val encodedSection = ((encodedRoot["Sections"] as CompoundTag)["0"] as CompoundTag)
        val encodedRecord = ((encodedSection["Records"] as ListTag<*>).value.single()) as CompoundTag

        assertEquals(false, "Valid" in encodedSection)
        assertEquals(false, "free_tickets" in encodedRecord)
        assertEquals(true, encodedRecord["pos"] is ListTag<*>)
        assertEquals(false, roundTrip.section(0)?.isValid)
        assertEquals(0, roundTrip.section(0)?.records?.single()?.freeTickets)
    }

    @Test
    fun `poi chunk opaque round trip preserves wrong typed top level fields`() {
        val root =
            compoundTagOf(
                "DataVersion" to stringTagOf("future-version"),
                "Sections" to stringTagOf("wrong-type-sections"),
            )

        val decoded = PoiChunkCodec.decode(root, ChunkCoordinate(0, 0))
        val encodedRoot = NBTSerialization.fromByteArray(PoiChunkCodec.encodeNamedChunkNbt(decoded)) as CompoundTag

        assertEquals("future-version", (encodedRoot["DataVersion"] as? StringTag)?.value)
        assertEquals("wrong-type-sections", (encodedRoot["Sections"] as? StringTag)?.value)
    }

    @Test
    fun `poi chunk opaque round trip preserves wrong typed valid records and free tickets`() {
        val root =
            compoundTagOf(
                "Sections" to
                    compoundTagOf(
                        "0" to
                            compoundTagOf(
                                "Valid" to stringTagOf("yes"),
                                "Records" to
                                    listTagOf(
                                        compoundTagOf(
                                            "pos" to intArrayTagOf(intArrayOf(16, 63, 31)),
                                            "type" to stringTagOf("minecraft:home"),
                                            "free_tickets" to stringTagOf("many"),
                                        ),
                                    ),
                            ),
                        "1" to
                            compoundTagOf(
                                "Valid" to byteTagOf(1),
                                "Records" to stringTagOf("wrong-type-records"),
                            ),
                    ),
            )

        val decoded = PoiChunkCodec.decode(root, ChunkCoordinate(1, 1))
        val encodedRoot = NBTSerialization.fromByteArray(PoiChunkCodec.encodeNamedChunkNbt(decoded)) as CompoundTag
        val sections = encodedRoot["Sections"] as CompoundTag
        val firstSection = sections["0"] as CompoundTag
        val firstRecord = ((firstSection["Records"] as ListTag<*>).value.single()) as CompoundTag
        val secondSection = sections["1"] as CompoundTag

        assertEquals("yes", (firstSection["Valid"] as? StringTag)?.value)
        assertEquals("many", (firstRecord["free_tickets"] as? StringTag)?.value)
        assertEquals("wrong-type-records", (secondSection["Records"] as? StringTag)?.value)
    }

    @Test
    fun `poi chunk accepts numeric like data version and reencodes it as int`() {
        val root =
            compoundTagOf(
                "DataVersion" to byteTagOf(12),
                "Sections" to compoundTagOf(),
            )

        val decoded = PoiChunkCodec.decode(root, ChunkCoordinate(0, 0))
        val encodedRoot = NBTSerialization.fromByteArray(PoiChunkCodec.encodeNamedChunkNbt(decoded)) as CompoundTag

        assertEquals(12, decoded.dataVersion)
        assertEquals(12, (encodedRoot["DataVersion"] as? IntTag)?.value)
    }

    @Test
    fun `poi chunk strict compatibility rejects future numeric like data version`() {
        val root =
            compoundTagOf(
                "DataVersion" to longTagOf(WorldCompatibilityProfiles.CURRENT_SUPPORTED_DATA_VERSION.toLong() + 1L),
                "Sections" to compoundTagOf(),
            )

        assertFailsWith<WorldCompatibilityException> {
            PoiChunkCodec.decode(root, ChunkCoordinate(0, 0), WorldCompatibilityProfiles.VanillaStrict)
        }
    }

    @Test
    fun `poi chunk decode throws a coherent format exception for malformed input`() {
        assertFailsWith<PoiChunkDecodeException> {
            PoiChunkCodec.decodeNamedChunkNbt(stringTagOf("nope").toByteArray("poi"), ChunkCoordinate(0, 0))
        }

        assertFailsWith<PoiChunkDecodeException> {
            PoiChunkCodec.decode(
                compoundTagOf(
                    "Sections" to
                        compoundTagOf(
                            "0" to
                                compoundTagOf(
                                    "Records" to
                                        listTagOf(
                                            compoundTagOf(
                                                "pos" to stringTagOf("bad"),
                                                "type" to stringTagOf("minecraft:home"),
                                            ),
                                        ),
                                ),
                        ),
                ),
                ChunkCoordinate(0, 0),
            )
        }
    }
}
