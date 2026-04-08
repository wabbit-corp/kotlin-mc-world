package one.wabbit.mcworld.chunk

import one.wabbit.mcworld.compat.WorldCompatibilityProfile
import one.wabbit.mcworld.compat.WorldCompatibilityProfiles
import one.wabbit.nbt.ByteTag
import one.wabbit.nbt.CompoundTag
import one.wabbit.nbt.IntTag
import one.wabbit.nbt.ListTag
import one.wabbit.nbt.LongArrayTag
import one.wabbit.nbt.LongTag
import one.wabbit.nbt.ShortTag
import one.wabbit.nbt.StringTag
import one.wabbit.nbt.Tag
import one.wabbit.nbt.TagType
import one.wabbit.nbt.byteArrayTagOf
import one.wabbit.nbt.byteTagOf
import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.intTagOf
import one.wabbit.nbt.listTagOf
import one.wabbit.nbt.longArrayTagOf
import one.wabbit.nbt.longTagOf
import one.wabbit.nbt.shortTagOf
import one.wabbit.nbt.stringTagOf

object ChunkCodec {
    fun decodeNamedChunkNbt(
        bytes: ByteArray,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): ChunkDataEnvelope {
        val root =
            Tag.fromByteArray(bytes) as? CompoundTag
                ?: throw ChunkDecodeException("Named chunk NBT root must be a TAG_Compound")
        return decode(root, compatibility)
    }

    fun encodeNamedChunkNbt(
        chunk: ChunkDataEnvelope,
        rootName: String = "chunk",
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): ByteArray = encode(chunk, compatibility).toByteArray(rootName)

    fun decode(
        root: CompoundTag,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): ChunkDataEnvelope {
        val level = root["Level"] as? CompoundTag
        val content = level ?: root
        val sections = decodeSections(content.listOfCompounds("sections", "Sections"))
        val (heightmaps, preservedUnknownHeightmapFields) = decodeHeightmaps(content["Heightmaps"] as? CompoundTag)
        val dataVersion = root.getInt("DataVersion")
        compatibility.validateDataVersion(dataVersion, "Chunk")
        val xPos = content.getInt("xPos") ?: throw ChunkDecodeException("Chunk is missing required xPos")
        val zPos = content.getInt("zPos") ?: throw ChunkDecodeException("Chunk is missing required zPos")
        return ChunkDataEnvelope(
            chunkCoordinate = ChunkCoordinate(x = xPos, z = zPos),
            dataVersion = dataVersion,
            status = content.getString("Status"),
            minSectionY = content.getInt("yPos"),
            lastUpdateTime = content.getLong("LastUpdate"),
            inhabitedTime = content.getLong("InhabitedTime"),
            lightCorrect = (content.getByte("isLightOn") ?: 0) != 0.toByte(),
            sections = sections.sortedBy { it.y },
            heightmaps = heightmaps,
            blockEntities = content.listOfCompounds("block_entities", "TileEntities"),
            entities = content.listOfCompounds("entities", "Entities"),
            structures = content.firstCompound("structures", "Structures"),
            blendingData = content.firstTag("blending_data"),
            belowZeroRetrogen = content.firstTag("below_zero_retrogen"),
            upgradeData = content.firstTag("UpgradeData"),
            preservedUnknownTopLevelFields = decodePreservedUnknownTopLevelFields(root, level),
            preservedUnknownHeightmapFields = preservedUnknownHeightmapFields,
        )
    }

