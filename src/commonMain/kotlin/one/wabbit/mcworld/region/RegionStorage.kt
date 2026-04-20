package one.wabbit.mcworld.region

import kotlinx.io.files.Path
import one.wabbit.compression.Compression
import one.wabbit.compression.CompressionFormat
import one.wabbit.filesystem.FileHandle
import one.wabbit.filesystem.Filesystem
import one.wabbit.filesystem.ReadableFileHandle
import one.wabbit.filesystem.SyncMode
import one.wabbit.filesystem.readExactlyAt
import one.wabbit.filesystem.use
import one.wabbit.filesystem.writeFullyAt
import one.wabbit.mcworld.McWorldFormatException
import one.wabbit.mcworld.chunk.ChunkCodec
import one.wabbit.mcworld.chunk.ChunkDecodeException
import one.wabbit.mcworld.chunk.ChunkDataEnvelope
import one.wabbit.mcworld.chunk.MutableChunkDataEnvelope
import one.wabbit.mcworld.compat.WorldCompatibilityProfile
import one.wabbit.mcworld.compat.WorldCompatibilityProfiles
import one.wabbit.mcworld.internal.io.ByteArrayBinaryView
import one.wabbit.mcworld.internal.path.pathChildOf
import one.wabbit.mcworld.internal.path.pathParentOf

enum class RegionCompression(
    val markerId: Int,
    val codecFormat: CompressionFormat?,
) {
    GZIP(1, CompressionFormat.GZIP),
    ZLIB(2, CompressionFormat.ZLIB),
    NONE(3, null),
    LZ4(4, CompressionFormat.WLZ4),
    ;

    fun compress(bytes: ByteArray): ByteArray =
        when (val format = codecFormat) {
            null -> bytes
            else -> Compression.compress(format, bytes)
        }

    fun decompress(bytes: ByteArray): ByteArray =
        when (val format = codecFormat) {
            null -> bytes
            else -> Compression.decompress(format, bytes)
        }

    companion object {
        fun fromMarkerId(markerId: Int): RegionCompression? = entries.firstOrNull { it.markerId == markerId }
    }
}

data class RegionChunkEncoding(
    val compression: RegionCompression,
    val external: Boolean = false,
) {
    val markerByte: Byte
        get() = ((compression.markerId and 0x7F) or if (external) RegionConstants.EXTERNAL_STREAM_FLAG else 0).toByte()

    companion object {
        fun decode(markerByte: Byte): RegionChunkEncoding? {
            val marker = markerByte.toInt() and 0xFF
            val compression = RegionCompression.fromMarkerId(marker and 0x7F) ?: return null
            return RegionChunkEncoding(
                compression = compression,
                external = (marker and RegionConstants.EXTERNAL_STREAM_FLAG) != 0,
            )
        }
    }
}

data class RegionChunkPayload(
    val compression: RegionCompression,
    val bytes: ByteArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RegionChunkPayload) return false

        return compression == other.compression &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = compression.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }

    fun decompressedBytes(): ByteArray = compression.decompress(bytes)

    companion object {
        fun fromUncompressed(
            bytes: ByteArray,
            compression: RegionCompression = RegionCompression.ZLIB,
        ): RegionChunkPayload = RegionChunkPayload(compression, compression.compress(bytes))
    }
}

data class StoredRegionChunk(
    val payload: RegionChunkPayload,
    val external: Boolean,
)

data class RegionLocation(
    val sectorOffset: Int,
    val sectorCount: Int,
) {
    init {
        require(sectorOffset >= 0) { "sectorOffset must be non-negative" }
        require(sectorOffset <= 0xFFFFFF) { "sectorOffset must fit in 24 bits" }
        require(sectorCount in 0..0xFF) { "sectorCount must fit in 8 bits" }
        require((sectorOffset == 0) == (sectorCount == 0)) {
            "sectorOffset and sectorCount must both be zero for empty entries"
        }
    }

    val isPresent: Boolean
        get() = sectorOffset != 0

    val byteOffset: Long
        get() = sectorOffset.toLong() * RegionConstants.SECTOR_BYTES

    val maxByteLength: Long
        get() = sectorCount.toLong() * RegionConstants.SECTOR_BYTES

    fun toPackedInt(): Int = (sectorOffset shl 8) or sectorCount

    companion object {
        val EMPTY = RegionLocation(0, 0)

        fun fromPackedInt(packed: Int): RegionLocation =
            RegionLocation(
                sectorOffset = packed ushr 8,
                sectorCount = packed and 0xFF,
            )
    }
}

