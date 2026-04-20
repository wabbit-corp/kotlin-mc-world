package one.wabbit.mcworld.world

import kotlinx.io.files.Path
import one.wabbit.filesystem.Filesystem
import one.wabbit.filesystem.ReadableFileHandle
import one.wabbit.filesystem.readExactlyAt
import one.wabbit.filesystem.use
import one.wabbit.mcworld.WorldDataFormatException
import one.wabbit.mcworld.internal.path.pathChildOf
import one.wabbit.mcworld.internal.path.pathFileName
import one.wabbit.mcworld.internal.path.pathRelativeTo
import one.wabbit.mcworld.region.RegionBlobStore
import one.wabbit.mcworld.region.RegionCoordinate
import one.wabbit.nbt.Compression as NbtCompression
import one.wabbit.nbt.CompoundTag
import one.wabbit.nbt.NBTSerialization

class WorldDirectory(
    val root: Path,
) {
    val levelDatPath: Path
        get() = pathChildOf(root, "level.dat")

    val levelDatOldPath: Path
        get() = pathChildOf(root, "level.dat_old")

    val playerDataDirectory: Path
        get() = pathChildOf(root, "playerdata")

    val dimensionsDirectory: Path
        get() = pathChildOf(root, "dimensions")

    fun dimension(id: DimensionId): DimensionDirectory =
        DimensionDirectory(
            worldRoot = root,
            id = id,
            root = id.storagePathUnder(root),
        )

    fun discoverDimensions(): List<DimensionId> {
        val discovered = linkedSetOf(DimensionId.OVERWORLD)

        val netherRoot = DimensionId.THE_NETHER.canonicalStoragePathUnder(root)
        if (Filesystem.exists(netherRoot, followSymlinks = false) && Filesystem.stat(netherRoot, followSymlinks = false).isDirectory) {
            discovered += DimensionId.THE_NETHER
        }

        val endRoot = DimensionId.THE_END.canonicalStoragePathUnder(root)
        if (Filesystem.exists(endRoot, followSymlinks = false) && Filesystem.stat(endRoot, followSymlinks = false).isDirectory) {
            discovered += DimensionId.THE_END
        }

        val dimensionsRoot = dimensionsDirectory
        if (Filesystem.exists(dimensionsRoot, followSymlinks = false) && Filesystem.stat(dimensionsRoot, followSymlinks = false).isDirectory) {
            for (namespaceRoot in Filesystem.list(dimensionsRoot)) {
                if (!Filesystem.stat(namespaceRoot, followSymlinks = false).isDirectory) {
                    continue
                }
                val namespace = pathFileName(namespaceRoot)
                for (candidate in Filesystem.walkSequence(namespaceRoot)) {
                    if (candidate == namespaceRoot) {
                        continue
                    }
                    if (!Filesystem.stat(candidate, followSymlinks = false).isDirectory) {
                        continue
                    }
                    if (!looksLikeDimensionRoot(candidate)) {
                        continue
                    }
                    val relativePath = pathRelativeTo(namespaceRoot, candidate) ?: continue
                    if (relativePath.isEmpty()) {
                        continue
                    }
                    val dimensionId =
                        try {
                            DimensionId.canonicalize(namespace, relativePath)
                        } catch (_: IllegalArgumentException) {
                            continue
                        }
                    discovered += dimensionId
                }
            }
        }

        return discovered.toList()
    }

    fun readLevelDat(): CompoundTag? = readCompressedCompound(levelDatPath)

    fun writeLevelDat(
        tag: CompoundTag,
        createOldBackup: Boolean = true,
    ) {
        if (createOldBackup) {
            val existingBytes = readWholeFileIfPresent(levelDatPath)
            if (existingBytes != null) {
                Filesystem.atomicReplaceBytes(levelDatOldPath, existingBytes)
            }
        }
        writeCompressedCompound(levelDatPath, tag)
    }

    fun playerDataPath(playerId: String): Path = pathChildOf(playerDataDirectory, datFileName(playerId))

    fun listPlayerIds(): List<String> = listDatBasenames(playerDataDirectory)

    fun readPlayerData(playerId: String): CompoundTag? = readCompressedCompound(playerDataPath(playerId))

    fun writePlayerData(
        playerId: String,
        tag: CompoundTag,
    ) {
        writeCompressedCompound(playerDataPath(playerId), tag)
    }
}

