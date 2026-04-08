package one.wabbit.mcworld.entity

import one.wabbit.mcworld.chunk.ChunkCoordinate
import one.wabbit.nbt.CompoundTag
import one.wabbit.nbt.Tag

data class EntityChunkDataEnvelope(
    val chunkCoordinate: ChunkCoordinate,
    val dataVersion: Int?,
    val entities: List<CompoundTag>,
    val preservedUnknownTopLevelFields: Map<String, Tag>,
    val rawPositionTag: Tag? = null,
    val rawEntitiesTag: Tag? = null,
)