data class RegionHeaderEntry(
    val location: RegionLocation,
    val timestampSeconds: Long,
) {
    val isPresent: Boolean
        get() = location.isPresent

    companion object {
        val EMPTY = RegionHeaderEntry(RegionLocation.EMPTY, 0L)
    }
}

class RegionHeader private constructor(
    private val packedLocations: IntArray,
    private val timestamps: LongArray,
) {
    init {
        require(packedLocations.size == RegionConstants.CHUNKS_PER_REGION) {
            "Expected ${RegionConstants.CHUNKS_PER_REGION} location entries, got ${packedLocations.size}"
        }
        require(timestamps.size == RegionConstants.CHUNKS_PER_REGION) {
            "Expected ${RegionConstants.CHUNKS_PER_REGION} timestamp entries, got ${timestamps.size}"
        }
    }

    fun locationAt(index: Int): RegionLocation = RegionLocation.fromPackedInt(packedLocations[index])

    fun locationAt(local: RegionLocalChunkPosition): RegionLocation = locationAt(local.index)

    fun entryAt(index: Int): RegionHeaderEntry =
        RegionHeaderEntry(
            location = RegionLocation.fromPackedInt(packedLocations[index]),
            timestampSeconds = timestamps[index],
        )

    fun entryAt(local: RegionLocalChunkPosition): RegionHeaderEntry = entryAt(local.index)

    fun withEntry(
        local: RegionLocalChunkPosition,
        entry: RegionHeaderEntry,
    ): RegionHeader = withEntry(local.index, entry)

    fun withEntry(
        index: Int,
        entry: RegionHeaderEntry,
    ): RegionHeader {
        require(entry.timestampSeconds in 0L..MAX_REGION_TIMESTAMP_SECONDS) {
            "Region timestamp must be in [0, $MAX_REGION_TIMESTAMP_SECONDS], got ${entry.timestampSeconds}"
        }
        val updatedLocations = packedLocations.copyOf()
        val updatedTimestamps = timestamps.copyOf()
        updatedLocations[index] = entry.location.toPackedInt()
        updatedTimestamps[index] = entry.timestampSeconds
        return RegionHeader(updatedLocations, updatedTimestamps)
    }

    fun toByteArray(): ByteArray {
        val bytes = ByteArray(RegionConstants.HEADER_BYTES)
        val view = ByteArrayBinaryView(bytes)
        for (index in 0 until RegionConstants.CHUNKS_PER_REGION) {
            view.putU32Be((index * RegionConstants.LOCATION_ENTRY_BYTES).toLong(), packedLocations[index].toUInt())
            view.putU32Be(
                (RegionConstants.LOCATION_TABLE_BYTES + index * RegionConstants.TIMESTAMP_ENTRY_BYTES).toLong(),
                timestamps[index].toUInt(),
            )
        }
        return bytes
    }

    companion object {
        fun empty(): RegionHeader =
            RegionHeader(
                packedLocations = IntArray(RegionConstants.CHUNKS_PER_REGION),
                timestamps = LongArray(RegionConstants.CHUNKS_PER_REGION),
            )

        fun parse(bytes: ByteArray): RegionHeader {
            if (bytes.size != RegionConstants.HEADER_BYTES) {
                throw RegionFormatException("Expected ${RegionConstants.HEADER_BYTES} header bytes, got ${bytes.size}")
            }
            val view = ByteArrayBinaryView(bytes)
            val packedLocations = IntArray(RegionConstants.CHUNKS_PER_REGION)
            val timestamps = LongArray(RegionConstants.CHUNKS_PER_REGION)
            for (index in 0 until RegionConstants.CHUNKS_PER_REGION) {
                packedLocations[index] =
                    view.getU32Be((index * RegionConstants.LOCATION_ENTRY_BYTES).toLong()).toInt()
                timestamps[index] =
                    view.getU32Be(
                        (RegionConstants.LOCATION_TABLE_BYTES + index * RegionConstants.TIMESTAMP_ENTRY_BYTES).toLong(),
                    ).toLong()
            }
            return RegionHeader(packedLocations, timestamps)
        }
    }
}

class RegionFormatException(
    message: String,
    cause: Throwable? = null,
) : McWorldFormatException(message, cause)