class DimensionDirectory(
    val worldRoot: Path,
    val id: DimensionId,
    val root: Path,
) {
    val dataDirectory: Path
        get() = pathChildOf(root, "data")

    fun storageDirectory(kind: RegionDataKind): Path = pathChildOf(root, kind.directoryName)

    fun regionFilePath(
        kind: RegionDataKind,
        region: RegionCoordinate,
    ): Path = pathChildOf(storageDirectory(kind), "r.${region.x}.${region.z}.mca")

    fun regionStore(
        kind: RegionDataKind,
        region: RegionCoordinate,
    ): RegionBlobStore {
        val directory = storageDirectory(kind)
        return RegionBlobStore(
            region = region,
            path = regionFilePath(kind, region),
            externalDirectory = directory,
        )
    }

    fun chunkStore(region: RegionCoordinate): RegionBlobStore = regionStore(RegionDataKind.CHUNK, region)

    fun entityStore(region: RegionCoordinate): RegionBlobStore = regionStore(RegionDataKind.ENTITY, region)

    fun poiStore(region: RegionCoordinate): RegionBlobStore = regionStore(RegionDataKind.POI, region)

    fun listRegions(kind: RegionDataKind): List<RegionCoordinate> {
        val directory = storageDirectory(kind)
        if (!Filesystem.stat(directory, followSymlinks = false).isDirectory) {
            return emptyList()
        }
        return Filesystem
            .list(directory)
            .mapNotNull { path ->
                if (!Filesystem.stat(path, followSymlinks = false).isRegularFile) {
                    null
                } else {
                    RegionCoordinate.fromRegionFile(path)
                }
            }.sortedWith(compareBy({ it.x }, { it.z }))
    }

    fun savedDataPath(name: String): Path = pathChildOf(dataDirectory, datFileName(name))

    fun listSavedDataNames(): List<String> = listDatBasenames(dataDirectory)

    fun readSavedData(name: String): CompoundTag? = readCompressedCompound(savedDataPath(name))

    fun writeSavedData(
        name: String,
        tag: CompoundTag,
    ) {
        writeCompressedCompound(savedDataPath(name), tag)
    }
}

private fun looksLikeDimensionRoot(path: Path): Boolean =
    listOf("region", "entities", "poi", "data").any { childName ->
        val child = pathChildOf(path, childName)
        Filesystem.exists(child, followSymlinks = false) &&
            Filesystem.stat(child, followSymlinks = false).isDirectory
    }

private fun readCompressedCompound(path: Path): CompoundTag? {
    val bytes = readWholeFileIfPresent(path) ?: return null
    val tag =
        try {
            NBTSerialization.fromCompressedByteArray(NbtCompression.GZIP, bytes)
        } catch (e: IllegalArgumentException) {
            throw WorldDataFormatException("Failed to decode compressed NBT data at $path", e)
        }
    return tag as? CompoundTag
        ?: throw WorldDataFormatException("Expected a TAG_Compound in $path, got ${tag.type.name}")
}

private fun writeCompressedCompound(
    path: Path,
    tag: CompoundTag,
) {
    Filesystem.atomicReplaceBytes(
        target = path,
        bytes = tag.toCompressedByteArray(name = "", compression = NbtCompression.GZIP),
    )
}

private fun readWholeFileIfPresent(path: Path): ByteArray? {
    if (!Filesystem.exists(path)) {
        return null
    }
    return Filesystem.openReadOnly(path).use(::readAllBytes)
}

private fun readAllBytes(handle: ReadableFileHandle): ByteArray {
    val size = handle.size()
    require(size <= Int.MAX_VALUE.toLong()) { "File too large to read into memory: ${handle.path}" }
    val bytes = ByteArray(size.toInt())
    handle.readExactlyAt(0L, bytes)
    return bytes
}

private fun datFileName(name: String): String {
    require(name.isNotBlank()) { "name must not be blank" }
    require('/' !in name && '\\' !in name) { "name must not contain path separators" }
    return if (name.endsWith(".dat")) name else "$name.dat"
}

private fun listDatBasenames(directory: Path): List<String> {
    if (!Filesystem.exists(directory, followSymlinks = false) || !Filesystem.stat(directory, followSymlinks = false).isDirectory) {
        return emptyList()
    }
    return Filesystem
        .list(directory)
        .mapNotNull { path ->
            if (!Filesystem.stat(path, followSymlinks = false).isRegularFile) {
                return@mapNotNull null
            }
            val fileName = pathFileName(path)
            if (!fileName.endsWith(".dat")) {
                return@mapNotNull null
            }
            fileName.removeSuffix(".dat")
        }.sorted()
}
