package one.wabbit.mcworld.session

import one.wabbit.mcworld.chunk.ChunkCoordinate
import one.wabbit.mcworld.chunk.ChunkDataEnvelope
import one.wabbit.mcworld.chunk.MutableChunkDataEnvelope
import one.wabbit.mcworld.compat.WorldCompatibilityProfile
import one.wabbit.mcworld.compat.WorldCompatibilityProfiles
import one.wabbit.mcworld.entity.EntityChunkDataEnvelope
import one.wabbit.mcworld.entity.EntityChunkStore
import one.wabbit.mcworld.poi.PoiChunkDataEnvelope
import one.wabbit.mcworld.poi.PoiStore
import one.wabbit.mcworld.region.RegionBlobStore
import one.wabbit.mcworld.region.RegionCompression
import one.wabbit.mcworld.region.RegionCoordinate
import one.wabbit.nbt.CompoundTag
import one.wabbit.mcworld.world.DimensionDirectory
import one.wabbit.mcworld.world.DimensionId
import one.wabbit.mcworld.world.RegionDataKind
import one.wabbit.mcworld.world.WorldDirectory

class WorldSession(
    val world: WorldDirectory,
    val compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
) {
    fun beginWriteTransaction(safety: WorldTransactionSafety = WorldTransactionSafety.BEST_EFFORT): WorldWriteTransaction =
        WorldWriteTransaction(world, safety, compatibility)

    fun recoverJournaledTransactions(): WorldJournalRecoveryResult = recoverJournaledTransactions(world)

    fun dimension(id: DimensionId): DimensionSession = DimensionSession(world.dimension(id), compatibility)

    fun dimensions(): List<DimensionSession> = discoverDimensions().map(::dimension)

    fun discoverDimensions(): List<DimensionId> = world.discoverDimensions()

    fun readLevelDat(): CompoundTag? =
        withWorldReadLock(world.root) {
            world.readLevelDat()
        }

    fun writeLevelDat(
        tag: CompoundTag,
        createOldBackup: Boolean = true,
    ) {
        withWorldWriteLock(world.root) {
            world.writeLevelDat(tag, createOldBackup)
        }
    }

    fun listPlayerIds(): List<String> =
        withWorldReadLock(world.root) {
            world.listPlayerIds()
        }

    fun readPlayerData(playerId: String): CompoundTag? =
        withWorldReadLock(world.root) {
            world.readPlayerData(playerId)
        }

    fun writePlayerData(
        playerId: String,
        tag: CompoundTag,
    ) {
        withWorldWriteLock(world.root) {
            world.writePlayerData(playerId, tag)
        }
    }
}

