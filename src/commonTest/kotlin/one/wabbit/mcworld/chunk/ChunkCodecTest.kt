package one.wabbit.mcworld.chunk

import one.wabbit.nbt.CompoundTag
import one.wabbit.nbt.ListTag
import one.wabbit.nbt.NBTSerialization
import one.wabbit.nbt.Tag
import one.wabbit.nbt.TagType
import one.wabbit.nbt.byteArrayTagOf
import one.wabbit.nbt.byteTagOf
import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.intTagOf
import one.wabbit.nbt.listTagOf
import one.wabbit.nbt.longArrayTagOf
import one.wabbit.nbt.longTagOf
import one.wabbit.nbt.stringTagOf
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class ChunkCodecTest {
    @Test
    fun `decode maps common fields sections and preserved unknown tags`() {
        val blockStateIndices = packIndices(size = 16 * 16 * 16, bitsPerEntry = 4) { index -> if (index and 1 == 0) 0 else 1 }
        val biomeIndices = packIndices(size = 4 * 4 * 4, bitsPerEntry = 1) { index -> if (index < 32) 0 else 1 }
        val chunk =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "xPos" to intTagOf(7),
                "yPos" to intTagOf(-4),
                "zPos" to intTagOf(-2),
                "LastUpdate" to longTagOf(11L),
                "InhabitedTime" to longTagOf(22L),
                "Status" to stringTagOf("minecraft:full"),
                "isLightOn" to byteTagOf(1),
                "Heightmaps" to compoundTagOf("WORLD_SURFACE" to longArrayTagOf(longArrayOf(1L, 2L, 3L))),
                "block_entities" to listTagOf(compoundTagOf("id" to stringTagOf("minecraft:chest"))),
                "entities" to listTagOf(compoundTagOf("id" to stringTagOf("minecraft:cow"))),
                "structures" to compoundTagOf("starts" to compoundTagOf()),
                "UpgradeData" to compoundTagOf("Indices" to compoundTagOf()),
                "blending_data" to compoundTagOf("old_noise" to byteTagOf(1)),
                "below_zero_retrogen" to compoundTagOf("target_status" to stringTagOf("minecraft:heightmaps")),
                "custom_root" to stringTagOf("keep-me"),
                "sections" to
                    listTagOf(
                        compoundTagOf(
                            "Y" to byteTagOf(0),
                            "block_states" to
                                compoundTagOf(
                                    "palette" to
                                        listTagOf(
                                            compoundTagOf("Name" to stringTagOf("minecraft:stone")),
                                            compoundTagOf(
                                                "Name" to stringTagOf("minecraft:oak_log"),
                                                "Properties" to compoundTagOf("axis" to stringTagOf("y")),
                                                "custom_entry" to intTagOf(9),
                                            ),
                                        ),
                                    "data" to longArrayTagOf(blockStateIndices),
                                    "block_states_extra" to stringTagOf("preserve"),
                                ),
                            "biomes" to
                                compoundTagOf(
                                    "palette" to listTagOf(stringTagOf("minecraft:plains"), stringTagOf("minecraft:desert")),
                                    "data" to longArrayTagOf(biomeIndices),
                                    "biomes_extra" to stringTagOf("preserve"),
                                ),
                            "BlockLight" to byteArrayTagOf(byteArrayOf(1, 2, 3)),
                            "SkyLight" to byteArrayTagOf(byteArrayOf(4, 5, 6)),
                            "starlight.blocklight_state" to intTagOf(3),
                        ),
                    ),
            )

        val decoded = ChunkCodec.decodeNamedChunkNbt(chunk.toByteArray("chunk"))

        assertEquals(ChunkCoordinate(7, -2), decoded.chunkCoordinate)
        assertEquals(4189, decoded.dataVersion)
        assertEquals(-4, decoded.minSectionY)
        assertEquals(11L, decoded.lastUpdateTime)
        assertEquals(22L, decoded.inhabitedTime)
        assertEquals("minecraft:full", decoded.status)
        assertEquals(true, decoded.lightCorrect)
        assertContentEquals(longArrayOf(1L, 2L, 3L), decoded.heightmaps.getValue("WORLD_SURFACE"))
        assertEquals(1, decoded.blockEntities.size)
        assertEquals(1, decoded.entities.size)
        assertNotNull(decoded.upgradeData)
        assertNotNull(decoded.blendingData)
        assertNotNull(decoded.belowZeroRetrogen)
        assertEquals("keep-me", (decoded.preservedUnknownTopLevelFields.getValue("custom_root") as one.wabbit.nbt.StringTag).value)
        assertEquals(false, "UpgradeData" in decoded.preservedUnknownTopLevelFields)
        assertEquals(false, "blending_data" in decoded.preservedUnknownTopLevelFields)
        assertEquals(false, "below_zero_retrogen" in decoded.preservedUnknownTopLevelFields)

        val section = decoded.section(0)
        assertNotNull(section)
        assertContentEquals(byteArrayOf(1, 2, 3), section.blockLight)
        assertContentEquals(byteArrayOf(4, 5, 6), section.skyLight)
        assertEquals(3, (section.preservedUnknownFields.getValue("starlight.blocklight_state") as one.wabbit.nbt.IntTag).value)

        val blockStates = section.blockStates
        assertNotNull(blockStates)
        assertEquals("minecraft:stone", blockStates[0].name)
        assertEquals("minecraft:oak_log", blockStates[1].name)
        assertEquals("y", blockStates[1].properties["axis"])
        assertEquals("minecraft:stone", section.blockStateAt(0, 0, 0)?.name)
        assertEquals("minecraft:oak_log", section.blockStateAt(1, 0, 0)?.name)
        assertEquals("preserve", (blockStates.preservedUnknownFields.getValue("block_states_extra") as one.wabbit.nbt.StringTag).value)
        assertEquals(9, (blockStates.palette[1].preservedUnknownFields.getValue("custom_entry") as one.wabbit.nbt.IntTag).value)

        val biomes = section.biomes
        assertNotNull(biomes)
        assertEquals("minecraft:plains", biomes[0].id)
        assertEquals("minecraft:desert", biomes[63].id)
        assertEquals("minecraft:plains", section.biomeAtBlock(0, 0, 0)?.id)
        assertEquals("minecraft:desert", section.biomeAtBlock(0, 15, 0)?.id)
    }

    @Test
    fun `decode understands legacy level wrapped chunk layout`() {
        val chunk =
            compoundTagOf(
                "DataVersion" to intTagOf(2865),
                "legacy_root" to stringTagOf("keep-root"),
                "Level" to
                    compoundTagOf(
                        "xPos" to intTagOf(7),
                        "zPos" to intTagOf(-2),
                        "LastUpdate" to longTagOf(11L),
                        "InhabitedTime" to longTagOf(22L),
                        "Status" to stringTagOf("full"),
                        "TileEntities" to listTagOf(compoundTagOf("id" to stringTagOf("minecraft:chest"))),
                        "Entities" to listTagOf(compoundTagOf("id" to stringTagOf("minecraft:cow"))),
                        "Structures" to compoundTagOf("Starts" to compoundTagOf()),
                        "Heightmaps" to compoundTagOf("WORLD_SURFACE" to longArrayTagOf(longArrayOf(1L, 2L, 3L))),
                        "Sections" to
                            listTagOf(
                                compoundTagOf(
                                    "Y" to byteTagOf(0),
                                    "block_states" to
                                        compoundTagOf(
                                            "palette" to listTagOf(compoundTagOf("Name" to stringTagOf("minecraft:stone"))),
                                        ),
                                ),
                            ),
                        "legacy_level" to stringTagOf("keep-level"),
                    ),
            )

        val decoded = ChunkCodec.decodeNamedChunkNbt(chunk.toByteArray("chunk"))

        assertEquals(ChunkCoordinate(7, -2), decoded.chunkCoordinate)
        assertEquals(2865, decoded.dataVersion)
        assertEquals(11L, decoded.lastUpdateTime)
        assertEquals(22L, decoded.inhabitedTime)
        assertEquals("full", decoded.status)
        assertEquals(listOf(0), decoded.sections.map { it.y })
        assertEquals(1, decoded.blockEntities.size)
        assertEquals(1, decoded.entities.size)
        assertEquals(setOf("WORLD_SURFACE"), decoded.heightmaps.keys)
        assertEquals(ChunkNbtLayout.LEVEL_WRAPPED, decoded.nbtLayout)
        assertEquals("Sections", decoded.fieldLayout.sectionsKey)
        assertEquals("TileEntities", decoded.fieldLayout.blockEntitiesKey)
        assertEquals("Entities", decoded.fieldLayout.entitiesKey)
        assertEquals("Structures", decoded.fieldLayout.structuresKey)
        assertEquals("keep-root", (decoded.preservedUnknownTopLevelFields["legacy_root"] as? one.wabbit.nbt.StringTag)?.value)
        assertEquals("keep-level", (decoded.preservedUnknownLevelFields["legacy_level"] as? one.wabbit.nbt.StringTag)?.value)
    }

    @Test
    fun `legacy level wrapped chunks preserve wrapper shape and unknown field separation on round trip`() {
        val chunk =
            compoundTagOf(
                "DataVersion" to intTagOf(2865),
                "shared" to stringTagOf("root-value"),
                "Level" to
                    compoundTagOf(
                        "xPos" to intTagOf(7),
                        "zPos" to intTagOf(-2),
                        "Sections" to
                            listTagOf(
                                compoundTagOf(
                                    "Y" to byteTagOf(0),
                                    "block_states" to
                                        compoundTagOf(
                                            "palette" to listTagOf(compoundTagOf("Name" to stringTagOf("minecraft:stone"))),
                                        ),
                                ),
                            ),
                        "TileEntities" to listTagOf(compoundTagOf("id" to stringTagOf("minecraft:chest"))),
                        "Entities" to listTagOf(compoundTagOf("id" to stringTagOf("minecraft:cow"))),
                        "Structures" to compoundTagOf("Starts" to compoundTagOf()),
                        "shared" to stringTagOf("level-value"),
                    ),
            )

        val decoded = ChunkCodec.decodeNamedChunkNbt(chunk.toByteArray("chunk"))
        val encodedRoot = NBTSerialization.fromByteArray(ChunkCodec.encodeNamedChunkNbt(decoded)) as CompoundTag
        val encodedLevel = encodedRoot["Level"] as? CompoundTag
        assertNotNull(encodedLevel)

        assertEquals("root-value", (decoded.preservedUnknownTopLevelFields["shared"] as? one.wabbit.nbt.StringTag)?.value)
        assertEquals("level-value", (decoded.preservedUnknownLevelFields["shared"] as? one.wabbit.nbt.StringTag)?.value)
        assertEquals(null, encodedRoot["xPos"])
        assertEquals(7, (encodedLevel["xPos"] as? one.wabbit.nbt.IntTag)?.value)
        assertTrue("Sections" in encodedLevel.value)
        assertTrue("TileEntities" in encodedLevel.value)
        assertTrue("Structures" in encodedLevel.value)
        assertEquals("root-value", (encodedRoot["shared"] as? one.wabbit.nbt.StringTag)?.value)
        assertEquals("level-value", (encodedLevel["shared"] as? one.wabbit.nbt.StringTag)?.value)
    }

    @Test
    fun `mutable chunk uses copy on write and round trips mutations`() {
        val chunk =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "xPos" to intTagOf(7),
                "zPos" to intTagOf(-2),
                "custom_root" to stringTagOf("keep-me"),
                "sections" to
                    listTagOf(
                        compoundTagOf(
                            "Y" to byteTagOf(0),
                            "block_states" to
                                compoundTagOf(
                                    "palette" to
                                        listTagOf(
                                            compoundTagOf("Name" to stringTagOf("minecraft:stone")),
                                            compoundTagOf("Name" to stringTagOf("minecraft:dirt")),
                                        ),
                                    "data" to longArrayTagOf(packIndices(size = ChunkSectionLayout.BLOCKS_PER_SECTION, bitsPerEntry = 4) { 0 }),
                                    "block_states_extra" to stringTagOf("preserve"),
                                ),
                            "biomes" to
                                compoundTagOf(
                                    "palette" to listTagOf(stringTagOf("minecraft:plains")),
                                ),
                            "section_extra" to stringTagOf("keep-section"),
                        ),
                    ),
            )

        val mutable = ChunkCodec.decodeNamedChunkNbt(chunk.toByteArray("chunk")).toMutable()
        val section = mutable.section(0)
        assertNotNull(section)

        val stoneBefore = section.blockStateAt(0, 0, 0)
        assertNotNull(stoneBefore)
        assertEquals("minecraft:stone", stoneBefore.name)

        section.setBlockStateAt(
            1,
            0,
            0,
            BlockStateRef(
                name = "minecraft:oak_log",
                properties = mapOf("axis" to "x"),
                preservedUnknownFields = emptyMap(),
                rawTag = compoundTagOf("Name" to stringTagOf("minecraft:oak_log")),
            ),
        )
        section.setBiomeAtBlock(
            0,
            15,
            0,
            BiomeRef("minecraft:desert", stringTagOf("minecraft:desert")),
        )

        val roundTrip = ChunkCodec.decodeNamedChunkNbt(ChunkCodec.encodeNamedChunkNbt(mutable.toImmutable()))
        val roundTripSection = roundTrip.section(0)
        assertNotNull(roundTripSection)
        assertEquals("minecraft:stone", roundTripSection.blockStateAt(0, 0, 0)?.name)
        assertEquals("minecraft:oak_log", roundTripSection.blockStateAt(1, 0, 0)?.name)
        assertEquals("x", roundTripSection.blockStateAt(1, 0, 0)?.properties?.get("axis"))
        assertEquals("minecraft:desert", roundTripSection.biomeAtBlock(0, 15, 0)?.id)
        assertEquals("preserve", (roundTripSection.blockStates?.preservedUnknownFields?.getValue("block_states_extra") as one.wabbit.nbt.StringTag).value)
        assertEquals("keep-section", (roundTripSection.preservedUnknownFields.getValue("section_extra") as one.wabbit.nbt.StringTag).value)
        assertEquals("keep-me", (roundTrip.preservedUnknownTopLevelFields.getValue("custom_root") as one.wabbit.nbt.StringTag).value)
    }

    @Test
    fun `no-op mutable writes preserve original palette shape and unused entries`() {
        val chunk =
            compoundTagOf(
                "xPos" to intTagOf(7),
                "zPos" to intTagOf(-2),
                "sections" to
                    listTagOf(
                        compoundTagOf(
                            "Y" to byteTagOf(0),
                            "block_states" to
                                compoundTagOf(
                                    "palette" to
                                        listTagOf(
                                            compoundTagOf("Name" to stringTagOf("minecraft:stone")),
                                            compoundTagOf("Name" to stringTagOf("minecraft:dirt")),
                                            compoundTagOf(
                                                "Name" to stringTagOf("minecraft:gold_block"),
                                                "future_field" to stringTagOf("keep-unused"),
                                            ),
                                        ),
                                    "data" to longArrayTagOf(packIndices(size = ChunkSectionLayout.BLOCKS_PER_SECTION, bitsPerEntry = 4) { if (it == 1) 1 else 0 }),
                                ),
                        ),
                    ),
            )

        val mutable = ChunkCodec.decodeNamedChunkNbt(chunk.toByteArray("chunk")).toMutable()
        val section = mutable.section(0)
        assertNotNull(section)
        val existing = section.blockStateAt(0, 0, 0)
        assertNotNull(existing)

        section.setBlockStateAt(0, 0, 0, existing)

        val frozen = mutable.toImmutable()
        val frozenBlockStates = frozen.section(0)?.blockStates
        assertNotNull(frozenBlockStates)
        assertEquals(3, frozenBlockStates.palette.size)
        assertEquals(3, frozenBlockStates.rawPaletteTags.size)
        assertEquals(
            "keep-unused",
            (frozenBlockStates.palette[2].preservedUnknownFields["future_field"] as? one.wabbit.nbt.StringTag)?.value,
        )
    }

    @Test
    fun `opaque round trip preserves wrong typed known root and section fields`() {
        val chunk =
            compoundTagOf(
                "xPos" to intTagOf(7),
                "zPos" to intTagOf(-2),
                "Heightmaps" to stringTagOf("wrong-type-heightmaps"),
                "structures" to intTagOf(12),
                "block_entities" to stringTagOf("wrong-type-block-entities"),
                "entities" to intTagOf(34),
                "sections" to
                    listTagOf(
                        compoundTagOf(
                            "Y" to byteTagOf(0),
                            "block_states" to stringTagOf("wrong-type-block-states"),
                            "biomes" to intTagOf(9),
                            "BlockLight" to stringTagOf("wrong-type-blocklight"),
                            "SkyLight" to intTagOf(7),
                        ),
                    ),
            )

        val decoded = ChunkCodec.decodeNamedChunkNbt(chunk.toByteArray("chunk"))
        val section = decoded.section(0)
        assertNotNull(section)

        assertEquals("wrong-type-heightmaps", (decoded.preservedUnknownTopLevelFields["Heightmaps"] as? one.wabbit.nbt.StringTag)?.value)
        assertEquals(12, (decoded.preservedUnknownTopLevelFields["structures"] as? one.wabbit.nbt.IntTag)?.value)
        assertEquals(
            "wrong-type-block-entities",
            (decoded.preservedUnknownTopLevelFields["block_entities"] as? one.wabbit.nbt.StringTag)?.value,
        )
        assertEquals(34, (decoded.preservedUnknownTopLevelFields["entities"] as? one.wabbit.nbt.IntTag)?.value)
        assertEquals("wrong-type-block-states", (section.preservedUnknownFields["block_states"] as? one.wabbit.nbt.StringTag)?.value)
        assertEquals(9, (section.preservedUnknownFields["biomes"] as? one.wabbit.nbt.IntTag)?.value)
        assertEquals("wrong-type-blocklight", (section.preservedUnknownFields["BlockLight"] as? one.wabbit.nbt.StringTag)?.value)
        assertEquals(7, (section.preservedUnknownFields["SkyLight"] as? one.wabbit.nbt.IntTag)?.value)

        val roundTrip = ChunkCodec.decodeNamedChunkNbt(ChunkCodec.encodeNamedChunkNbt(decoded))
        val roundTripSection = roundTrip.section(0)
        assertNotNull(roundTripSection)
        assertEquals("wrong-type-heightmaps", (roundTrip.preservedUnknownTopLevelFields["Heightmaps"] as? one.wabbit.nbt.StringTag)?.value)
        assertEquals(12, (roundTrip.preservedUnknownTopLevelFields["structures"] as? one.wabbit.nbt.IntTag)?.value)
        assertEquals(
            "wrong-type-block-entities",
            (roundTrip.preservedUnknownTopLevelFields["block_entities"] as? one.wabbit.nbt.StringTag)?.value,
        )
        assertEquals(34, (roundTrip.preservedUnknownTopLevelFields["entities"] as? one.wabbit.nbt.IntTag)?.value)
        assertEquals("wrong-type-block-states", (roundTripSection.preservedUnknownFields["block_states"] as? one.wabbit.nbt.StringTag)?.value)
        assertEquals(9, (roundTripSection.preservedUnknownFields["biomes"] as? one.wabbit.nbt.IntTag)?.value)
        assertEquals("wrong-type-blocklight", (roundTripSection.preservedUnknownFields["BlockLight"] as? one.wabbit.nbt.StringTag)?.value)
        assertEquals(7, (roundTripSection.preservedUnknownFields["SkyLight"] as? one.wabbit.nbt.IntTag)?.value)
    }

    @Test
    fun `opaque round trip preserves wrong typed lowercase sections when no typed sections decode`() {
        val chunk =
            compoundTagOf(
                "xPos" to intTagOf(7),
                "zPos" to intTagOf(-2),
                "sections" to stringTagOf("wrong-type-sections"),
            )

        val decoded = ChunkCodec.decodeNamedChunkNbt(chunk.toByteArray("chunk"))
        val reencoded = NBTSerialization.fromByteArray(ChunkCodec.encodeNamedChunkNbt(decoded)) as CompoundTag

        assertEquals("wrong-type-sections", (reencoded["sections"] as? one.wabbit.nbt.StringTag)?.value)
    }

    @Test
    fun `encode preserves wrong typed blockstate properties when untouched`() {
        val chunk =
            compoundTagOf(
                "xPos" to intTagOf(7),
                "zPos" to intTagOf(-2),
                "sections" to
                    listTagOf(
                        compoundTagOf(
                            "Y" to byteTagOf(0),
                            "block_states" to
                                compoundTagOf(
                                    "palette" to
                                        listTagOf(
                                            compoundTagOf(
                                                "Name" to stringTagOf("minecraft:stone"),
                                                "Properties" to intTagOf(5),
                                            ),
                                        ),
                                ),
                        ),
                    ),
            )

        val decoded = ChunkCodec.decodeNamedChunkNbt(chunk.toByteArray("chunk"))
        val reencoded =
            Tag.fromByteArray(
                ChunkCodec.encodeNamedChunkNbt(decoded),
            ) as CompoundTag
        val firstSection = (reencoded["sections"] as ListTag<*>).value.first() as CompoundTag
        val blockStates = firstSection["block_states"] as CompoundTag
        val paletteEntry = ((blockStates["palette"] as ListTag<*>).value.first()) as CompoundTag
        assertEquals(5, (paletteEntry["Properties"] as? one.wabbit.nbt.IntTag)?.value)
    }

    @Test
    fun `array backed chunk values use structural equality and hash codes`() {
        val blockStates =
            PaletteContainer(
                palette = listOf(BlockStateRef("minecraft:stone", emptyMap(), emptyMap(), compoundTagOf("Name" to stringTagOf("minecraft:stone")))),
                storage = PackedIndexStorage(size = 4, bitsPerEntry = 1, data = longArrayOf(0L)),
                logicalSize = 4,
                preservedUnknownFields = emptyMap(),
                rawPaletteTags = emptyList(),
            )
        val leftSection =
            ChunkSection(
                y = 0,
                blockStates = blockStates,
                biomes = null,
                blockLight = byteArrayOf(1, 2, 3),
                skyLight = byteArrayOf(4, 5, 6),
                preservedUnknownFields = emptyMap(),
            )
        val rightSection =
            ChunkSection(
                y = 0,
                blockStates =
                    blockStates.copy(
                        storage = PackedIndexStorage(size = 4, bitsPerEntry = 1, data = longArrayOf(0L)),
                    ),
                biomes = null,
                blockLight = byteArrayOf(1, 2, 3),
                skyLight = byteArrayOf(4, 5, 6),
                preservedUnknownFields = emptyMap(),
            )

        assertEquals(leftSection, rightSection)
        assertEquals(leftSection.hashCode(), rightSection.hashCode())

        val leftChunk =
            ChunkDataEnvelope(
                chunkCoordinate = ChunkCoordinate(1, 2),
                dataVersion = 4189,
                status = "minecraft:full",
                minSectionY = 0,
                lastUpdateTime = 1L,
                inhabitedTime = 2L,
                lightCorrect = true,
                sections = listOf(leftSection),
                heightmaps = linkedMapOf("WORLD_SURFACE" to longArrayOf(1L, 2L, 3L)),
                blockEntities = emptyList(),
                entities = emptyList(),
                structures = null,
                blendingData = null,
                belowZeroRetrogen = null,
                upgradeData = null,
                preservedUnknownTopLevelFields = emptyMap(),
            )
        val rightChunk =
            leftChunk.copy(
                sections = listOf(rightSection),
                heightmaps = linkedMapOf("WORLD_SURFACE" to longArrayOf(1L, 2L, 3L)),
            )

        assertEquals(leftChunk, rightChunk)
        assertEquals(leftChunk.hashCode(), rightChunk.hashCode())
        assertEquals(1, linkedSetOf(leftChunk, rightChunk).size)
        assertTrue(linkedMapOf(leftChunk to "value").containsKey(rightChunk))
    }

    @Test
    fun `fresh section block writes only change the target block`() {
        val section = MutableChunkSection(y = 0)

        section.setBlockStateAt(
            1,
            0,
            0,
            BlockStateRef(
                name = "minecraft:oak_log",
                properties = mapOf("axis" to "x"),
                preservedUnknownFields = emptyMap(),
                rawTag = compoundTagOf("Name" to stringTagOf("minecraft:oak_log")),
            ),
        )

        assertEquals("minecraft:air", section.blockStateAt(0, 0, 0)?.name)
        assertEquals("minecraft:oak_log", section.blockStateAt(1, 0, 0)?.name)
        assertEquals("minecraft:air", section.blockStateAt(2, 0, 0)?.name)
    }

    @Test
    fun `fresh section biome writes require an explicit default biome`() {
        val section = MutableChunkSection(y = 0)
        val desert = BiomeRef("minecraft:desert", stringTagOf("minecraft:desert"))

        assertFailsWith<IllegalStateException> {
            section.setBiomeAtBlock(0, 0, 0, desert)
        }

        section.setBiomeAtBlock(
            0,
            0,
            0,
            value = desert,
            defaultBiome = BiomeRef("minecraft:plains", stringTagOf("minecraft:plains")),
        )

        assertEquals("minecraft:desert", section.biomeAtBlock(0, 0, 0)?.id)
        assertEquals("minecraft:plains", section.biomeAtBlock(4, 0, 0)?.id)
    }

    @Test
    fun `decode rejects chunks missing required coordinates`() {
        val missingX =
            compoundTagOf(
                "zPos" to intTagOf(3),
                "sections" to listTagOf(compoundTagOf("Y" to intTagOf(0))),
            )
        val missingZ =
            compoundTagOf(
                "xPos" to intTagOf(2),
                "sections" to listTagOf(compoundTagOf("Y" to intTagOf(0))),
            )

        assertFailsWith<ChunkDecodeException> {
            ChunkCodec.decodeNamedChunkNbt(missingX.toByteArray("chunk"))
        }
        assertFailsWith<ChunkDecodeException> {
            ChunkCodec.decodeNamedChunkNbt(missingZ.toByteArray("chunk"))
        }
    }

    @Test
    fun `decode rejects out of range long integer like fields`() {
        val overflowingCoordinates =
            compoundTagOf(
                "xPos" to longTagOf(Int.MAX_VALUE.toLong() + 1L),
                "zPos" to intTagOf(3),
                "sections" to listTagOf(compoundTagOf("Y" to intTagOf(0))),
            )
        val overflowingSectionY =
            compoundTagOf(
                "xPos" to intTagOf(2),
                "zPos" to intTagOf(3),
                "sections" to listTagOf(compoundTagOf("Y" to longTagOf(Int.MIN_VALUE.toLong() - 1L))),
            )
        val overflowingDataVersion =
            compoundTagOf(
                "DataVersion" to longTagOf(Int.MAX_VALUE.toLong() + 1L),
                "xPos" to intTagOf(2),
                "zPos" to intTagOf(3),
                "sections" to listTagOf(compoundTagOf("Y" to intTagOf(0))),
            )

        assertFailsWith<ChunkDecodeException> {
            ChunkCodec.decodeNamedChunkNbt(overflowingCoordinates.toByteArray("chunk"))
        }
        assertFailsWith<ChunkDecodeException> {
            ChunkCodec.decodeNamedChunkNbt(overflowingSectionY.toByteArray("chunk"))
        }
        assertFailsWith<ChunkDecodeException> {
            ChunkCodec.decodeNamedChunkNbt(overflowingDataVersion.toByteArray("chunk"))
        }
    }

    @Test
    fun `decode rejects sections missing Y and multi-entry palettes without packed data`() {
        val missingSectionY =
            compoundTagOf(
                "xPos" to intTagOf(2),
                "zPos" to intTagOf(3),
                "sections" to listTagOf(compoundTagOf()),
            )
        val missingBlockStateData =
            compoundTagOf(
                "xPos" to intTagOf(2),
                "zPos" to intTagOf(3),
                "sections" to
                    listTagOf(
                        compoundTagOf(
                            "Y" to intTagOf(0),
                            "block_states" to
                                compoundTagOf(
                                    "palette" to
                                        listTagOf(
                                            compoundTagOf("Name" to stringTagOf("minecraft:stone")),
                                            compoundTagOf("Name" to stringTagOf("minecraft:dirt")),
                                        ),
                                ),
                        ),
                    ),
            )
        val missingBiomeData =
            compoundTagOf(
                "xPos" to intTagOf(2),
                "zPos" to intTagOf(3),
                "sections" to
                    listTagOf(
                        compoundTagOf(
                            "Y" to intTagOf(0),
                            "biomes" to
                                compoundTagOf(
                                    "palette" to listTagOf(stringTagOf("minecraft:plains"), stringTagOf("minecraft:desert")),
                                ),
                        ),
                    ),
            )

        assertFailsWith<ChunkDecodeException> {
            ChunkCodec.decodeNamedChunkNbt(missingSectionY.toByteArray("chunk"))
        }
        assertFailsWith<ChunkDecodeException> {
            ChunkCodec.decodeNamedChunkNbt(missingBlockStateData.toByteArray("chunk"))
        }
        assertFailsWith<ChunkDecodeException> {
            ChunkCodec.decodeNamedChunkNbt(missingBiomeData.toByteArray("chunk"))
        }
    }

    @Test
    fun `decode rejects empty block state and biome palettes with chunk decode exceptions`() {
        val emptyBlockStatePalette =
            compoundTagOf(
                "xPos" to intTagOf(2),
                "zPos" to intTagOf(3),
                "sections" to
                    listTagOf(
                        compoundTagOf(
                            "Y" to intTagOf(0),
                            "block_states" to compoundTagOf("palette" to ListTag(TagType.Compound, mutableListOf())),
                        ),
                    ),
            )
        val emptyBiomePalette =
            compoundTagOf(
                "xPos" to intTagOf(2),
                "zPos" to intTagOf(3),
                "sections" to
                    listTagOf(
                        compoundTagOf(
                            "Y" to intTagOf(0),
                            "biomes" to compoundTagOf("palette" to ListTag(TagType.String, mutableListOf())),
                        ),
                    ),
            )

        assertFailsWith<ChunkDecodeException> {
            ChunkCodec.decodeNamedChunkNbt(emptyBlockStatePalette.toByteArray("chunk"))
        }
        assertFailsWith<ChunkDecodeException> {
            ChunkCodec.decodeNamedChunkNbt(emptyBiomePalette.toByteArray("chunk"))
        }
    }

    @Test
    fun `opaque round trip preserves non-string blockstate properties unknown heightmaps and section y tag type`() {
        val chunk =
            compoundTagOf(
                "xPos" to intTagOf(2),
                "zPos" to intTagOf(3),
                "Heightmaps" to
                    compoundTagOf(
                        "WORLD_SURFACE" to longArrayTagOf(longArrayOf(1L, 2L)),
                        "future_heightmap_meta" to compoundTagOf("kind" to stringTagOf("custom")),
                    ),
                "sections" to
                    listTagOf(
                        compoundTagOf(
                            "Y" to intTagOf(7),
                            "block_states" to
                                compoundTagOf(
                                    "palette" to
                                        listTagOf(
                                            compoundTagOf(
                                                "Name" to stringTagOf("minecraft:oak_log"),
                                                "Properties" to
                                                    compoundTagOf(
                                                        "axis" to stringTagOf("x"),
                                                        "future_numeric_property" to intTagOf(99),
                                                    ),
                                            ),
                                        ),
                                ),
                        ),
                    ),
            )

        val decoded = ChunkCodec.decodeNamedChunkNbt(chunk.toByteArray("chunk"))
        val reencoded = Tag.fromByteArray(ChunkCodec.encodeNamedChunkNbt(decoded)) as CompoundTag

        val heightmaps = reencoded["Heightmaps"] as? CompoundTag
        assertEquals(
            "custom",
            ((heightmaps?.get("future_heightmap_meta") as? CompoundTag)?.get("kind") as? one.wabbit.nbt.StringTag)?.value,
        )

        val section = ((reencoded["sections"] as? one.wabbit.nbt.ListTag<*>)?.value?.singleOrNull() as? CompoundTag)
        assertEquals(one.wabbit.nbt.TagType.Int, section?.get("Y")?.type)

        val paletteEntry =
            ((((section?.get("block_states") as? CompoundTag)?.get("palette") as? one.wabbit.nbt.ListTag<*>)?.value?.singleOrNull()) as? CompoundTag)
        val properties = paletteEntry?.get("Properties") as? CompoundTag
        assertEquals("x", (properties?.get("axis") as? one.wabbit.nbt.StringTag)?.value)
        assertEquals(99, (properties?.get("future_numeric_property") as? one.wabbit.nbt.IntTag)?.value)
    }
}

private fun packIndices(
    size: Int,
    bitsPerEntry: Int,
    valueAt: (Int) -> Int,
): LongArray {
    val longs = LongArray((size * bitsPerEntry + 63) / 64)
    val mask = (1uL shl bitsPerEntry) - 1uL
    for (index in 0 until size) {
        val value = valueAt(index).toULong() and mask
        val bitIndex = index * bitsPerEntry
        val longIndex = bitIndex ushr 6
        val bitOffset = bitIndex and 63
        longs[longIndex] = (longs[longIndex].toULong() or (value shl bitOffset)).toLong()
        if (bitOffset + bitsPerEntry > 64) {
            longs[longIndex + 1] =
                (
                    longs[longIndex + 1].toULong() or
                        (value shr (64 - bitOffset))
                ).toLong()
        }
    }
    return longs
}
