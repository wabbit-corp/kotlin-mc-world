package one.wabbit.mcworld.poi

import one.wabbit.mcworld.chunk.ChunkCoordinate
import one.wabbit.nbt.Tag

data class PoiChunkDataEnvelope(
    val chunkCoordinate: ChunkCoordinate,
    val dataVersion: Int?,
    val sections: List<PoiSectionData>,
    val preservedUnknownTopLevelFields: Map<String, Tag>,
    val preservedUnknownSectionEntries: Map<String, Tag> = emptyMap(),
) {
    fun section(y: Int): PoiSectionData? = sections.firstOrNull { it.y == y }
}

data class PoiSectionData(
    val y: Int,
    val isValid: Boolean,
    val records: List<PoiRecordData>,
    val preservedUnknownFields: Map<String, Tag>,
)

data class PoiRecordData(
    val position: BlockPosition,
    val typeId: String,
    val freeTickets: Int,
    val preservedUnknownFields: Map<String, Tag>,
)

data class BlockPosition(
    val x: Int,
    val y: Int,
    val z: Int,
)
