package one.wabbit.mcworld.chunk

import one.wabbit.mcworld.compat.WorldCompatibilityProfile
import one.wabbit.mcworld.compat.WorldCompatibilityProfiles
import one.wabbit.nbt.ByteArrayTag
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
            try {
                Tag.fromByteArray(bytes)
            } catch (e: IllegalArgumentException) {
                throw ChunkDecodeException("Failed to decode named chunk NBT", e)
            } as? CompoundTag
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
        val levelTag = root["Level"]
        val level = levelTag as? CompoundTag
        val content = level ?: root
        val consumedRootKeys = linkedSetOf<String>()
        val consumedContentKeys = linkedSetOf<String>()

        val dataVersionTag = root["DataVersion"]
        val dataVersion = dataVersionTag?.intLike("DataVersion")
        if (dataVersionTag.isNumericTag()) {
            consumedRootKeys += "DataVersion"
        }
        if (level != null) {
            consumedRootKeys += "Level"
        }

        val sectionsField = content.firstCompoundListTag("sections", "Sections")
        val sections = decodeSections(sectionsField, consumedContentKeys)
        val (heightmaps, preservedUnknownHeightmapFields) = decodeHeightmaps(content, consumedContentKeys)
        compatibility.validateDataVersion(dataVersion, "Chunk")
        val xPosTag = content["xPos"]
        val xPos = xPosTag?.intLike("xPos") ?: throw ChunkDecodeException("Chunk is missing required xPos")
        if (xPosTag.isNumericTag()) {
            consumedContentKeys += "xPos"
        }
        val zPosTag = content["zPos"]
        val zPos = zPosTag?.intLike("zPos") ?: throw ChunkDecodeException("Chunk is missing required zPos")
        if (zPosTag.isNumericTag()) {
            consumedContentKeys += "zPos"
        }
        val yPosTag = content["yPos"]
        val minSectionY = yPosTag?.intLike("yPos")
        if (yPosTag.isNumericTag()) {
            consumedContentKeys += "yPos"
        }
        val lastUpdateTag = content["LastUpdate"]
        val lastUpdateTime = (lastUpdateTag as? LongTag)?.value
        if (lastUpdateTag is LongTag) {
            consumedContentKeys += "LastUpdate"
        }
        val inhabitedTimeTag = content["InhabitedTime"]
        val inhabitedTime = (inhabitedTimeTag as? LongTag)?.value
        if (inhabitedTimeTag is LongTag) {
            consumedContentKeys += "InhabitedTime"
        }
        val statusTag = content["Status"]
        val status = (statusTag as? StringTag)?.value
        if (statusTag is StringTag) {
            consumedContentKeys += "Status"
        }
        val isLightOnTag = content["isLightOn"]
        val lightCorrect = ((isLightOnTag as? ByteTag)?.value ?: 0) != 0.toByte()
        if (isLightOnTag is ByteTag) {
            consumedContentKeys += "isLightOn"
        }
        val blockEntitiesField = decodeCompoundListField(content, consumedContentKeys, "block_entities", "TileEntities")
        val blockEntities = blockEntitiesField?.second ?: emptyList()
        val entitiesField = decodeCompoundListField(content, consumedContentKeys, "entities", "Entities")
        val entities = entitiesField?.second ?: emptyList()
        val structuresField = decodeCompoundFieldEntry(content, consumedContentKeys, "structures", "Structures")
        val structures = structuresField?.second
        val blendingData = content.firstTag("blending_data")
        if (blendingData != null) {
            consumedContentKeys += "blending_data"
        }
        val belowZeroRetrogen = content.firstTag("below_zero_retrogen")
        if (belowZeroRetrogen != null) {
            consumedContentKeys += "below_zero_retrogen"
        }
        val upgradeData = content.firstTag("UpgradeData")
        if (upgradeData != null) {
            consumedContentKeys += "UpgradeData"
        }
        val preservedUnknownTopLevelFields =
            if (level != null) {
                decodePreservedUnknownFields(root, consumedRootKeys)
            } else {
                decodePreservedUnknownFields(root, consumedRootKeys + consumedContentKeys)
            }
        return ChunkDataEnvelope(
            chunkCoordinate = ChunkCoordinate(x = xPos, z = zPos),
            dataVersion = dataVersion,
            status = status,
            minSectionY = minSectionY,
            lastUpdateTime = lastUpdateTime,
            inhabitedTime = inhabitedTime,
            lightCorrect = lightCorrect,
            sections = sections.sortedBy { it.y },
            heightmaps = heightmaps,
            blockEntities = blockEntities,
            entities = entities,
            structures = structures,
            blendingData = blendingData,
            belowZeroRetrogen = belowZeroRetrogen,
            upgradeData = upgradeData,
            preservedUnknownTopLevelFields = preservedUnknownTopLevelFields,
            preservedUnknownHeightmapFields = preservedUnknownHeightmapFields,
            nbtLayout = if (level != null) ChunkNbtLayout.LEVEL_WRAPPED else ChunkNbtLayout.ROOT,
            preservedUnknownLevelFields = decodePreservedUnknownFields(level, consumedContentKeys),
            fieldLayout =
                ChunkFieldLayout(
                    sectionsKey = sectionsField?.first ?: "sections",
                    blockEntitiesKey = blockEntitiesField?.first ?: "block_entities",
                    entitiesKey = entitiesField?.first ?: "entities",
                    structuresKey = structuresField?.first ?: "structures",
                ),
        )
    }

    fun encode(
        chunk: ChunkDataEnvelope,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): CompoundTag {
        compatibility.validateDataVersion(chunk.dataVersion, "Chunk")
        val rootValues = LinkedHashMap<String, Tag>()
        rootValues.putAll(chunk.preservedUnknownTopLevelFields)
        chunk.dataVersion?.let { rootValues["DataVersion"] = one.wabbit.nbt.intTagOf(it) }

        val contentValues = encodeContentValues(chunk)
        return when (chunk.nbtLayout) {
            ChunkNbtLayout.ROOT -> {
                rootValues.putAll(contentValues)
                CompoundTag(rootValues.toMutableMap())
            }
            ChunkNbtLayout.LEVEL_WRAPPED -> {
                val levelValues = LinkedHashMap<String, Tag>()
                levelValues.putAll(chunk.preservedUnknownLevelFields)
                levelValues.putAll(contentValues)
                rootValues["Level"] = CompoundTag(levelValues.toMutableMap())
                CompoundTag(rootValues.toMutableMap())
            }
        }
    }

    private fun decodeSections(
        entry: Pair<String, List<CompoundTag>>?,
        consumedContentKeys: MutableSet<String>,
    ): List<ChunkSection> {
        entry ?: return emptyList()
        consumedContentKeys += entry.first
        return entry.second.map { section ->
            val rawYTag = section["Y"] ?: throw ChunkDecodeException("Chunk section is missing required Y")
            val consumedSectionKeys = linkedSetOf<String>("Y")
            val blockStatesTag = section["block_states"]
            val blockStates = decodeBlockStateContainer(blockStatesTag)
            if (blockStatesTag is CompoundTag) {
                consumedSectionKeys += "block_states"
            }
            val biomesTag = section["biomes"]
            val biomes = decodeBiomeContainer(biomesTag)
            if (biomesTag is CompoundTag) {
                consumedSectionKeys += "biomes"
            }
            val blockLightTag = section["BlockLight"]
            val blockLight = (blockLightTag as? ByteArrayTag)?.value
            if (blockLightTag is ByteArrayTag) {
                consumedSectionKeys += "BlockLight"
            }
            val skyLightTag = section["SkyLight"]
            val skyLight = (skyLightTag as? ByteArrayTag)?.value
            if (skyLightTag is ByteArrayTag) {
                consumedSectionKeys += "SkyLight"
            }
            ChunkSection(
                y = rawYTag.intLike("Y") ?: throw ChunkDecodeException("Chunk section Y must be numeric"),
                blockStates = blockStates,
                biomes = biomes,
                blockLight = blockLight,
                skyLight = skyLight,
                preservedUnknownFields = section.value.filterKeys { it !in consumedSectionKeys },
                rawYTag = rawYTag,
            )
        }
    }

    private fun decodePreservedUnknownFields(
        compound: CompoundTag?,
        consumedKeys: Set<String>,
    ): Map<String, Tag> =
        compound
            ?.value
            ?.filterKeys { it !in consumedKeys }
            ?: emptyMap()

    private fun encodeContentValues(chunk: ChunkDataEnvelope): LinkedHashMap<String, Tag> {
        val values = LinkedHashMap<String, Tag>()
        val preservedUnknownFields =
            when (chunk.nbtLayout) {
                ChunkNbtLayout.ROOT -> chunk.preservedUnknownTopLevelFields
                ChunkNbtLayout.LEVEL_WRAPPED -> chunk.preservedUnknownLevelFields
            }

        values["xPos"] = one.wabbit.nbt.intTagOf(chunk.chunkCoordinate.x)
        chunk.minSectionY?.let { values["yPos"] = one.wabbit.nbt.intTagOf(it) }
        values["zPos"] = one.wabbit.nbt.intTagOf(chunk.chunkCoordinate.z)
        chunk.lastUpdateTime?.let { values["LastUpdate"] = longTagOf(it) }
        chunk.inhabitedTime?.let { values["InhabitedTime"] = longTagOf(it) }
        chunk.status?.let { values["Status"] = stringTagOf(it) }
        if (chunk.lightCorrect) {
            values["isLightOn"] = byteTagOf(1)
        } else if ("isLightOn" !in preservedUnknownFields) {
            values.remove("isLightOn")
        }

        if (chunk.sections.isNotEmpty() || chunk.fieldLayout.sectionsKey !in preservedUnknownFields) {
            values[chunk.fieldLayout.sectionsKey] = listTagOf(chunk.sections.sortedBy { it.y }.map(::encodeSection))
        }

        if (chunk.blockEntities.isNotEmpty()) {
            values[chunk.fieldLayout.blockEntitiesKey] = listTagOf(chunk.blockEntities)
        } else if (chunk.fieldLayout.blockEntitiesKey !in preservedUnknownFields) {
            values.remove(chunk.fieldLayout.blockEntitiesKey)
        }
        if (chunk.entities.isNotEmpty()) {
            values[chunk.fieldLayout.entitiesKey] = listTagOf(chunk.entities)
        } else if (chunk.fieldLayout.entitiesKey !in preservedUnknownFields) {
            values.remove(chunk.fieldLayout.entitiesKey)
        }
        chunk.structures?.let { values[chunk.fieldLayout.structuresKey] = it } ?: run {
            if (chunk.fieldLayout.structuresKey !in preservedUnknownFields) {
                values.remove(chunk.fieldLayout.structuresKey)
            }
        }
        if (chunk.heightmaps.isNotEmpty()) {
            val heightmapValues = LinkedHashMap<String, Tag>()
            heightmapValues.putAll(chunk.preservedUnknownHeightmapFields)
            for ((key, value) in chunk.heightmaps) {
                heightmapValues[key] = longArrayTagOf(value.copyOf())
            }
            values["Heightmaps"] = CompoundTag(heightmapValues.toMutableMap())
        } else if (chunk.preservedUnknownHeightmapFields.isNotEmpty()) {
            values["Heightmaps"] = CompoundTag(LinkedHashMap(chunk.preservedUnknownHeightmapFields).toMutableMap())
        } else if ("Heightmaps" !in preservedUnknownFields) {
            values.remove("Heightmaps")
        }
        chunk.upgradeData?.let { values["UpgradeData"] = it } ?: values.remove("UpgradeData")
        chunk.blendingData?.let { values["blending_data"] = it } ?: values.remove("blending_data")
        chunk.belowZeroRetrogen?.let { values["below_zero_retrogen"] = it } ?: values.remove("below_zero_retrogen")
        return values
    }

    private fun decodeBlockStateContainer(container: Tag?): PaletteContainer<BlockStateRef>? {
        val typedContainer = container as? CompoundTag ?: return null
        val container = typedContainer
        val paletteTag =
            container["palette"] as? ListTag<*>
                ?: throw ChunkDecodeException("block_states palette must be a TAG_List")
        val rawPaletteTags = paletteTag.value.toList()
        if (rawPaletteTags.isEmpty()) {
            throw ChunkDecodeException("block_states palette must not be empty")
        }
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

    private fun decodeBiomeContainer(container: Tag?): PaletteContainer<BiomeRef>? {
        val typedContainer = container as? CompoundTag ?: return null
        val container = typedContainer
        val paletteTag =
            container["palette"] as? ListTag<*>
                ?: throw ChunkDecodeException("biomes palette must be a TAG_List")
        val rawPaletteTags = paletteTag.value.toList()
        if (rawPaletteTags.isEmpty()) {
            throw ChunkDecodeException("biomes palette must not be empty")
        }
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

    private fun decodeHeightmaps(
        content: CompoundTag,
        consumedContentKeys: MutableSet<String>,
    ): Pair<Map<String, LongArray>, Map<String, Tag>> {
        val heightmapsTag = content["Heightmaps"] as? CompoundTag ?: return emptyMap<String, LongArray>() to emptyMap()
        consumedContentKeys += "Heightmaps"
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
        section.blockStates?.let { values["block_states"] = encodeBlockStateContainer(it) } ?: run {
            if ("block_states" !in section.preservedUnknownFields) {
                values.remove("block_states")
            }
        }
        section.biomes?.let { values["biomes"] = encodeBiomeContainer(it) } ?: run {
            if ("biomes" !in section.preservedUnknownFields) {
                values.remove("biomes")
            }
        }
        section.blockLight?.let { values["BlockLight"] = byteArrayTagOf(it.copyOf()) } ?: run {
            if ("BlockLight" !in section.preservedUnknownFields) {
                values.remove("BlockLight")
            }
        }
        section.skyLight?.let { values["SkyLight"] = byteArrayTagOf(it.copyOf()) } ?: run {
            if ("SkyLight" !in section.preservedUnknownFields) {
                values.remove("SkyLight")
            }
        }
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
        when (val existingProperties = values["Properties"]) {
            null -> {
                if (blockState.properties.isNotEmpty()) {
                    values["Properties"] =
                        CompoundTag(
                            blockState.properties
                                .mapValuesTo(LinkedHashMap()) { (_, value) -> stringTagOf(value) }
                                .toMutableMap(),
                        )
                }
            }

            is CompoundTag -> {
                val encodedProperties =
                    existingProperties.value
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
            }

            else -> {
                if (blockState.properties.isNotEmpty()) {
                    values["Properties"] =
                        CompoundTag(
                            blockState.properties
                                .mapValuesTo(LinkedHashMap()) { (_, value) -> stringTagOf(value) }
                                .toMutableMap(),
                        )
                }
            }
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

    private fun CompoundTag.intLike(name: String): Int? = this[name]?.intLike(name)

    private fun decodeCompoundListField(
        content: CompoundTag,
        consumedContentKeys: MutableSet<String>,
        vararg keys: String,
    ): Pair<String, List<CompoundTag>>? {
        val entry = content.firstCompoundListTag(*keys) ?: return null
        consumedContentKeys += entry.first
        return entry
    }

    private fun decodeCompoundFieldEntry(
        content: CompoundTag,
        consumedContentKeys: MutableSet<String>,
        vararg keys: String,
    ): Pair<String, CompoundTag>? {
        for (key in keys) {
            val tag = content[key]
            if (tag is CompoundTag) {
                consumedContentKeys += key
                return key to tag
            }
        }
        return null
    }

    private fun CompoundTag.firstCompound(vararg keys: String): CompoundTag? =
        keys.firstNotNullOfOrNull { this[it] as? CompoundTag }

    private fun CompoundTag.firstTag(vararg keys: String): Tag? =
        keys.firstNotNullOfOrNull { this[it] }

    private fun CompoundTag.firstCompoundListTag(vararg keys: String): Pair<String, List<CompoundTag>>? {
        for (key in keys) {
            val list = getList<CompoundTag>(key)
            if (list != null) {
                return key to list
            }
        }
        return null
    }

    private fun Tag.intLike(fieldName: String): Int? =
        when (this) {
            is ByteTag -> value.toInt()
            is ShortTag -> value.toInt()
            is IntTag -> value
            is LongTag ->
                value
                    .toIntExactOrNull()
                    ?: throw ChunkDecodeException("$fieldName value $value is outside Int range")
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

private fun Long.toIntExactOrNull(): Int? = if (this in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) toInt() else null

private fun Tag?.isNumericTag(): Boolean = this is ByteTag || this is ShortTag || this is IntTag || this is LongTag
