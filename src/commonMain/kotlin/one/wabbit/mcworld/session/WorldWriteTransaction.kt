package one.wabbit.mcworld.session

import kotlinx.io.files.Path
import one.wabbit.filesystem.CapabilityGuarantee
import one.wabbit.filesystem.EntryType
import one.wabbit.filesystem.FileIdentity
import one.wabbit.filesystem.FileHandle
import one.wabbit.filesystem.Filesystem
import one.wabbit.filesystem.ReplaceDurability
import one.wabbit.filesystem.SyncMode
import one.wabbit.filesystem.FileRangeLock
import one.wabbit.filesystem.LockKind
import one.wabbit.filesystem.copyTo
import one.wabbit.filesystem.readExactlyAt
import one.wabbit.filesystem.use
import one.wabbit.filesystem.writeFullyAt
import one.wabbit.mcworld.WorldJournalFormatException
import one.wabbit.mcworld.chunk.ChunkCodec
import one.wabbit.mcworld.chunk.ChunkCoordinate
import one.wabbit.mcworld.chunk.ChunkDataEnvelope
import one.wabbit.mcworld.chunk.MutableChunkDataEnvelope
import one.wabbit.mcworld.compat.WorldCompatibilityProfile
import one.wabbit.mcworld.entity.EntityChunkCodec
import one.wabbit.mcworld.entity.EntityChunkDataEnvelope
import one.wabbit.mcworld.internal.path.pathChildOf
import one.wabbit.mcworld.internal.path.pathParentOf
import one.wabbit.mcworld.internal.path.pathRelativeTo
import one.wabbit.mcworld.internal.path.pathResolveRelative
import one.wabbit.mcworld.poi.PoiChunkCodec
import one.wabbit.mcworld.poi.PoiChunkDataEnvelope
import one.wabbit.mcworld.poi.validatePoiChunkRecordMembership
import one.wabbit.mcworld.region.RegionBlobStore
import one.wabbit.mcworld.region.RegionChunkPayload
import one.wabbit.mcworld.region.RegionCompression
import one.wabbit.mcworld.region.RegionCoordinate
import one.wabbit.mcworld.region.RegionLocalChunkPosition
import one.wabbit.mcworld.world.DimensionDirectory
import one.wabbit.mcworld.world.DimensionId
import one.wabbit.mcworld.world.RegionDataKind
import one.wabbit.mcworld.world.WorldDirectory
import one.wabbit.nbt.Compression as NbtCompression
import one.wabbit.nbt.CompoundTag
import kotlin.random.Random

enum class WorldTransactionSafety {
    NONE,
    BEST_EFFORT,
    JOURNALED,
}

enum class WorldWriteDurability {
    STRONG,
    RELAXED,
}

data class WorldWriteCommitResult(
    val safety: WorldTransactionSafety,
    val regularFileCommits: Int,
    val regionCommits: Int,
    val deleteCommits: Int,
    val durability: WorldWriteDurability,
)

data class WorldJournalRecoveryResult(
    val recoveredTransactions: Int,
    val appliedOperations: Int,
    val ignoredIncompleteTransactions: Int,
)

class WorldWriteConflictException(
    message: String,
) : IllegalStateException(message)

