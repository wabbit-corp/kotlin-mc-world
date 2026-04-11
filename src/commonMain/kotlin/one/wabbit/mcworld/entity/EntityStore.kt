package one.wabbit.mcworld.entity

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

class EntityChunkStore internal constructor(
    private val dimension: DimensionDirectory,
    private val compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
) {
    fun listRegions(): List<RegionCoordinate> = dimension.listRegions(RegionDataKind.ENTITY)

    fun regionStore(region: RegionCoordinate): RegionBlobStore = dimension.entityStore(region)

    fun readChunk(chunk: ChunkCoordinate): EntityChunkDataEnvelope? {
        return withWorldReadLock(dimension.worldRoot) {
            val region = RegionCoordinate.fromChunk(chunk.x, chunk.z)
            val local = region.localPositionOf(chunk.x, chunk.z)
            val stored = regionStore(region).readChunk(local) ?: return@withWorldReadLock null
            compatibility.validateReadCompression(stored.payload.compression, "Entity chunk $chunk")
            val decoded = EntityChunkCodec.decodeNamedChunkNbt(stored.payload.decompressedBytes(), compatibility)
            if (decoded.chunkCoordinate != chunk) {
                throw EntityChunkDecodeException("Entity chunk at $chunk decoded as ${decoded.chunkCoordinate}")
            }
            decoded
        }
    }

    fun writeChunk(
        chunk: EntityChunkDataEnvelope,
        compression: RegionCompression = compatibility.preferredWriteCompression,
        timestampSeconds: Long = currentChunkTimestamp(chunk.chunkCoordinate),
    ) {
        compatibility.validateWriteCompression(compression, "Entity chunk ${chunk.chunkCoordinate}")
        val region = RegionCoordinate.fromChunk(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
        val local = region.localPositionOf(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
        regionStore(region).writeChunk(
            local = local,
            payload = RegionChunkPayload.fromUncompressed(EntityChunkCodec.encodeNamedChunkNbt(chunk, compatibility = compatibility), compression),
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