class DimensionSession(
    val dimension: DimensionDirectory,
    val compatibility: WorldCompatibilityProfile,
) {
    val id: DimensionId
        get() = dimension.id

    fun chunkStore(region: RegionCoordinate): RegionBlobStore = dimension.chunkStore(region)

    fun entityStore(region: RegionCoordinate): RegionBlobStore = dimension.entityStore(region)

    fun poiStore(region: RegionCoordinate): RegionBlobStore = dimension.poiStore(region)

    fun entities(): EntityChunkStore = EntityChunkStore(dimension, compatibility)

    fun poi(): PoiStore = PoiStore(dimension, compatibility)

    fun listRegions(kind: RegionDataKind = RegionDataKind.CHUNK): List<RegionCoordinate> = dimension.listRegions(kind)

    fun readChunk(chunk: ChunkCoordinate): ChunkDataEnvelope? {
        val region = RegionCoordinate.fromChunk(chunk.x, chunk.z)
        val local = region.localPositionOf(chunk.x, chunk.z)
        return withWorldReadLock(dimension.worldRoot) {
            chunkStore(region).readDecodedChunk(local, compatibility)
        }
    }

    fun readMutableChunk(chunk: ChunkCoordinate): MutableChunkDataEnvelope? {
        val region = RegionCoordinate.fromChunk(chunk.x, chunk.z)
        val local = region.localPositionOf(chunk.x, chunk.z)
        return withWorldReadLock(dimension.worldRoot) {
            chunkStore(region).readMutableChunk(local, compatibility)
        }
    }

    fun writeChunk(
        chunk: ChunkDataEnvelope,
        compression: RegionCompression = compatibility.preferredWriteCompression,
        timestampSeconds: Long? = null,
    ) {
        withWorldWriteLock(dimension.worldRoot) {
            compatibility.validateWriteCompression(compression, "Chunk ${chunk.chunkCoordinate}")
            val region = RegionCoordinate.fromChunk(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
            val local = region.localPositionOf(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
            val resolvedTimestamp = timestampSeconds ?: currentChunkTimestamp(chunk.chunkCoordinate)
            chunkStore(region).writeDecodedChunk(local, chunk, compression, resolvedTimestamp, compatibility)
        }
    }

    fun writeChunk(
        chunk: MutableChunkDataEnvelope,
        compression: RegionCompression = compatibility.preferredWriteCompression,
        timestampSeconds: Long? = null,
    ) {
        withWorldWriteLock(dimension.worldRoot) {
            compatibility.validateWriteCompression(compression, "Chunk ${chunk.chunkCoordinate}")
            val region = RegionCoordinate.fromChunk(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
            val local = region.localPositionOf(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
            val resolvedTimestamp = timestampSeconds ?: currentChunkTimestamp(chunk.chunkCoordinate)
            chunkStore(region).writeMutableChunk(local, chunk, compression, resolvedTimestamp, compatibility)
        }
    }

    fun deleteChunk(chunk: ChunkCoordinate) {
        withWorldWriteLock(dimension.worldRoot) {
            val region = RegionCoordinate.fromChunk(chunk.x, chunk.z)
            val local = region.localPositionOf(chunk.x, chunk.z)
            chunkStore(region).deleteChunk(local)
        }
    }

    fun readEntityChunk(chunk: ChunkCoordinate): EntityChunkDataEnvelope? = entities().readChunk(chunk)

    fun writeEntityChunk(
        chunk: EntityChunkDataEnvelope,
        compression: RegionCompression = compatibility.preferredWriteCompression,
        timestampSeconds: Long? = null,
    ) {
        withWorldWriteLock(dimension.worldRoot) {
            val resolvedTimestamp =
                timestampSeconds
                    ?: entities().regionStore(RegionCoordinate.fromChunk(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z))
                        .readHeader()
                        .entryAt(
                            RegionCoordinate
                                .fromChunk(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
                                .localPositionOf(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z),
                        ).timestampSeconds
            entities().writeChunk(chunk, compression, resolvedTimestamp)
        }
    }

    fun deleteEntityChunk(chunk: ChunkCoordinate) {
        withWorldWriteLock(dimension.worldRoot) {
            entities().deleteChunk(chunk)
        }
    }

    fun readPoiChunk(chunk: ChunkCoordinate): PoiChunkDataEnvelope? = poi().readChunk(chunk)

    fun writePoiChunk(
        chunk: PoiChunkDataEnvelope,
        compression: RegionCompression = compatibility.preferredWriteCompression,
        timestampSeconds: Long? = null,
    ) {
        withWorldWriteLock(dimension.worldRoot) {
            val resolvedTimestamp =
                timestampSeconds
                    ?: poi().regionStore(RegionCoordinate.fromChunk(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z))
                        .readHeader()
                        .entryAt(
                            RegionCoordinate
                                .fromChunk(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
                                .localPositionOf(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z),
                        ).timestampSeconds
            poi().writeChunk(chunk, compression, resolvedTimestamp)
        }
    }

    fun deletePoiChunk(chunk: ChunkCoordinate) {
        withWorldWriteLock(dimension.worldRoot) {
            poi().deleteChunk(chunk)
        }
    }

    private fun currentChunkTimestamp(chunk: ChunkCoordinate): Long {
        val region = RegionCoordinate.fromChunk(chunk.x, chunk.z)
        val local = region.localPositionOf(chunk.x, chunk.z)
        return chunkStore(region).readHeader().entryAt(local).timestampSeconds
    }
}