class WorldWriteTransaction internal constructor(
    private val world: WorldDirectory,
    val safety: WorldTransactionSafety,
    private val compatibility: WorldCompatibilityProfile,
) {
    private var committed = false
    private var stagedLevelDat: StagedLevelDat? = null
    private val stagedFileWrites = linkedMapOf<Path, ByteArray>()
    private val stagedDeletes = linkedSetOf<Path>()
    private val stagedRegionMutations = linkedMapOf<RegionTarget, LinkedHashMap<RegionLocalChunkPosition, StagedRegionMutation>>()
    private val expectedTargetStates = linkedMapOf<Path, PathStateSnapshot>()

    fun dimension(id: DimensionId): DimensionWriteTransaction = DimensionWriteTransaction(world.dimension(id), this)

    fun stageLevelDat(
        tag: CompoundTag,
        createOldBackup: Boolean = true,
    ) {
        ensureMutable()
        recordExpectedTargetState(world.levelDatPath)
        if (createOldBackup) {
            recordExpectedTargetState(world.levelDatOldPath)
        }
        val bytes = tag.toCompressedByteArray(name = "", compression = NbtCompression.GZIP)
        stagedLevelDat = StagedLevelDat(bytes, createOldBackup)
        stagedFileWrites[world.levelDatPath] = bytes
        stagedDeletes.remove(world.levelDatPath)
    }

    fun stagePlayerData(
        playerId: String,
        tag: CompoundTag,
    ) {
        stageCompressedCompound(world.playerDataPath(playerId), tag)
    }

    fun deletePlayerData(playerId: String) {
        stageDelete(world.playerDataPath(playerId))
    }

    fun commit(): WorldWriteCommitResult {
        ensureMutable()
        committed = true

        return withWorldWriteLock(world.root) {
            validateExpectedTargetStates()

            val durability = classifyDurability()
            val scratchRoot = createTransactionRoot(world.root, STAGING_DIRECTORY_NAME)

            try {
                val plan = buildPreparedPlan(scratchRoot)

                when (safety) {
                    WorldTransactionSafety.NONE -> applyDirect(plan)
                    WorldTransactionSafety.BEST_EFFORT -> applyBestEffort(plan)
                    WorldTransactionSafety.JOURNALED -> applyJournaled(plan)
                }

                WorldWriteCommitResult(
                    safety = safety,
                    regularFileCommits = plan.regularFileCommits,
                    regionCommits = plan.regionCommits,
                    deleteCommits = plan.deleteCommits,
                    durability = durability,
                )
            } finally {
                Filesystem.delete(scratchRoot, recursive = true, ignoreMissing = true)
            }
        }
    }

    internal fun stageChunkWrite(
        dimension: DimensionDirectory,
        chunk: ChunkDataEnvelope,
        compression: RegionCompression,
        timestampSeconds: Long,
    ) {
        compatibility.validateWriteCompression(compression, "Chunk ${chunk.chunkCoordinate}")
        val region = RegionCoordinate.fromChunk(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
        val local = region.localPositionOf(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
        stageRegionMutation(
            dimension = dimension,
            kind = RegionDataKind.CHUNK,
            region = region,
            local = local,
            mutation =
                StagedRegionMutation.Write(
                    payload = RegionChunkPayload.fromUncompressed(ChunkCodec.encodeNamedChunkNbt(chunk, compatibility = compatibility), compression),
                    timestampSeconds = timestampSeconds,
                ),
        )
    }

    internal fun stageChunkDelete(
        dimension: DimensionDirectory,
        chunk: ChunkCoordinate,
    ) {
        val region = RegionCoordinate.fromChunk(chunk.x, chunk.z)
        val local = region.localPositionOf(chunk.x, chunk.z)
        stageRegionMutation(dimension, RegionDataKind.CHUNK, region, local, StagedRegionMutation.Delete)
    }

    internal fun stageEntityChunkWrite(
        dimension: DimensionDirectory,
        chunk: EntityChunkDataEnvelope,
        compression: RegionCompression,
        timestampSeconds: Long,
    ) {
        compatibility.validateWriteCompression(compression, "Entity chunk ${chunk.chunkCoordinate}")
        val region = RegionCoordinate.fromChunk(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
        val local = region.localPositionOf(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
        stageRegionMutation(
            dimension = dimension,
            kind = RegionDataKind.ENTITY,
            region = region,
            local = local,
            mutation =
                StagedRegionMutation.Write(
                    payload = RegionChunkPayload.fromUncompressed(EntityChunkCodec.encodeNamedChunkNbt(chunk, compatibility = compatibility), compression),
                    timestampSeconds = timestampSeconds,
                ),
        )
    }

    internal fun stageEntityChunkDelete(
        dimension: DimensionDirectory,
        chunk: ChunkCoordinate,
    ) {
        val region = RegionCoordinate.fromChunk(chunk.x, chunk.z)
        val local = region.localPositionOf(chunk.x, chunk.z)
        stageRegionMutation(dimension, RegionDataKind.ENTITY, region, local, StagedRegionMutation.Delete)
    }

    internal fun stagePoiChunkWrite(
        dimension: DimensionDirectory,
        chunk: PoiChunkDataEnvelope,
        compression: RegionCompression,
        timestampSeconds: Long,
    ) {
        compatibility.validateWriteCompression(compression, "POI chunk ${chunk.chunkCoordinate}")
        validatePoiChunkRecordMembership(chunk)
        val region = RegionCoordinate.fromChunk(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
        val local = region.localPositionOf(chunk.chunkCoordinate.x, chunk.chunkCoordinate.z)
        stageRegionMutation(
            dimension = dimension,
            kind = RegionDataKind.POI,
            region = region,
            local = local,
            mutation =
                StagedRegionMutation.Write(
                    payload = RegionChunkPayload.fromUncompressed(PoiChunkCodec.encodeNamedChunkNbt(chunk, compatibility = compatibility), compression),
                    timestampSeconds = timestampSeconds,
                ),
        )
    }

    internal fun stagePoiChunkDelete(
        dimension: DimensionDirectory,
        chunk: ChunkCoordinate,
    ) {
        val region = RegionCoordinate.fromChunk(chunk.x, chunk.z)
        val local = region.localPositionOf(chunk.x, chunk.z)
        stageRegionMutation(dimension, RegionDataKind.POI, region, local, StagedRegionMutation.Delete)
    }

    internal fun stageSavedData(
        dimension: DimensionDirectory,
        name: String,
        tag: CompoundTag,
    ) {
        stageCompressedCompound(dimension.savedDataPath(name), tag)
    }

    internal fun deleteSavedData(
        dimension: DimensionDirectory,
        name: String,
    ) {
        stageDelete(dimension.savedDataPath(name))
    }

    private fun stageCompressedCompound(
        path: Path,
        tag: CompoundTag,
    ) {
        ensureMutable()
        recordExpectedTargetState(path)
        stagedFileWrites[path] = tag.toCompressedByteArray(name = "", compression = NbtCompression.GZIP)
        stagedDeletes.remove(path)
    }

    private fun stageDelete(path: Path) {
        ensureMutable()
        recordExpectedTargetState(path)
        stagedLevelDat = if (path == world.levelDatPath) null else stagedLevelDat
        stagedFileWrites.remove(path)
        stagedDeletes += path
    }

    private fun stageRegionMutation(
        dimension: DimensionDirectory,
        kind: RegionDataKind,
        region: RegionCoordinate,
        local: RegionLocalChunkPosition,
        mutation: StagedRegionMutation,
    ) {
        ensureMutable()
        val target =
            RegionTarget(
                region = region,
                regionPath = dimension.regionFilePath(kind, region),
                externalDirectory = dimension.storageDirectory(kind),
            )
        recordExpectedTargetState(target.regionPath)
        recordExpectedTargetState(RegionBlobStore(region, target.regionPath, target.externalDirectory).externalChunkPath(local))
        val byChunk = stagedRegionMutations.getOrPut(target) { linkedMapOf() }
        byChunk[local] = mutation
    }

    private fun prepareRegionCommit(
        scratchRoot: Path,
        target: RegionTarget,
        mutations: Map<RegionLocalChunkPosition, StagedRegionMutation>,
    ): PreparedRegionCommit {
        val stagedRegionPath = stagedPath(scratchRoot, target.regionPath)
        val stagedExternalDirectory = stagedPath(scratchRoot, target.externalDirectory)
        pathParentOf(stagedRegionPath)?.let(Filesystem::createDirectories)
        Filesystem.createDirectories(stagedExternalDirectory)
        copyFileIfPresent(target.regionPath, stagedRegionPath)

        val stagingStore = RegionBlobStore(target.region, stagedRegionPath, stagedExternalDirectory)
        for ((local, mutation) in mutations.entries.sortedBy { it.key.index }) {
            when (mutation) {
                is StagedRegionMutation.Write ->
                    stagingStore.writeChunk(local, mutation.payload, mutation.timestampSeconds)
                StagedRegionMutation.Delete ->
                    stagingStore.deleteChunk(local)
            }
        }

        val finalStore = RegionBlobStore(target.region, target.regionPath, target.externalDirectory)
        val externalUpserts = ArrayList<ExternalReplace>()
        val externalDeletes = ArrayList<Path>()

        for ((local, _) in mutations.entries.sortedBy { it.key.index }) {
            val previous = finalStore.readChunk(local)
            val staged = stagingStore.readChunk(local)
            if (staged?.external == true) {
                externalUpserts +=
                    ExternalReplace(
                        path = finalStore.externalChunkPath(local),
                        source = stagingStore.externalChunkPath(local),
                    )
            }
            if (previous?.external == true && staged?.external != true) {
                externalDeletes += finalStore.externalChunkPath(local)
            }
        }

        return PreparedRegionCommit(
            operations =
                buildList {
                    for (external in externalUpserts.sortedBy { it.path.toString() }) {
                        add(PreparedFileOperation.ReplaceFromPath(external.path, external.source))
                    }
                    add(PreparedFileOperation.ReplaceFromPath(target.regionPath, stagedRegionPath))
                    for (path in externalDeletes.sortedBy { it.toString() }) {
                        add(PreparedFileOperation.Delete(path))
                    }
                },
        )
    }

    private fun stagedPath(
        txRoot: Path,
        finalPath: Path,
    ): Path {
        val relativePath =
            pathRelativeTo(world.root, finalPath)
                ?: throw IllegalArgumentException("Target path is not inside world root: $finalPath")
        return if (relativePath.isEmpty()) {
            txRoot
        } else {
            pathResolveRelative(txRoot, relativePath)
        }
    }

    private fun buildPreparedPlan(scratchRoot: Path): PreparedTransactionPlan {
        val operations = ArrayList<PreparedFileOperation>()
        var regularFileCommits = 0
        if (stagedRegionMutations.isNotEmpty()) {
            Filesystem.createDirectories(scratchRoot)
        }

        val preparedRegionCommits =
            stagedRegionMutations.entries
                .sortedBy { it.key.regionPath.toString() }
                .map { (target, mutations) -> prepareRegionCommit(scratchRoot, target, mutations) }

        stagedLevelDat?.let { levelDat ->
            if (levelDat.createOldBackup) {
                val existingBytes = readWholeFileIfPresent(world.levelDatPath)
                if (existingBytes != null) {
                    operations += PreparedFileOperation.ReplaceBytes(world.levelDatOldPath, existingBytes)
                    regularFileCommits++
                }
            }
        }

        for ((path, bytes) in stagedFileWrites.entries.sortedBy { it.key.toString() }) {
            operations += PreparedFileOperation.ReplaceBytes(path, bytes)
            regularFileCommits++
        }

        for (prepared in preparedRegionCommits) {
            operations += prepared.operations
        }

        for (path in stagedDeletes.sortedBy { it.toString() }) {
            operations += PreparedFileOperation.Delete(path)
        }

        val deleteCommits = operations.count { it is PreparedFileOperation.Delete }

        return PreparedTransactionPlan(
            operations = operations,
            regularFileCommits = regularFileCommits,
            regionCommits = preparedRegionCommits.size,
            deleteCommits = deleteCommits,
        )
    }

    private fun createTransactionRoot(
        root: Path,
        directoryName: String,
    ): Path {
        val txBase = pathChildOf(root, directoryName)
        Filesystem.createDirectories(txBase)
        while (true) {
            val candidate = pathChildOf(txBase, "tx-${Random.nextLong().toULong().toString(16)}")
            if (!Filesystem.exists(candidate, followSymlinks = false)) {
                return candidate
            }
        }
    }

    private fun classifyDurability(): WorldWriteDurability {
        val capabilities = Filesystem.capabilities()
        return if (
            capabilities.fullSync != CapabilityGuarantee.UNAVAILABLE &&
            capabilities.atomicReplace != CapabilityGuarantee.UNAVAILABLE &&
            capabilities.replaceDurability == ReplaceDurability.FULLY_DURABLE
        ) {
            WorldWriteDurability.STRONG
        } else {
            WorldWriteDurability.RELAXED
        }
    }

    private fun applyDirect(plan: PreparedTransactionPlan) {
        for (operation in plan.operations) {
            when (operation) {
                is PreparedFileOperation.ReplaceBytes -> directWriteBytes(operation.target, operation.bytes)
                is PreparedFileOperation.ReplaceFromPath -> directReplaceFromPath(operation.target, operation.source)
                is PreparedFileOperation.Delete -> Filesystem.delete(operation.target, recursive = false, ignoreMissing = true)
            }
        }
    }

    private fun applyBestEffort(plan: PreparedTransactionPlan) {
        for (operation in plan.operations) {
            applyBestEffort(operation)
        }
    }

    private fun applyJournaled(plan: PreparedTransactionPlan) {
        if (plan.operations.isEmpty()) {
            return
        }

        val journalRoot = createJournalTransactionRoot(world.root)
        val payloadRoot = pathChildOf(journalRoot, JOURNAL_PAYLOAD_DIRECTORY_NAME)
        val manifestPath = pathChildOf(journalRoot, JOURNAL_MANIFEST_FILE_NAME)
        val readyPath = pathChildOf(journalRoot, JOURNAL_READY_FILE_NAME)
        var ready = false

        try {
            Filesystem.createDirectories(payloadRoot)

            val journalEntries = ArrayList<JournalEntry>(plan.operations.size)
            for (operation in plan.operations) {
                when (operation) {
                    is PreparedFileOperation.ReplaceBytes -> {
                        val targetRelativePath = worldRelativePath(operation.target)
                        val payloadPath = stagedPath(payloadRoot, operation.target)
                        Filesystem.atomicReplaceBytes(payloadPath, operation.bytes)
                        val payloadRelativePath =
                            pathRelativeTo(journalRoot, payloadPath)
                                ?: throw IllegalStateException("Journal payload path escaped journal root: $payloadPath")
                        journalEntries += JournalEntry.Replace(targetRelativePath, payloadRelativePath)
                    }

                    is PreparedFileOperation.ReplaceFromPath -> {
                        val targetRelativePath = worldRelativePath(operation.target)
                        val payloadPath = stagedPath(payloadRoot, operation.target)
                        atomicReplaceFromPath(payloadPath, operation.source)
                        val payloadRelativePath =
                            pathRelativeTo(journalRoot, payloadPath)
                                ?: throw IllegalStateException("Journal payload path escaped journal root: $payloadPath")
                        journalEntries += JournalEntry.Replace(targetRelativePath, payloadRelativePath)
                    }

                    is PreparedFileOperation.Delete -> {
                        journalEntries += JournalEntry.Delete(worldRelativePath(operation.target))
                    }
                }
            }

            Filesystem.atomicReplaceBytes(manifestPath, encodeJournalManifest(journalEntries))
            Filesystem.atomicReplaceBytes(readyPath, ByteArray(0))
            ready = true

            applyBestEffort(plan)
            Filesystem.delete(journalRoot, recursive = true, ignoreMissing = true)
            syncParentDirectoryIfSupported(journalRoot)
        } catch (t: Throwable) {
            if (!ready) {
                Filesystem.delete(journalRoot, recursive = true, ignoreMissing = true)
                syncParentDirectoryIfSupported(journalRoot)
            }
            throw t
        }
    }

    private fun applyBestEffort(operation: PreparedFileOperation) {
        when (operation) {
            is PreparedFileOperation.ReplaceBytes -> Filesystem.atomicReplaceBytes(operation.target, operation.bytes)
            is PreparedFileOperation.ReplaceFromPath -> atomicReplaceFromPath(operation.target, operation.source)
            is PreparedFileOperation.Delete -> {
                Filesystem.delete(operation.target, recursive = false, ignoreMissing = true)
                syncParentDirectoryIfSupported(operation.target)
            }
        }
    }

    private fun ensureMutable() {
        check(!committed) { "WorldWriteTransaction has already been committed" }
    }

    private fun recordExpectedTargetState(path: Path) {
        expectedTargetStates.getOrPut(path) { capturePathState(path) }
    }

    private fun validateExpectedTargetStates() {
        for ((path, expected) in expectedTargetStates) {
            val current = capturePathState(path)
            if (current != expected) {
                throw WorldWriteConflictException(
                    "Target changed since staging: $path (expected=$expected, current=$current)",
                )
            }
        }
    }

    private fun syncParentDirectoryIfSupported(path: Path) {
        val parent = pathParentOf(path) ?: return
        if (Filesystem.capabilities().directorySync != CapabilityGuarantee.UNAVAILABLE) {
            Filesystem.syncDirectory(parent)
        }
    }

    private fun worldRelativePath(path: Path): String =
        pathRelativeTo(world.root, path)
            ?: throw IllegalArgumentException("Target path is not inside world root: $path")

    private fun createJournalTransactionRoot(root: Path): Path {
        val journalBase = pathChildOf(root, JOURNAL_DIRECTORY_NAME)
        Filesystem.createDirectories(journalBase)
        while (true) {
            val sequence = reserveJournalSequence(journalBase)
            val candidate = pathChildOf(journalBase, "tx-${formatJournalSequence(sequence)}")
            if (!Filesystem.exists(candidate, followSymlinks = false)) {
                return candidate
            }
        }
    }

    internal fun preferredWriteCompression(): RegionCompression = compatibility.preferredWriteCompression
}

class DimensionWriteTransaction internal constructor(
    private val dimension: DimensionDirectory,
    private val transaction: WorldWriteTransaction,
) {
    fun stageChunk(
        chunk: ChunkDataEnvelope,
        compression: RegionCompression = transaction.preferredWriteCompression(),
        timestampSeconds: Long = currentChunkTimestamp(chunk.chunkCoordinate, RegionDataKind.CHUNK),
    ) {
        transaction.stageChunkWrite(dimension, chunk, compression, timestampSeconds)
    }

    fun stageChunk(chunk: MutableChunkDataEnvelope, compression: RegionCompression = transaction.preferredWriteCompression(), timestampSeconds: Long = currentChunkTimestamp(chunk.chunkCoordinate, RegionDataKind.CHUNK)) {
        stageChunk(chunk.toImmutable(), compression, timestampSeconds)
    }

    fun deleteChunk(chunk: ChunkCoordinate) {
        transaction.stageChunkDelete(dimension, chunk)
    }

    fun stageEntityChunk(
        chunk: EntityChunkDataEnvelope,
        compression: RegionCompression = transaction.preferredWriteCompression(),
        timestampSeconds: Long = currentChunkTimestamp(chunk.chunkCoordinate, RegionDataKind.ENTITY),
    ) {
        transaction.stageEntityChunkWrite(dimension, chunk, compression, timestampSeconds)
    }

    fun deleteEntityChunk(chunk: ChunkCoordinate) {
        transaction.stageEntityChunkDelete(dimension, chunk)
    }

    fun stagePoiChunk(
        chunk: PoiChunkDataEnvelope,
        compression: RegionCompression = transaction.preferredWriteCompression(),
        timestampSeconds: Long = currentChunkTimestamp(chunk.chunkCoordinate, RegionDataKind.POI),
    ) {
        transaction.stagePoiChunkWrite(dimension, chunk, compression, timestampSeconds)
    }

    fun deletePoiChunk(chunk: ChunkCoordinate) {
        transaction.stagePoiChunkDelete(dimension, chunk)
    }

    fun stageSavedData(
        name: String,
        tag: CompoundTag,
    ) {
        transaction.stageSavedData(dimension, name, tag)
    }

    fun deleteSavedData(name: String) {
        transaction.deleteSavedData(dimension, name)
    }

    private fun currentChunkTimestamp(
        chunk: ChunkCoordinate,
        kind: RegionDataKind,
    ): Long {
        val region = RegionCoordinate.fromChunk(chunk.x, chunk.z)
        val local = region.localPositionOf(chunk.x, chunk.z)
        return dimension.regionStore(kind, region).readHeader().entryAt(local).timestampSeconds
    }
}

private data class StagedLevelDat(
    val bytes: ByteArray,
    val createOldBackup: Boolean,
)

private data class RegionTarget(
    val region: RegionCoordinate,
    val regionPath: Path,
    val externalDirectory: Path,
)

private sealed interface StagedRegionMutation {
    data class Write(
        val payload: RegionChunkPayload,
        val timestampSeconds: Long,
    ) : StagedRegionMutation

    data object Delete : StagedRegionMutation
}

private data class ExternalReplace(
    val path: Path,
    val source: Path,
)

private data class PreparedRegionCommit(
    val operations: List<PreparedFileOperation>,
)

private data class PreparedTransactionPlan(
    val operations: List<PreparedFileOperation>,
    val regularFileCommits: Int,
    val regionCommits: Int,
    val deleteCommits: Int,
)

private sealed interface PreparedFileOperation {
    data class ReplaceBytes(
        val target: Path,
        val bytes: ByteArray,
    ) : PreparedFileOperation

    data class ReplaceFromPath(
        val target: Path,
        val source: Path,
    ) : PreparedFileOperation

    data class Delete(
        val target: Path,
    ) : PreparedFileOperation
}

private sealed interface JournalEntry {
    data class Replace(
        val targetRelativePath: String,
        val payloadRelativePath: String,
    ) : JournalEntry

    data class Delete(
        val targetRelativePath: String,
    ) : JournalEntry
}

private fun copyFileIfPresent(
    source: Path,
    target: Path,
) {
    if (!Filesystem.exists(source)) {
        return
    }
    Filesystem.copy(source, target, replaceExisting = true, createParentDirectories = true)
    Filesystem.openReadWrite(target).use { it.sync(SyncMode.FULL) }
}

private fun readWholeFileIfPresent(path: Path): ByteArray? {
    if (!Filesystem.exists(path)) {
        return null
    }
    return Filesystem.openReadOnly(path).use { handle ->
        val size = handle.size()
        require(size <= Int.MAX_VALUE.toLong()) { "File too large to read into memory: $path" }
        val bytes = ByteArray(size.toInt())
        handle.readExactlyAt(0L, bytes)
        bytes
    }
}

internal fun recoverJournaledTransactions(world: WorldDirectory): WorldJournalRecoveryResult {
    return withWorldWriteLock(world.root) {
        val journalBase = pathChildOf(world.root, JOURNAL_DIRECTORY_NAME)
        if (!Filesystem.exists(journalBase, followSymlinks = false) || !Filesystem.stat(journalBase, followSymlinks = false).isDirectory) {
            return@withWorldWriteLock WorldJournalRecoveryResult(
                recoveredTransactions = 0,
                appliedOperations = 0,
                ignoredIncompleteTransactions = 0,
            )
        }

        var recoveredTransactions = 0
        var appliedOperations = 0
        var ignoredIncompleteTransactions = 0

        for (txDirectory in Filesystem.list(journalBase).sortedWith(journalRecoveryOrderComparator())) {
            if (!Filesystem.stat(txDirectory, followSymlinks = false).isDirectory) {
                continue
            }

            val readyPath = pathChildOf(txDirectory, JOURNAL_READY_FILE_NAME)
            if (!Filesystem.exists(readyPath)) {
                ignoredIncompleteTransactions++
                continue
            }

            val manifestPath = pathChildOf(txDirectory, JOURNAL_MANIFEST_FILE_NAME)
            val manifestBytes =
                readWholeFileIfPresent(manifestPath)
                    ?: throw WorldJournalFormatException("Missing journal manifest in $txDirectory")
            val operations = parseJournalManifest(manifestBytes).map { it.toPreparedOperation(world, txDirectory) }
            for (operation in operations) {
                when (operation) {
                    is PreparedFileOperation.ReplaceBytes -> Filesystem.atomicReplaceBytes(operation.target, operation.bytes)
                    is PreparedFileOperation.ReplaceFromPath -> atomicReplaceFromPath(operation.target, operation.source)
                    is PreparedFileOperation.Delete -> {
                        Filesystem.delete(operation.target, recursive = false, ignoreMissing = true)
                        syncParentDirectoryIfSupportedStatic(operation.target)
                    }
                }
            }

            Filesystem.delete(txDirectory, recursive = true, ignoreMissing = true)
            syncParentDirectoryIfSupportedStatic(txDirectory)
            recoveredTransactions++
            appliedOperations += operations.size
        }

        WorldJournalRecoveryResult(
            recoveredTransactions = recoveredTransactions,
            appliedOperations = appliedOperations,
            ignoredIncompleteTransactions = ignoredIncompleteTransactions,
        )
    }
}

private fun directWriteBytes(
    path: Path,
    bytes: ByteArray,
) {
    pathParentOf(path)?.let(Filesystem::createDirectories)
    Filesystem.openWriteOnly(path, create = true, truncateExisting = true).use { handle ->
        handle.writeFullyAt(0L, bytes)
        handle.truncate(bytes.size.toLong())
    }
}

private fun directReplaceFromPath(
    target: Path,
    source: Path,
) {
    Filesystem.copy(source, target, replaceExisting = true, createParentDirectories = true)
}

private fun atomicReplaceFromPath(
    target: Path,
    source: Path,
) {
    Filesystem.atomicReplace(target) { handle ->
        Filesystem.openReadOnly(source).use { input ->
            input.copyTo(handle)
        }
    }
}

private fun syncParentDirectoryIfSupportedStatic(path: Path) {
    val parent = pathParentOf(path) ?: return
    if (Filesystem.capabilities().directorySync != CapabilityGuarantee.UNAVAILABLE) {
        Filesystem.syncDirectory(parent)
    }
}

internal inline fun <T> withWorldWriteLock(
    worldRoot: Path,
    block: () -> T,
): T {
    return withWorldLock(worldRoot, LockKind.EXCLUSIVE, block)
}

internal inline fun <T> withWorldReadLock(
    worldRoot: Path,
    block: () -> T,
): T {
    return withWorldLock(worldRoot, LockKind.SHARED, block)
}

private inline fun <T> withWorldLock(
    worldRoot: Path,
    kind: LockKind,
    block: () -> T,
): T {
    val lockPath = pathChildOf(worldRoot, WORLD_LOCK_FILE_NAME)
    pathParentOf(lockPath)?.let(Filesystem::createDirectories)
    val created = !Filesystem.exists(lockPath)
    return Filesystem.openReadWrite(lockPath, create = true).use { handle ->
        handle.lock(kind = kind).use<FileRangeLock, T> {
            if (created) {
                handle.sync(SyncMode.FULL)
                syncParentDirectoryIfSupportedStatic(lockPath)
            }
            block()
        }
    }
}

private fun capturePathState(path: Path): PathStateSnapshot {
    if (!Filesystem.exists(path, followSymlinks = false)) {
        return PathStateSnapshot(
            type = null,
            size = null,
            fileIdentity = null,
            modifiedAtEpochMillis = null,
            contentFingerprint = null,
        )
    }
    val metadata = Filesystem.stat(path, followSymlinks = false)
    return PathStateSnapshot(
        type = metadata.type,
        size = metadata.size,
        fileIdentity = metadata.fileIdentity,
        modifiedAtEpochMillis = metadata.modifiedAt?.toEpochMilliseconds(),
        contentFingerprint = computePathContentFingerprint(path, metadata),
    )
}

private data class PathStateSnapshot(
    val type: EntryType?,
    val size: Long?,
    val fileIdentity: FileIdentity?,
    val modifiedAtEpochMillis: Long?,
    val contentFingerprint: ULong?,
)

private fun computePathContentFingerprint(
    path: Path,
    metadata: one.wabbit.filesystem.FileMetadata,
): ULong? {
    if (!metadata.isRegularFile) {
        return null
    }

    return Filesystem.openReadOnly(path).use { handle ->
        val buffer = ByteArray(CONFLICT_FINGERPRINT_BUFFER_BYTES)
        var offset = 0L
        var hash = FNV1A_64_OFFSET_BASIS

        while (true) {
            val read = handle.readAt(offset, buffer, 0, buffer.size)
            if (read == 0) {
                break
            }
            for (index in 0 until read) {
                hash = (hash xor buffer[index].toUByte().toULong()) * FNV1A_64_PRIME
            }
            offset += read.toLong()
        }

        hash
    }
}

private fun reserveJournalSequence(journalBase: Path): Long {
    val sequencePath = pathChildOf(journalBase, JOURNAL_SEQUENCE_FILE_NAME)
    var created = false
    val reserved =
        Filesystem.openReadWrite(sequencePath, create = true).use { handle ->
            handle.lock().use {
                val size = handle.size()
                if (size == 0L) {
                    created = true
                }
                val nextSequence =
                    if (size == 0L) {
                        1L
                    } else {
                        val bytes = ByteArray(size.toInt())
                        handle.readExactlyAt(0L, bytes)
                        bytes.decodeToString().trim().toLongOrNull()?.takeIf { it > 0L }
                            ?: throw WorldJournalFormatException("Invalid journal sequence counter in $sequencePath")
                    }
                val updatedBytes = (nextSequence + 1L).toString().encodeToByteArray()
                handle.writeFullyAt(0L, updatedBytes)
                handle.truncate(updatedBytes.size.toLong())
                handle.sync(SyncMode.FULL)
                nextSequence
            }
        }
    if (created) {
        syncParentDirectoryIfSupportedStatic(sequencePath)
    }
    return reserved
}

private fun formatJournalSequence(sequence: Long): String {
    require(sequence >= 0L) { "Journal sequence must be non-negative: $sequence" }
    return sequence.toString().padStart(JOURNAL_SEQUENCE_PAD_WIDTH, '0')
}

private fun journalRecoveryOrderComparator(): Comparator<Path> =
    compareBy<Path>(
        { journalSequenceFromPath(it) != null },
        { journalSequenceFromPath(it) ?: Long.MIN_VALUE },
        { it.toString() },
    )

private fun journalSequenceFromPath(path: Path): Long? =
    JOURNAL_DIRECTORY_SEQUENCE_REGEX
        .matchEntire(path.toString().substringAfterLast('/').substringAfterLast('\\'))
        ?.groupValues
        ?.getOrNull(1)
        ?.toLongOrNull()

private fun encodeJournalManifest(entries: List<JournalEntry>): ByteArray =
    buildString {
        append(JOURNAL_MANIFEST_HEADER)
        append('\n')
        for (entry in entries) {
            when (entry) {
                is JournalEntry.Replace -> {
                    append("replace\t")
                    append(escapeJournalField(entry.targetRelativePath))
                    append('\t')
                    append(escapeJournalField(entry.payloadRelativePath))
                }

                is JournalEntry.Delete -> {
                    append("delete\t")
                    append(escapeJournalField(entry.targetRelativePath))
                }
            }
            append('\n')
        }
    }.encodeToByteArray()

private fun parseJournalManifest(bytes: ByteArray): List<JournalEntry> {
    val lines = bytes.decodeToString().lines()
    if (lines.isEmpty() || lines.first() != JOURNAL_MANIFEST_HEADER) {
        throw WorldJournalFormatException("Unsupported world journal manifest header")
    }

    return lines
        .drop(1)
        .filter { it.isNotBlank() }
        .map { line ->
            val parts = splitJournalLine(line)
            when (parts.firstOrNull()) {
                "replace" -> {
                    if (parts.size != 3) {
                        throw WorldJournalFormatException("Invalid replace journal entry: $line")
                    }
                    JournalEntry.Replace(parts[1], parts[2])
                }

                "delete" -> {
                    if (parts.size != 2) {
                        throw WorldJournalFormatException("Invalid delete journal entry: $line")
                    }
                    JournalEntry.Delete(parts[1])
                }

                else -> throw WorldJournalFormatException("Unsupported world journal entry: $line")
            }
        }
}

private fun JournalEntry.toPreparedOperation(
    world: WorldDirectory,
    txDirectory: Path,
): PreparedFileOperation =
    when (this) {
        is JournalEntry.Replace ->
            PreparedFileOperation.ReplaceFromPath(
                target =
                    try {
                        resolveRelativePath(world.root, targetRelativePath)
                    } catch (e: IllegalArgumentException) {
                        throw WorldJournalFormatException("Journal target path escaped world root: $targetRelativePath", e)
                    },
                source =
                    try {
                        val payloadPath = resolveRelativePath(txDirectory, payloadRelativePath)
                        if (!Filesystem.exists(payloadPath)) {
                            throw WorldJournalFormatException("Missing journal payload $payloadRelativePath in $txDirectory")
                        }
                        payloadPath
                    } catch (e: IllegalArgumentException) {
                        throw WorldJournalFormatException("Journal payload path escaped journal root: $payloadRelativePath", e)
                    },
            )

        is JournalEntry.Delete ->
            PreparedFileOperation.Delete(
                target =
                    try {
                        resolveRelativePath(world.root, targetRelativePath)
                    } catch (e: IllegalArgumentException) {
                        throw WorldJournalFormatException("Journal target path escaped world root: $targetRelativePath", e)
                    },
            )
    }

private fun resolveRelativePath(
    base: Path,
    relativePath: String,
): Path = pathResolveRelative(base, relativePath)

private fun escapeJournalField(value: String): String =
    buildString(value.length) {
        for (ch in value) {
            when (ch) {
                '\\' -> append("\\\\")
                '\t' -> append("\\t")
                '\n' -> append("\\n")
                else -> append(ch)
            }
        }
    }

private fun splitJournalLine(line: String): List<String> {
    val fields = ArrayList<String>()
    val current = StringBuilder()
    var escaping = false
    for (ch in line) {
        if (escaping) {
            current.append(
                when (ch) {
                    't' -> '\t'
                    'n' -> '\n'
                    '\\' -> '\\'
                    else -> ch
                },
            )
            escaping = false
            continue
        }
        when (ch) {
            '\\' -> escaping = true
            '\t' -> {
                fields += current.toString()
                current.setLength(0)
            }

            else -> current.append(ch)
        }
    }
    if (escaping) {
        current.append('\\')
    }
    fields += current.toString()
    return fields
}

private const val STAGING_DIRECTORY_NAME = ".mcworld-tx"
private const val WORLD_LOCK_FILE_NAME = ".mcworld.lock"
private const val JOURNAL_DIRECTORY_NAME = ".mcworld-journal"
private const val JOURNAL_SEQUENCE_FILE_NAME = "NEXT_SEQUENCE"
private const val JOURNAL_PAYLOAD_DIRECTORY_NAME = "payloads"
private const val JOURNAL_MANIFEST_FILE_NAME = "journal.txt"
private const val JOURNAL_READY_FILE_NAME = "READY"
private const val JOURNAL_MANIFEST_HEADER = "MCWORLD-JOURNAL\t1"
private const val JOURNAL_SEQUENCE_PAD_WIDTH = 20
private const val CONFLICT_FINGERPRINT_BUFFER_BYTES = 64 * 1024
private val FNV1A_64_OFFSET_BASIS = 14695981039346656037uL
private val FNV1A_64_PRIME = 1099511628211uL
private val JOURNAL_DIRECTORY_SEQUENCE_REGEX = Regex("""tx-(\d+)(?:-.+)?""")