    fun encode(
        chunk: ChunkDataEnvelope,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): CompoundTag {
        compatibility.validateDataVersion(chunk.dataVersion, "Chunk")
        val values = LinkedHashMap<String, Tag>()
        values.putAll(chunk.preservedUnknownTopLevelFields)

        chunk.dataVersion?.let { values["DataVersion"] = one.wabbit.nbt.intTagOf(it) }
        values["xPos"] = one.wabbit.nbt.intTagOf(chunk.chunkCoordinate.x)
        chunk.minSectionY?.let { values["yPos"] = one.wabbit.nbt.intTagOf(it) }
        values["zPos"] = one.wabbit.nbt.intTagOf(chunk.chunkCoordinate.z)
        chunk.lastUpdateTime?.let { values["LastUpdate"] = longTagOf(it) }
        chunk.inhabitedTime?.let { values["InhabitedTime"] = longTagOf(it) }
        chunk.status?.let { values["Status"] = stringTagOf(it) }
        if (chunk.lightCorrect) {
            values["isLightOn"] = byteTagOf(1)
        } else {
            values.remove("isLightOn")
        }

        values["sections"] = listTagOf(chunk.sections.sortedBy { it.y }.map(::encodeSection))

        if (chunk.blockEntities.isNotEmpty()) {
            values["block_entities"] = listTagOf(chunk.blockEntities)
        } else {
            values.remove("block_entities")
        }
        if (chunk.entities.isNotEmpty()) {
            values["entities"] = listTagOf(chunk.entities)
        } else {
            values.remove("entities")
        }
        chunk.structures?.let { values["structures"] = it } ?: values.remove("structures")
        if (chunk.heightmaps.isNotEmpty()) {
            val heightmapValues = LinkedHashMap<String, Tag>()
            heightmapValues.putAll(chunk.preservedUnknownHeightmapFields)
            for ((key, value) in chunk.heightmaps) {
                heightmapValues[key] = longArrayTagOf(value.copyOf())
            }
            values["Heightmaps"] = CompoundTag(heightmapValues.toMutableMap())
        } else if (chunk.preservedUnknownHeightmapFields.isNotEmpty()) {
            values["Heightmaps"] = CompoundTag(LinkedHashMap(chunk.preservedUnknownHeightmapFields).toMutableMap())
        } else {
            values.remove("Heightmaps")
        }
        chunk.upgradeData?.let { values["UpgradeData"] = it } ?: values.remove("UpgradeData")
        chunk.blendingData?.let { values["blending_data"] = it } ?: values.remove("blending_data")
        chunk.belowZeroRetrogen?.let { values["below_zero_retrogen"] = it } ?: values.remove("below_zero_retrogen")

        return CompoundTag(values.toMutableMap())
    }

    private fun decodeSections(sectionTags: List<CompoundTag>): List<ChunkSection> =
        sectionTags.map { section ->
            val rawYTag = section["Y"] ?: throw ChunkDecodeException("Chunk section is missing required Y")
            ChunkSection(
                y = rawYTag.intLike() ?: throw ChunkDecodeException("Chunk section Y must be numeric"),
                blockStates = decodeBlockStateContainer(section["block_states"] as? CompoundTag),
                biomes = decodeBiomeContainer(section["biomes"] as? CompoundTag),
                blockLight = section.getByteArray("BlockLight"),
                skyLight = section.getByteArray("SkyLight"),
                preservedUnknownFields =
                    section.value.filterKeys {
                        it !in setOf("Y", "block_states", "biomes", "BlockLight", "SkyLight")
                    },
                rawYTag = rawYTag,
            )
        }

    private fun decodePreservedUnknownTopLevelFields(
        root: CompoundTag,
        level: CompoundTag?,
    ): Map<String, Tag> {
        val preserved = LinkedHashMap<String, Tag>()
        preserved.putAll(
            root.value.filterKeys {
                it !in setOf("DataVersion", "Level")
            },
        )
        if (level == null) {
            preserved.keys.removeAll(
                setOf(
                    "xPos",
                    "yPos",
                    "zPos",
                    "LastUpdate",
                    "InhabitedTime",
                    "Status",
                    "sections",
                    "isLightOn",
                    "block_entities",
                    "entities",
                    "structures",
                    "Heightmaps",
                    "UpgradeData",
                    "blending_data",
                    "below_zero_retrogen",
                ),
            )
        } else {
            preserved.putAll(
                level.value.filterKeys {
                    it !in setOf(
                        "xPos",
                        "yPos",
                        "zPos",
                        "LastUpdate",
                        "InhabitedTime",
                        "Status",
                        "sections",
                        "Sections",
                        "isLightOn",
                        "block_entities",
                        "TileEntities",
                        "entities",
                        "Entities",
                        "structures",
                        "Structures",
                        "Heightmaps",
                        "UpgradeData",
                        "blending_data",
                        "below_zero_retrogen",
                    )
                },
            )
        }
        return preserved
    }

