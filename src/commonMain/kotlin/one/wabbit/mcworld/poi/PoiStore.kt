package one.wabbit.mcworld.poi

import one.wabbit.mcworld.chunk.ChunkCoordinate
import one.wabbit.mcworld.compat.WorldCompatibilityProfile
import one.wabbit.mcworld.compat.WorldCompatibilityProfiles
import one.wabbit.mcworld.region.RegionBlobStore
import one.wabbit.mcworld.region.RegionChunkPayload
import one.wabbit.mcworld.region.RegionCompression
import one.wabbit.mcworld.region.RegionCoordinate
import one.wabbit.mcworld.session.withWorldReadLock
import one.wabbit.mcworld.world.DimensionDirectory
import one.wabbit.mcworld.world.RegionDataKind

class PoiStore internal constructor(
    private val dimension: DimensionDirectory,
    private val compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
) {
    fun listRegions(): List<RegionCoordinate> = dimension.listRegions(RegionDataKind.POI)

    fun regionStore(region: RegionCoordinate): RegionBlobStore = dimension.poiStore(region)

    fun readChunk(chunk: ChunkCoordinate): PoiChunkDataEnvelope? {
        return withWorldReadLock(dimension.worldRoot) {
            val region = RegionCoordinate.fromChunk(chunk.x, chunk.z)
            val local = region.localPositionOf(chunk.x, chunk.z)
            val stored = regionStore(region).readChunk(local) ?: return@withWorldReadLock null
            compatibility.validateReadCompression(stored.payload.compression, "POI chunk $chunk")
            val decoded = PoiChunkCodec.decodeNamedChunkNbt(stored.payload.decompressedBytes(), chunk, compatibility)
            validatePoiChunkRecordMembership(decoded, ::PoiChunkDecodeException)
            decoded
        }
    }

    fun writeChunk(
        chunk: PoiChunkDataEnvelope,
        compression: RegionCompression = compatibility.preferredWriteCompression,
        timestampSeconds: Long = currentChunkTimestamp(chunk.chunkCoordinate),
    ) {
        compatibility.validateWriteCompression(compression, "POI chunk ${chunk.chunkCoordinate}")
        validatePoiChunkRecordMembership(chunk)
        val region = RegionCoordinate.fromChunk(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
        val local = region.localPositionOf(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
        regionStore(region).writeChunk(
            local = local,
            payload = RegionChunkPayload.fromUncompressed(PoiChunkCodec.encodeNamedChunkNbt(chunk, compatibility = compatibility), compression),
            timestampSeconds = timestampSeconds,
        )
    }

    fun deleteChunk(chunk: ChunkCoordinate) {
        val region = RegionCoordinate.fromChunk(chunk.x, chunk.z)
        val local = region.localPositionOf(chunk.x, chunk.z)
        regionStore(region).deleteChunk(local)
    }

    private fun currentChunkTimestamp(chunk: ChunkCoordinate): Long {
        val region = RegionCoordinate.fromChunk(chunk.x, chunk.z)
        val local = region.localPositionOf(chunk.x, chunk.z)
        return regionStore(region).readHeader().entryAt(local).timestampSeconds
    }
}