class RegionBlobStore(
    val region: RegionCoordinate,
    val path: Path,
    val externalDirectory: Path = pathParentOf(path) ?: Path("."),
) {
    fun readHeader(): RegionHeader {
        if (!Filesystem.exists(path)) {
            return RegionHeader.empty()
        }

        return Filesystem.openReadOnly(path).use { handle ->
            readHeader(handle)
        }
    }

    fun readChunk(local: RegionLocalChunkPosition): StoredRegionChunk? {
        if (!Filesystem.exists(path)) {
            return null
        }

        return Filesystem.openReadOnly(path).use { handle ->
            val header = readHeader(handle)
            val entry = header.entryAt(local)
            if (!entry.isPresent) {
                return@use null
            }

            val fileSize = handle.size()
            val sectorCount = resolveActualSectorCount(handle, entry.location, fileSize)
            validateLocationFitsInFile(entry.location, sectorCount, fileSize)
            val chunkBytes = ByteArray(sectorCount * RegionConstants.SECTOR_BYTES)
            val read = handle.readExactlyAt(entry.location.byteOffset, chunkBytes)
            if (read < RegionConstants.CHUNK_HEADER_BYTES) {
                throw RegionFormatException("Chunk ${local.index} in $path is truncated")
            }

            val declaredLength = readInt32Be(chunkBytes, 0)
            if (declaredLength <= 0) {
                throw RegionFormatException("Chunk ${local.index} in $path has invalid declared length $declaredLength")
            }
            if (declaredLength + 4 > read) {
                throw RegionFormatException(
                    "Chunk ${local.index} in $path is truncated: declared $declaredLength bytes, read ${read - 4}",
                )
            }

            val encoding =
                RegionChunkEncoding.decode(chunkBytes[4])
                    ?: throw RegionFormatException("Chunk ${local.index} in $path uses an unknown compression marker")

            return@use if (encoding.external) {
                if (declaredLength != 1) {
                    throw RegionFormatException("External chunk stub for ${local.index} in $path has invalid length $declaredLength")
                }
                val externalPath = externalChunkPath(local)
                if (!Filesystem.exists(externalPath)) {
                    throw RegionFormatException("External chunk file missing for ${local.index}: $externalPath")
                }
                val externalBytes = readWholeFile(externalPath)
                StoredRegionChunk(
                    payload = RegionChunkPayload(encoding.compression, externalBytes),
                    external = true,
                )
            } else {
                val compressedSize = declaredLength - 1
                StoredRegionChunk(
                    payload =
                        RegionChunkPayload(
                            compression = encoding.compression,
                            bytes = chunkBytes.copyOfRange(5, 5 + compressedSize),
                        ),
                    external = false,
                )
            }
        }
    }

    fun readDecodedChunk(
        local: RegionLocalChunkPosition,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): ChunkDataEnvelope? {
        val stored = readChunk(local) ?: return null
        compatibility.validateReadCompression(stored.payload.compression, "Chunk slot ${local.index} in $path")
        val decoded =
            try {
                ChunkCodec.decodeNamedChunkNbt(stored.payload.decompressedBytes(), compatibility)
            } catch (e: ChunkDecodeException) {
                throw RegionFormatException("Failed to decode chunk slot ${local.index} in $path", e)
            } catch (e: IllegalArgumentException) {
                throw RegionFormatException("Failed to decode chunk slot ${local.index} in $path", e)
            }
        val expectedCoordinate = region.globalChunkOf(local)
        if (decoded.chunkCoordinate != expectedCoordinate) {
            throw RegionFormatException(
                "Chunk at slot ${local.index} in $path decoded as (${decoded.chunkCoordinate.x}, ${decoded.chunkCoordinate.z}) instead of (${expectedCoordinate.x}, ${expectedCoordinate.z})",
            )
        }
        return decoded
    }

    fun readMutableChunk(
        local: RegionLocalChunkPosition,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): MutableChunkDataEnvelope? =
        readDecodedChunk(local, compatibility)?.toMutable()

    fun writeChunk(
        local: RegionLocalChunkPosition,
        payload: RegionChunkPayload,
        timestampSeconds: Long,
    ) {
        ensureParentDirectories()

        Filesystem.openReadWrite(path, create = true).use { handle ->
            ensureInitialized(handle)
            val header = readHeader(handle)
            val previousChunk = header.entryAt(local)
            val sectorMap = buildSectorMap(handle, header, excludedLocal = local)
            val storedBytes = createStoredChunkBytes(payload)
            val requiresExternal = sectorsForByteCount(storedBytes.size.toLong()) >= RegionConstants.EXTERNAL_CHUNK_THRESHOLD_SECTORS
            val newLocation =
                if (requiresExternal) {
                    val externalPath = externalChunkPath(local)
                    Filesystem.atomicReplaceBytes(externalPath, payload.bytes)
                    val stub = createExternalStubBytes(payload.compression)
                    writeAllocation(handle, sectorMap, stub)
                } else {
                    writeAllocation(handle, sectorMap, storedBytes)
                }

            val updatedHeader =
                header.withEntry(
                    local = local,
                    entry = RegionHeaderEntry(newLocation, timestampSeconds),
                )
            handle.writeFullyAt(0L, updatedHeader.toByteArray())
            handle.sync(SyncMode.FULL)

            if (previousChunk.isPresent && isExternalChunk(handle, previousChunk.location)) {
                val previousExternalPath = externalChunkPath(local)
                if (!requiresExternal) {
                    Filesystem.delete(previousExternalPath, recursive = false, ignoreMissing = true)
                }
            }
        }
    }

    fun writeDecodedChunk(
        local: RegionLocalChunkPosition,
        chunk: ChunkDataEnvelope,
        compression: RegionCompression = RegionCompression.ZLIB,
        timestampSeconds: Long = readHeader().entryAt(local).timestampSeconds,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ) {
        requireChunkMatchesSlot(local, chunk.chunkCoordinate)
        compatibility.validateWriteCompression(compression, "Chunk ${chunk.chunkCoordinate}")
        val encoded = ChunkCodec.encodeNamedChunkNbt(chunk, compatibility = compatibility)
        writeChunk(
            local = local,
            payload = RegionChunkPayload.fromUncompressed(encoded, compression),
            timestampSeconds = timestampSeconds,
        )
    }

    fun writeMutableChunk(
        local: RegionLocalChunkPosition,
        chunk: MutableChunkDataEnvelope,
        compression: RegionCompression = RegionCompression.ZLIB,
        timestampSeconds: Long = readHeader().entryAt(local).timestampSeconds,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ) {
        requireChunkMatchesSlot(local, chunk.chunkCoordinate)
        writeDecodedChunk(
            local = local,
            chunk = chunk.toImmutable(),
            compression = compression,
            timestampSeconds = timestampSeconds,
            compatibility = compatibility,
        )
    }

    fun deleteChunk(local: RegionLocalChunkPosition) {
        if (!Filesystem.exists(path)) {
            return
        }

        Filesystem.openReadWrite(path).use { handle ->
            val header = readHeader(handle)
            val previousEntry = header.entryAt(local)
            if (!previousEntry.isPresent) {
                return@use
            }

            val updated = header.withEntry(local, RegionHeaderEntry.EMPTY)
            handle.writeFullyAt(0L, updated.toByteArray())
            handle.sync(SyncMode.FULL)

            if (isExternalChunk(handle, previousEntry.location)) {
                Filesystem.delete(externalChunkPath(local), recursive = false, ignoreMissing = true)
            }
        }
    }

    fun externalChunkPath(local: RegionLocalChunkPosition): Path {
        val globalChunk = region.globalChunkOf(local)
        return pathChildOf(externalDirectory, "c.${globalChunk.x}.${globalChunk.z}.mcc")
    }

    companion object {
        fun fromRegionPath(
            path: Path,
            externalDirectory: Path? = null,
        ): RegionBlobStore {
            val region =
                RegionCoordinate.fromRegionFile(path)
                    ?: throw IllegalArgumentException("Unable to infer region coordinate from path: $path")
            return RegionBlobStore(
                region = region,
                path = path,
                externalDirectory = externalDirectory ?: (pathParentOf(path) ?: Path(".")),
            )
        }
    }

    private fun ensureParentDirectories() {
        val parent = pathParentOf(path)
        if (parent != null) {
            Filesystem.createDirectories(parent)
        }
        Filesystem.createDirectories(externalDirectory)
    }

    private fun ensureInitialized(handle: FileHandle) {
        val size = handle.size()
        if (size == 0L) {
            handle.writeFullyAt(0L, RegionHeader.empty().toByteArray())
            handle.truncate(RegionConstants.HEADER_BYTES.toLong())
            handle.sync(SyncMode.FULL)
            return
        }
        if (size < RegionConstants.HEADER_BYTES.toLong()) {
            throw RegionFormatException("Region file $path is smaller than the required ${RegionConstants.HEADER_BYTES}-byte header")
        }
    }

    private fun writeAllocation(
        handle: FileHandle,
        sectorMap: SectorMap,
        bytes: ByteArray,
    ): RegionLocation {
        val sectorCount = sectorsForByteCount(bytes.size.toLong())
        val sectorOffset = sectorMap.allocate(sectorCount)
        val byteOffset = sectorOffset.toLong() * RegionConstants.SECTOR_BYTES
        val requiredFileSize = byteOffset + sectorCount.toLong() * RegionConstants.SECTOR_BYTES
        if (handle.size() < requiredFileSize) {
            handle.preallocate(requiredFileSize)
        }
        handle.writeFullyAt(byteOffset, bytes)
        return RegionLocation(sectorOffset = sectorOffset, sectorCount = sectorCount.coerceAtMost(0xFF))
    }

    private fun buildSectorMap(
        handle: FileHandle,
        header: RegionHeader,
        excludedLocal: RegionLocalChunkPosition? = null,
    ): SectorMap {
        val fileSectors = maxOf(RegionConstants.HEADER_SECTORS, sectorsForByteCount(handle.size()))
        val sectorMap = SectorMap(fileSectors + 1)
        sectorMap.markUsed(0, RegionConstants.HEADER_SECTORS)
        for (index in 0 until RegionConstants.CHUNKS_PER_REGION) {
            if (excludedLocal?.index == index) {
                continue
            }
            val location = header.locationAt(index)
            if (!location.isPresent) {
                continue
            }
            val actualSectorCount = resolveActualSectorCount(handle, location, handle.size())
            if (location.sectorOffset < RegionConstants.HEADER_SECTORS) {
                throw RegionFormatException("Chunk $index in $path points into the region header")
            }
            if (!sectorMap.markUsed(location.sectorOffset, actualSectorCount)) {
                throw RegionFormatException("Chunk $index in $path overlaps an already allocated sector range")
            }
        }
        return sectorMap
    }

    private fun resolveActualSectorCount(
        handle: ReadableFileHandle,
        location: RegionLocation,
        fileSize: Long,
    ): Int {
        if (!location.isPresent) {
            return 0
        }
        if (location.sectorCount != 0xFF) {
            return location.sectorCount
        }

        val remainingBytes = fileSize - location.byteOffset
        if (remainingBytes < RegionConstants.CHUNK_HEADER_BYTES.toLong()) {
            throw RegionFormatException("Chunk at sector ${location.sectorOffset} in $path is truncated before its length field")
        }
        val prefix = ByteArray(4)
        val read = handle.readExactlyAt(location.byteOffset, prefix)
        if (read < 4) {
            throw RegionFormatException("Chunk at sector ${location.sectorOffset} in $path is truncated before its length field")
        }
        val declaredLength = readInt32Be(prefix, 0)
        if (declaredLength <= 0) {
            throw RegionFormatException("Chunk at sector ${location.sectorOffset} in $path has invalid declared length $declaredLength")
        }
        val totalBytes = declaredLength.toLong() + 4L
        if (totalBytes > remainingBytes) {
            throw RegionFormatException(
                "Chunk at sector ${location.sectorOffset} in $path declares $declaredLength bytes but only $remainingBytes remain in the file",
            )
        }
        val sectorCount = sectorsForByteCount(totalBytes)
        if (sectorCount > MAX_READABLE_CHUNK_SECTORS) {
            throw RegionFormatException(
                "Chunk at sector ${location.sectorOffset} in $path requires $sectorCount sectors which exceeds the readable limit $MAX_READABLE_CHUNK_SECTORS",
            )
        }
        return sectorCount
    }

    private fun validateLocationFitsInFile(
        location: RegionLocation,
        sectorCount: Int,
        fileSize: Long,
    ) {
        val byteLength = sectorCount.toLong() * RegionConstants.SECTOR_BYTES
        if (byteLength > fileSize - location.byteOffset) {
            throw RegionFormatException(
                "Chunk at sector ${location.sectorOffset} in $path spans $byteLength bytes but only ${fileSize - location.byteOffset} remain in the file",
            )
        }
    }

    private fun requireChunkMatchesSlot(
        local: RegionLocalChunkPosition,
        coordinate: one.wabbit.mcworld.chunk.ChunkCoordinate,
    ) {
        val expected = region.globalChunkOf(local)
        require(coordinate.x == expected.x && coordinate.z == expected.z) {
            "Chunk (${coordinate.x}, ${coordinate.z}) does not belong in slot ${local.index} of $path; expected (${expected.x}, ${expected.z})"
        }
    }

    private fun isExternalChunk(
        handle: ReadableFileHandle,
        location: RegionLocation,
    ): Boolean {
        val marker = ByteArray(5)
        val read = handle.readExactlyAt(location.byteOffset, marker, 0, 5)
        if (read < 5) {
            throw RegionFormatException("Chunk at sector ${location.sectorOffset} in $path is truncated")
        }
        return RegionChunkEncoding.decode(marker[4])?.external == true
    }

    private fun readHeader(handle: ReadableFileHandle): RegionHeader {
        val size = handle.size()
        if (size == 0L) {
            return RegionHeader.empty()
        }
        if (size < RegionConstants.HEADER_BYTES.toLong()) {
            throw RegionFormatException("Region file $path is truncated: expected ${RegionConstants.HEADER_BYTES} header bytes, got $size")
        }
        val bytes = ByteArray(RegionConstants.HEADER_BYTES)
        val read = handle.readExactlyAt(0L, bytes)
        if (read < bytes.size) {
            throw RegionFormatException("Region file $path ended while reading its header")
        }
        return RegionHeader.parse(bytes)
    }
}