    private fun decodeBlockStateContainer(container: CompoundTag?): PaletteContainer<BlockStateRef>? {
        container ?: return null
        val paletteTag =
            container["palette"] as? ListTag<*>
                ?: throw ChunkDecodeException("block_states palette must be a TAG_List")
        val rawPaletteTags = paletteTag.value.toList()
        require(rawPaletteTags.isNotEmpty()) { "block_states palette must not be empty" }
        val palette =
            rawPaletteTags.map { tag ->
                val compound = tag as? CompoundTag ?: throw ChunkDecodeException("block_states palette entries must be TAG_Compound")
                val name = compound.getString("Name") ?: throw ChunkDecodeException("Block state palette entry is missing Name")
                val propertiesTag = compound["Properties"] as? CompoundTag
                val properties = LinkedHashMap<String, String>()
                if (propertiesTag != null) {
                    for ((key, value) in propertiesTag.value) {
                        if (value is StringTag) {
                            properties[key] = value.value
                        }
                    }
                }
                BlockStateRef(
                    name = name,
                    properties = properties,
                    preservedUnknownFields = compound.value.filterKeys { it !in setOf("Name", "Properties") },
                    rawTag = compound,
                )
            }
        val storage =
            container
                .getLongArray("data")
                ?.takeIf { it.isNotEmpty() }
                ?.let {
                    try {
                        PackedIndexStorage.fromPackedLongArray(ChunkSectionLayout.BLOCKS_PER_SECTION, it)
                    } catch (e: IllegalArgumentException) {
                        throw ChunkDecodeException("Invalid block_states packed data: ${e.message}")
                    }
                }
        if (palette.size > 1 && storage == null) {
            throw ChunkDecodeException("block_states with palette size ${palette.size} must include packed data")
        }
        return PaletteContainer(
            palette = palette,
            storage = storage,
            logicalSize = ChunkSectionLayout.BLOCKS_PER_SECTION,
            preservedUnknownFields = container.value.filterKeys { it !in setOf("palette", "data") },
            rawPaletteTags = rawPaletteTags,
        )
    }

    private fun decodeBiomeContainer(container: CompoundTag?): PaletteContainer<BiomeRef>? {
        container ?: return null
        val paletteTag =
            container["palette"] as? ListTag<*>
                ?: throw ChunkDecodeException("biomes palette must be a TAG_List")
        val rawPaletteTags = paletteTag.value.toList()
        require(rawPaletteTags.isNotEmpty()) { "biomes palette must not be empty" }
        val palette =
            rawPaletteTags.map { tag ->
                when (tag) {
                    is StringTag -> BiomeRef(tag.value, tag)
                    is CompoundTag -> {
                        val name = tag.getString("Name") ?: throw ChunkDecodeException("Biome palette compound entry is missing Name")
                        BiomeRef(name, tag)
                    }
                    else -> throw ChunkDecodeException("Unsupported biome palette entry type ${tag.type.name}")
                }
            }
        val storage =
            container
                .getLongArray("data")
                ?.takeIf { it.isNotEmpty() }
                ?.let {
                    try {
                        PackedIndexStorage.fromPackedLongArray(ChunkSectionLayout.BIOMES_PER_SECTION, it)
                    } catch (e: IllegalArgumentException) {
                        throw ChunkDecodeException("Invalid biomes packed data: ${e.message}")
                    }
                }
        if (palette.size > 1 && storage == null) {
            throw ChunkDecodeException("biomes with palette size ${palette.size} must include packed data")
        }
        return PaletteContainer(
            palette = palette,
            storage = storage,
            logicalSize = ChunkSectionLayout.BIOMES_PER_SECTION,
            preservedUnknownFields = container.value.filterKeys { it !in setOf("palette", "data") },
            rawPaletteTags = rawPaletteTags,
        )
    }

    private fun decodeHeightmaps(heightmapsTag: CompoundTag?): Pair<Map<String, LongArray>, Map<String, Tag>> {
        heightmapsTag ?: return emptyMap<String, LongArray>() to emptyMap()
        val known = LinkedHashMap<String, LongArray>()
        val unknown = LinkedHashMap<String, Tag>()
        for ((key, value) in heightmapsTag.value) {
            if (value is LongArrayTag) {
                known[key] = value.value
            } else {
                unknown[key] = value
            }
        }
        return known to unknown
    }

    private fun <T> List<T>?.orEmpty(): List<T> = this ?: emptyList()

    private fun encodeSection(section: ChunkSection): CompoundTag {
        val values = LinkedHashMap<String, Tag>()
        values.putAll(section.preservedUnknownFields)
        section.blockStates?.let { values["block_states"] = encodeBlockStateContainer(it) } ?: values.remove("block_states")
        section.biomes?.let { values["biomes"] = encodeBiomeContainer(it) } ?: values.remove("biomes")
        section.blockLight?.let { values["BlockLight"] = byteArrayTagOf(it.copyOf()) } ?: values.remove("BlockLight")
        section.skyLight?.let { values["SkyLight"] = byteArrayTagOf(it.copyOf()) } ?: values.remove("SkyLight")
        values["Y"] = encodeIntLike(section.y, section.rawYTag)
        return CompoundTag(values.toMutableMap())
    }

