package one.wabbit.mcworld

import one.wabbit.mcworld.region.RegionConstants
import one.wabbit.mcworld.region.RegionCoordinate
import one.wabbit.mcworld.region.RegionLocalChunkPosition
import one.wabbit.mcworld.world.DimensionId
import one.wabbit.mcworld.entity.EntityChunkDataEnvelope
import one.wabbit.mcworld.poi.PoiChunkDataEnvelope

object McWorldPackage {
    /**
     * Touches public declarations so static analysis sees the package as used.
     */
    fun forceLoad() {
        RegionConstants.HEADER_BYTES
        RegionCoordinate(0, 0).hashCode()
        RegionLocalChunkPosition(0, 0).hashCode()
        DimensionId.OVERWORLD.hashCode()
        EntityChunkDataEnvelope(
            chunkCoordinate = one.wabbit.mcworld.chunk.ChunkCoordinate(0, 0),
            dataVersion = null,
            entities = emptyList(),
            preservedUnknownTopLevelFields = emptyMap(),
        ).hashCode()
        PoiChunkDataEnvelope(
            chunkCoordinate = one.wabbit.mcworld.chunk.ChunkCoordinate(0, 0),
            dataVersion = null,
            sections = emptyList(),
            preservedUnknownTopLevelFields = emptyMap(),
        ).hashCode()
    }
}