private const val MAX_READABLE_CHUNK_SECTORS: Int = 0xFF

private class SectorMap(initialSize: Int) {
    private var used = BooleanArray(initialSize.coerceAtLeast(RegionConstants.HEADER_SECTORS + 1))

    fun markUsed(
        sectorOffset: Int,
        sectorCount: Int,
    ): Boolean {
        ensureCapacity(sectorOffset + sectorCount)
        for (sector in sectorOffset until sectorOffset + sectorCount) {
            if (used[sector]) {
                return false
            }
        }
        for (sector in sectorOffset until sectorOffset + sectorCount) {
            used[sector] = true
        }
        return true
    }

    fun allocate(sectorCount: Int): Int {
        require(sectorCount > 0) { "sectorCount must be positive" }
        var start = RegionConstants.HEADER_SECTORS
        while (true) {
            ensureCapacity(start + sectorCount)
            var fits = true
            for (sector in start until start + sectorCount) {
                if (used[sector]) {
                    fits = false
                    start = sector + 1
                    break
                }
            }
            if (fits) {
                markUsed(start, sectorCount)
                return start
            }
        }
    }

    private fun ensureCapacity(requiredSize: Int) {
        if (requiredSize <= used.size) {
            return
        }
        var nextSize = used.size
        while (nextSize < requiredSize) {
            nextSize *= 2
        }
        used = used.copyOf(nextSize)
    }
}