    private fun encodeBlockStateContainer(container: PaletteContainer<BlockStateRef>): CompoundTag {
        val values = LinkedHashMap<String, Tag>()
        values.putAll(container.preservedUnknownFields)
        values["palette"] = listTagOf(container.palette.map(::encodeBlockStateRef))
        container.storage?.let { values["data"] = longArrayTagOf(it.data.copyOf()) } ?: values.remove("data")
        return CompoundTag(values.toMutableMap())
    }

    private fun encodeBiomeContainer(container: PaletteContainer<BiomeRef>): CompoundTag {
        val values = LinkedHashMap<String, Tag>()
        values.putAll(container.preservedUnknownFields)
        values["palette"] = tagListOf(container.palette.map(::encodeBiomeRef))
        container.storage?.let { values["data"] = longArrayTagOf(it.data.copyOf()) } ?: values.remove("data")
        return CompoundTag(values.toMutableMap())
    }

    private fun encodeBlockStateRef(blockState: BlockStateRef): CompoundTag {
        val values =
            when (val raw = blockState.rawTag) {
                is CompoundTag -> LinkedHashMap(raw.value)
                else -> LinkedHashMap<String, Tag>()
            }
        values.putAll(blockState.preservedUnknownFields)
        values["Name"] = stringTagOf(blockState.name)
        val rawProperties = (values["Properties"] as? CompoundTag)?.value.orEmpty()
        val encodedProperties =
            rawProperties
                .filterValues { it !is StringTag }
                .toMutableMap()
        for ((key, value) in blockState.properties) {
            encodedProperties[key] = stringTagOf(value)
        }
        if (encodedProperties.isNotEmpty()) {
            values["Properties"] = CompoundTag(LinkedHashMap(encodedProperties).toMutableMap())
        } else {
            values.remove("Properties")
        }
        return CompoundTag(values.toMutableMap())
    }

    private fun encodeBiomeRef(biome: BiomeRef): Tag =
        when (val raw = biome.rawTag) {
            is StringTag -> stringTagOf(biome.id)
            is CompoundTag -> {
                val values = LinkedHashMap(raw.value)
                values["Name"] = stringTagOf(biome.id)
                CompoundTag(values)
            }
            else -> stringTagOf(biome.id)
        }

    private fun CompoundTag.intLike(name: String): Int? = this[name]?.intLike()

    private fun CompoundTag.listOfCompounds(vararg keys: String): List<CompoundTag> {
        for (key in keys) {
            val list = getList<CompoundTag>(key)
            if (list != null) {
                return list
            }
        }
        return emptyList()
    }

    private fun CompoundTag.firstCompound(vararg keys: String): CompoundTag? =
        keys.firstNotNullOfOrNull { this[it] as? CompoundTag }

    private fun CompoundTag.firstTag(vararg keys: String): Tag? =
        keys.firstNotNullOfOrNull { this[it] }

    private fun Tag.intLike(): Int? =
        when (this) {
            is ByteTag -> value.toInt()
            is ShortTag -> value.toInt()
            is IntTag -> value
            is LongTag -> value.toInt()
            else -> null
        }

    private fun encodeIntLike(
        value: Int,
        template: Tag?,
    ): Tag =
        when (template) {
            is ByteTag -> if (value in Byte.MIN_VALUE..Byte.MAX_VALUE) byteTagOf(value.toByte()) else intTagOf(value)
            is ShortTag -> if (value in Short.MIN_VALUE..Short.MAX_VALUE) shortTagOf(value.toShort()) else intTagOf(value)
            is LongTag -> longTagOf(value.toLong())
            is IntTag -> intTagOf(value)
            else -> intTagOf(value)
        }

    @Suppress("UNCHECKED_CAST")
    private fun tagListOf(tags: List<Tag>): ListTag<Tag> {
        if (tags.isEmpty()) {
            return ListTag(TagType.End as TagType<Tag>, mutableListOf())
        }
        val elementType = tags.first().type
        require(tags.all { it.type == elementType }) {
            "NBT list elements must all share the same tag type"
        }
        return ListTag(elementType as TagType<Tag>, tags.toMutableList())
    }
}
