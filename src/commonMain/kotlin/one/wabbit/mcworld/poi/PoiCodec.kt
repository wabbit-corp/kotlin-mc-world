package one.wabbit.mcworld.poi

import one.wabbit.mcworld.McWorldFormatException
import one.wabbit.mcworld.chunk.ChunkCoordinate
import one.wabbit.mcworld.compat.WorldCompatibilityProfile
import one.wabbit.mcworld.compat.WorldCompatibilityProfiles
import one.wabbit.nbt.ByteTag
import one.wabbit.nbt.CompoundTag
import one.wabbit.nbt.IntArrayTag
import one.wabbit.nbt.IntTag
import one.wabbit.nbt.ListTag
import one.wabbit.nbt.LongTag
import one.wabbit.nbt.NBTSerialization
import one.wabbit.nbt.ShortTag
import one.wabbit.nbt.StringTag
import one.wabbit.nbt.Tag
import one.wabbit.nbt.TagType
import one.wabbit.nbt.byteTagOf
import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.intArrayTagOf
import one.wabbit.nbt.intTagOf
import one.wabbit.nbt.stringTagOf

class PoiChunkDecodeException(
    message: String,
    cause: Throwable? = null,
) : McWorldFormatException(message, cause)

object PoiChunkCodec {
    fun decodeNamedChunkNbt(
        bytes: ByteArray,
        chunkCoordinate: ChunkCoordinate,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): PoiChunkDataEnvelope {
        val root =
            try {
                NBTSerialization.fromByteArray(bytes)
            } catch (e: IllegalArgumentException) {
                throw PoiChunkDecodeException("Failed to decode named poi chunk NBT", e)
            } as? CompoundTag
                ?: throw PoiChunkDecodeException("Named poi chunk NBT root must be a TAG_Compound")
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
        val consumedTopLevelKeys = linkedSetOf<String>()
        val dataVersionTag = root["DataVersion"]
        val dataVersion = dataVersionTag?.intLike("DataVersion")
        if (dataVersionTag.isNumericTag()) {
            consumedTopLevelKeys += "DataVersion"
        }
        compatibility.validateDataVersion(dataVersion, "POI chunk")
        val sectionsTag = root["Sections"] as? CompoundTag
        if (sectionsTag != null) {
            consumedTopLevelKeys += "Sections"
        }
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
                    preservedUnknownFields =
                        section.value.filterKeys {
                            (it != "Valid" || section["Valid"] !is ByteTag) &&
                                (it != "Records" || section.getList<CompoundTag>("Records") == null)
                        },
                    rawValidTag = section["Valid"]?.takeIf { it is ByteTag },
                    rawRecordsTag = section["Records"]?.takeIf { it is ListTag<*> && it.elementType == TagType.Compound },
                )
        }

        return PoiChunkDataEnvelope(
            chunkCoordinate = chunkCoordinate,
            dataVersion = dataVersion,
            sections = sections.sortedBy { it.y },
            preservedUnknownTopLevelFields = root.value.filterKeys { it !in consumedTopLevelKeys },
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
        chunk.dataVersion?.let { values["DataVersion"] = intTagOf(it) }
        val sectionValues = LinkedHashMap<String, Tag>()
        sectionValues.putAll(chunk.preservedUnknownSectionEntries)
        for (section in chunk.sections.sortedBy { it.y }) {
            sectionValues[section.y.toString()] = encodeSection(section)
        }
        if (sectionValues.isNotEmpty() || "Sections" !in chunk.preservedUnknownTopLevelFields) {
            values["Sections"] = compoundTagOf(sectionValues.toList())
        }
        return compoundTagOf(values.toList())
    }

    private fun decodeRecords(records: List<CompoundTag>): List<PoiRecordData> =
        records.map { record ->
            val freeTicketsTag = record["free_tickets"]
            PoiRecordData(
                position = decodeBlockPosition(record["pos"]),
                typeId = (record["type"] as? StringTag)?.value ?: throw PoiChunkDecodeException("POI record type must be a TAG_String"),
                freeTickets = (freeTicketsTag as? one.wabbit.nbt.IntTag)?.value ?: 0,
                preservedUnknownFields =
                    record.value.filterKeys {
                        it != "pos" &&
                            it != "type" &&
                            (it != "free_tickets" || freeTicketsTag !is one.wabbit.nbt.IntTag)
                    },
                rawPositionTag = record["pos"],
                rawFreeTicketsTag = freeTicketsTag?.takeIf { it is one.wabbit.nbt.IntTag },
            )
        }

    private fun encodeSection(section: PoiSectionData): CompoundTag {
        val values = LinkedHashMap<String, Tag>()
        values.putAll(section.preservedUnknownFields)
        if (shouldReuseValidTag(section.isValid, section.rawValidTag)) {
            values["Valid"] = section.rawValidTag ?: byteTagOf(if (section.isValid) 1 else 0)
        } else if (section.isValid || section.rawValidTag != null) {
            values["Valid"] = byteTagOf(if (section.isValid) 1 else 0)
        }
        if (shouldReuseRecordsTag(section.records, section.rawRecordsTag)) {
            values["Records"] = section.rawRecordsTag ?: compoundListTag(section.records.map(::encodeRecord))
        } else if (section.records.isNotEmpty() || section.rawRecordsTag != null) {
            values["Records"] = compoundListTag(section.records.map(::encodeRecord))
        }
        return compoundTagOf(values.toList())
    }

    private fun encodeRecord(record: PoiRecordData): CompoundTag {
        val values = LinkedHashMap<String, Tag>()
        values.putAll(record.preservedUnknownFields)
        values["pos"] = encodeBlockPosition(record.position, record.rawPositionTag)
        values["type"] = stringTagOf(record.typeId)
        if (shouldReuseFreeTicketsTag(record.freeTickets, record.rawFreeTicketsTag)) {
            values["free_tickets"] = record.rawFreeTicketsTag ?: intTagOf(record.freeTickets)
        } else if (record.freeTickets != 0 || record.rawFreeTicketsTag != null) {
            values["free_tickets"] = intTagOf(record.freeTickets)
        }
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
                            else -> throw PoiChunkDecodeException("Unsupported BlockPos list entry type ${it.type.name}")
                        }
                    }.toIntArray()
                else -> null
            } ?: throw PoiChunkDecodeException("POI record pos must be an int array or int list")
        if (ints.size < 3) {
            throw PoiChunkDecodeException("POI record pos must contain at least 3 integers")
        }
        return BlockPosition(ints[0], ints[1], ints[2])
    }

    private fun encodeBlockPosition(
        position: BlockPosition,
        rawTag: Tag?,
    ): Tag =
        if (rawTag != null && decodeBlockPosition(rawTag) == position) {
            rawTag
        } else {
            intArrayTagOf(intArrayOf(position.x, position.y, position.z))
        }

    private fun shouldReuseValidTag(
        isValid: Boolean,
        rawTag: Tag?,
    ): Boolean = rawTag is ByteTag && (((rawTag.value.toInt()) != 0) == isValid)

    private fun shouldReuseRecordsTag(
        records: List<PoiRecordData>,
        rawTag: Tag?,
    ): Boolean {
        val rawList = rawTag as? ListTag<*> ?: return false
        if (rawList.elementType != TagType.Compound) {
            return false
        }
        @Suppress("UNCHECKED_CAST")
        val rawRecords = decodeRecords(rawList.value as List<CompoundTag>)
        return rawRecords == records
    }

    private fun shouldReuseFreeTicketsTag(
        freeTickets: Int,
        rawTag: Tag?,
    ): Boolean = (rawTag as? one.wabbit.nbt.IntTag)?.value == freeTickets

    private fun compoundListTag(values: List<CompoundTag>): ListTag<CompoundTag> =
        ListTag(TagType.Compound, values.toMutableList())

    private fun <T> List<T>?.orEmpty(): List<T> = this ?: emptyList()
}

private fun Tag.intLike(fieldName: String): Int? =
    when (this) {
        is ByteTag -> value.toInt()
        is ShortTag -> value.toInt()
        is IntTag -> value
        is LongTag ->
            value
                .toIntExactOrNull()
                ?: throw PoiChunkDecodeException("$fieldName value $value is outside Int range")
        else -> null
    }

private fun Long.toIntExactOrNull(): Int? = if (this in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) toInt() else null

private fun Tag?.isNumericTag(): Boolean = this is ByteTag || this is ShortTag || this is IntTag || this is LongTag