private fun createStoredChunkBytes(payload: RegionChunkPayload): ByteArray {
    val length = payload.bytes.size + 1
    val bytes = ByteArray(4 + length)
    writeInt32Be(bytes, 0, length)
    bytes[4] = RegionChunkEncoding(payload.compression, external = false).markerByte
    payload.bytes.copyInto(bytes, destinationOffset = 5)
    return bytes
}

private fun createExternalStubBytes(compression: RegionCompression): ByteArray {
    val bytes = ByteArray(RegionConstants.CHUNK_HEADER_BYTES)
    writeInt32Be(bytes, 0, 1)
    bytes[4] = RegionChunkEncoding(compression, external = true).markerByte
    return bytes
}

private fun readWholeFile(path: Path): ByteArray =
    Filesystem.openReadOnly(path).use { handle ->
        val size = handle.size()
        require(size <= Int.MAX_VALUE.toLong()) { "File too large to read into memory: $path" }
        val bytes = ByteArray(size.toInt())
        handle.readExactlyAt(0L, bytes)
        bytes
    }

private fun readInt32Be(
    bytes: ByteArray,
    offset: Int,
): Int =
    ((bytes[offset].toInt() and 0xFF) shl 24) or
        ((bytes[offset + 1].toInt() and 0xFF) shl 16) or
        ((bytes[offset + 2].toInt() and 0xFF) shl 8) or
        (bytes[offset + 3].toInt() and 0xFF)

private fun writeInt32Be(
    bytes: ByteArray,
    offset: Int,
    value: Int,
) {
    bytes[offset] = ((value ushr 24) and 0xFF).toByte()
    bytes[offset + 1] = ((value ushr 16) and 0xFF).toByte()
    bytes[offset + 2] = ((value ushr 8) and 0xFF).toByte()
    bytes[offset + 3] = (value and 0xFF).toByte()
}

internal const val MAX_REGION_TIMESTAMP_SECONDS: Long = 0xFFFF_FFFFL
