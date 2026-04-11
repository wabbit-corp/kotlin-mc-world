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

internal fun validatePoiChunkRecordMembership(
    chunk: PoiChunkDataEnvelope,
    exceptionFactory: (String) -> Throwable = ::IllegalArgumentException,
) {
    for (section in chunk.sections) {
        for (record in section.records) {
            if ((record.position.x shr 4) != chunk.chunkCoordinate.x || (record.position.z shr 4) != chunk.chunkCoordinate.z) {
                throw exceptionFactory("POI record at ${record.position} does not belong to chunk ${chunk.chunkCoordinate}")
            }
        }
    }
}

data class PoiSectionData(
    val y: Int,
    val isValid: Boolean,
    val records: List<PoiRecordData>,
    val preservedUnknownFields: Map<String, Tag>,
    val rawValidTag: Tag? = null,
    val rawRecordsTag: Tag? = null,
)

data class PoiRecordData(
    val position: BlockPosition,
    val typeId: String,
    val freeTickets: Int,
    val preservedUnknownFields: Map<String, Tag>,
    val rawPositionTag: Tag? = null,
    val rawFreeTicketsTag: Tag? = null,
)

data class BlockPosition(
    val x: Int,
    val y: Int,
    val z: Int,
)
