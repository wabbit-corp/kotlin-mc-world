package one.wabbit.mcworld.entity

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
import one.wabbit.nbt.Tag
import one.wabbit.nbt.TagType
import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.intArrayTagOf
import one.wabbit.nbt.intTagOf

class EntityChunkDecodeException(
    message: String,
    cause: Throwable? = null,
) : McWorldFormatException(message, cause)

object EntityChunkCodec {
    fun decodeNamedChunkNbt(
        bytes: ByteArray,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): EntityChunkDataEnvelope {
        val root =
            try {
                NBTSerialization.fromByteArray(bytes)
            } catch (e: IllegalArgumentException) {
                throw EntityChunkDecodeException("Failed to decode named entity chunk NBT", e)
            } as? CompoundTag
                ?: throw EntityChunkDecodeException("Named entity chunk NBT root must be a TAG_Compound")
        return decode(root, compatibility)
    }

    fun encodeNamedChunkNbt(
        chunk: EntityChunkDataEnvelope,
        rootName: String = "entities",
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): ByteArray = encode(chunk, compatibility).toByteArray(rootName)

    fun decode(
        root: CompoundTag,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): EntityChunkDataEnvelope {
        val consumedKeys = linkedSetOf<String>()
        val dataVersionTag = root["DataVersion"]
        val dataVersion = dataVersionTag?.intLike("DataVersion")
        if (dataVersionTag.isNumericTag()) {
            consumedKeys += "DataVersion"
        }
        compatibility.validateDataVersion(dataVersion, "Entity chunk")
        val positionTag = root["Position"]
        val position = decodeChunkCoordinate(positionTag)
        consumedKeys += "Position"
        val entitiesTag = root["Entities"]
        val entities = root.getList<CompoundTag>("Entities").orEmpty()
        val rawEntitiesTag =
            (entitiesTag as? ListTag<*>)
                ?.takeIf { it.elementType == TagType.Compound }
        if (rawEntitiesTag != null) {
            consumedKeys += "Entities"
        }
        return EntityChunkDataEnvelope(
            chunkCoordinate = position,
            dataVersion = dataVersion,
            entities = entities,
            preservedUnknownTopLevelFields = root.value.filterKeys { it !in consumedKeys },
            rawPositionTag = positionTag,
            rawEntitiesTag = rawEntitiesTag,
        )
    }

    fun encode(
        chunk: EntityChunkDataEnvelope,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): CompoundTag {
        compatibility.validateDataVersion(chunk.dataVersion, "Entity chunk")
        val values = LinkedHashMap<String, Tag>()
        values.putAll(chunk.preservedUnknownTopLevelFields)
        chunk.dataVersion?.let { values["DataVersion"] = intTagOf(it) }
        values["Position"] = encodeChunkCoordinate(chunk.chunkCoordinate, chunk.rawPositionTag)
        if (shouldReuseEntitiesTag(chunk.entities, chunk.rawEntitiesTag)) {
            values["Entities"] = chunk.rawEntitiesTag ?: compoundListTag(chunk.entities)
        } else if (chunk.entities.isNotEmpty() || chunk.rawEntitiesTag != null) {
            values["Entities"] = compoundListTag(chunk.entities)
        }
        return compoundTagOf(values.toList())
    }

    private fun decodeChunkCoordinate(tag: Tag?): ChunkCoordinate {
        val ints =
            when (tag) {
                is IntArrayTag -> tag.value
                is ListTag<*> ->
                    tag.value.map {
                        when (it) {
                            is one.wabbit.nbt.IntTag -> it.value
                            else -> throw EntityChunkDecodeException("Unsupported Position list entry type ${it.type.name}")
                        }
                    }.toIntArray()
                else -> null
            } ?: throw EntityChunkDecodeException("Entity chunk Position must be an int array or int list")

        if (ints.size < 2) {
            throw EntityChunkDecodeException("Entity chunk Position must contain at least 2 integers")
        }
        return ChunkCoordinate(ints[0], ints[1])
    }

    private fun encodeChunkCoordinate(
        coordinate: ChunkCoordinate,
        rawTag: Tag?,
    ): Tag =
        if (rawTag != null && decodeChunkCoordinate(rawTag) == coordinate) {
            rawTag
        } else {
            intArrayTagOf(intArrayOf(coordinate.x, coordinate.z))
        }

    private fun shouldReuseEntitiesTag(
        entities: List<CompoundTag>,
        rawTag: Tag?,
    ): Boolean {
        val rawList = rawTag as? ListTag<*> ?: return false
        if (rawList.elementType != TagType.Compound) {
            return false
        }
        @Suppress("UNCHECKED_CAST")
        return (rawList.value as List<CompoundTag>) == entities
    }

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
                ?: throw EntityChunkDecodeException("$fieldName value $value is outside Int range")
        else -> null
    }

private fun Long.toIntExactOrNull(): Int? = if (this in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) toInt() else null

private fun Tag?.isNumericTag(): Boolean = this is ByteTag || this is ShortTag || this is IntTag || this is LongTag
