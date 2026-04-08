package one.wabbit.mcworld.poi

import one.wabbit.mcworld.chunk.ChunkCoordinate
import one.wabbit.mcworld.compat.WorldCompatibilityProfile
import one.wabbit.mcworld.compat.WorldCompatibilityProfiles
import one.wabbit.nbt.ByteTag
import one.wabbit.nbt.CompoundTag
import one.wabbit.nbt.IntArrayTag
import one.wabbit.nbt.ListTag
import one.wabbit.nbt.NBTSerialization
import one.wabbit.nbt.StringTag
import one.wabbit.nbt.Tag
import one.wabbit.nbt.TagType
import one.wabbit.nbt.byteTagOf
import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.intArrayTagOf
import one.wabbit.nbt.intTagOf
import one.wabbit.nbt.stringTagOf

object PoiChunkCodec {
    fun decodeNamedChunkNbt(
        bytes: ByteArray,
        chunkCoordinate: ChunkCoordinate,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): PoiChunkDataEnvelope {
        val root =
            NBTSerialization.fromByteArray(bytes) as? CompoundTag
                ?: throw IllegalArgumentException("Named poi chunk NBT root must be a TAG_Compound")
        return decode(root, chunkCoordinate, compatibility)
    }

    fun encodeNamedChunkNbt(
        chunk: PoiChunkDataEnvelope,
        rootName: String = "poi",
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): ByteArray = encode(chunk, compatibility).toByteArray(rootName)

    fun decode(
        root: CompoundTag,
        chunkCoordinate: ChunkCoordinate,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): PoiChunkDataEnvelope {
        val dataVersion = root.getInt("DataVersion")
        compatibility.validateDataVersion(dataVersion, "POI chunk")
        val sectionsTag = root["Sections"] as? CompoundTag
        val sections = ArrayList<PoiSectionData>()
        val preservedUnknownSectionEntries = LinkedHashMap<String, Tag>()
        sectionsTag?.value?.forEach { (key, value) ->
            val y = key.toIntOrNull()
            val section = value as? CompoundTag
            if (y == null || section == null) {
                preservedUnknownSectionEntries[key] = value
                return@forEach
            }
            sections +=
                PoiSectionData(
                    y = y,
                    isValid = ((section["Valid"] as? ByteTag)?.value?.toInt() ?: 0) != 0,
                    records = decodeRecords(section.getList<CompoundTag>("Records").orEmpty()),
                    preservedUnknownFields = section.value.filterKeys { it !in setOf("Valid", "Records") },
                )
        }

        return PoiChunkDataEnvelope(
            chunkCoordinate = chunkCoordinate,
            dataVersion = dataVersion,
            sections = sections.sortedBy { it.y },
            preservedUnknownTopLevelFields = root.value.filterKeys { it !in setOf("DataVersion", "Sections") },
            preservedUnknownSectionEntries = preservedUnknownSectionEntries,
        )
    }

    fun encode(
        chunk: PoiChunkDataEnvelope,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): CompoundTag {
        compatibility.validateDataVersion(chunk.dataVersion, "POI chunk")
        val values = LinkedHashMap<String, Tag>()
        values.putAll(chunk.preservedUnknownTopLevelFields)
        chunk.dataVersion?.let { values["DataVersion"] = intTagOf(it) } ?: values.remove("DataVersion")
        val sectionValues = LinkedHashMap<String, Tag>()
        sectionValues.putAll(chunk.preservedUnknownSectionEntries)
        for (section in chunk.sections.sortedBy { it.y }) {
            sectionValues[section.y.toString()] = encodeSection(section)
        }
        values["Sections"] = compoundTagOf(sectionValues.toList())
        return compoundTagOf(values.toList())
    }

    private fun decodeRecords(records: List<CompoundTag>): List<PoiRecordData> =
        records.map { record ->
            PoiRecordData(
                position = decodeBlockPosition(record["pos"]),
                typeId = (record["type"] as? StringTag)?.value ?: throw IllegalArgumentException("POI record type must be a TAG_String"),
                freeTickets = record.getInt("free_tickets") ?: 0,
                preservedUnknownFields = record.value.filterKeys { it !in setOf("pos", "type", "free_tickets") },
            )
        }

    private fun encodeSection(section: PoiSectionData): CompoundTag {
        val values = LinkedHashMap<String, Tag>()
        values.putAll(section.preservedUnknownFields)
        values["Valid"] = if (section.isValid) byteTagOf(1) else byteTagOf(0)
        values["Records"] = compoundListTag(section.records.map(::encodeRecord))
        return compoundTagOf(values.toList())
    }

    private fun encodeRecord(record: PoiRecordData): CompoundTag {
        val values = LinkedHashMap<String, Tag>()
        values.putAll(record.preservedUnknownFields)
        values["pos"] = intArrayTagOf(intArrayOf(record.position.x, record.position.y, record.position.z))
        values["type"] = stringTagOf(record.typeId)
        values["free_tickets"] = intTagOf(record.freeTickets)
        return compoundTagOf(values.toList())
    }

    private fun decodeBlockPosition(tag: Tag?): BlockPosition {
        val ints =
            when (tag) {
                is IntArrayTag -> tag.value
                is ListTag<*> ->
                    tag.value.map {
                        when (it) {
                            is one.wabbit.nbt.IntTag -> it.value
                            else -> error("Unsupported BlockPos list entry type ${it.type.name}")
                        }
                    }.toIntArray()
                else -> null
            } ?: throw IllegalArgumentException("POI record pos must be an int array or int list")
        require(ints.size >= 3) { "POI record pos must contain at least 3 integers" }
        return BlockPosition(ints[0], ints[1], ints[2])
    }

    private fun compoundListTag(values: List<CompoundTag>): ListTag<CompoundTag> =
        ListTag(TagType.Compound, values.toMutableList())

    private fun <T> List<T>?.orEmpty(): List<T> = this ?: emptyList()
}
