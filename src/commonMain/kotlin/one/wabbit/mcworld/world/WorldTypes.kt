package one.wabbit.mcworld.world

import kotlinx.io.files.Path
import one.wabbit.filesystem.Filesystem
import one.wabbit.mcworld.internal.path.pathChildOf
import one.wabbit.mcworld.internal.path.pathResolveRelative

enum class RegionDataKind(
    val directoryName: String,
) {
    CHUNK("region"),
    ENTITY("entities"),
    POI("poi"),
    ;
}

data class DimensionId(
    val namespace: String,
    val path: String,
) {
    init {
        require(namespace.isNotBlank()) { "namespace must not be blank" }
        require(path.isNotBlank()) { "path must not be blank" }
        require(':' !in namespace) { "namespace must not contain ':'" }
        require(':' !in path) { "path must not contain ':'" }
        require('\\' !in namespace) { "namespace must not contain '\\\\'" }
        require('\\' !in path) { "path must not contain '\\\\'" }
        require('/' !in namespace) { "namespace must not contain '/'" }
        require(!path.startsWith('/')) { "path must not start with '/'" }
        require(!path.endsWith('/')) { "path must not end with '/'" }
        require(namespace != "." && namespace != "..") { "namespace must not be '.' or '..'" }
        require(!namespace.startsWith('.')) { "namespace must not start with '.'" }
        path.split('/').forEach { segment ->
            require(segment.isNotEmpty()) { "path must not contain empty segments" }
            require(segment != "." && segment != "..") { "path must not contain '.' or '..' segments" }
            require(!segment.startsWith('.')) { "path segments must not start with '.'" }
        }
    }

    val key: String
        get() = "$namespace:$path"

    fun storagePathUnder(worldRoot: Path): Path = storageCandidatesUnder(worldRoot).firstOrNull(::pathExists) ?: canonicalStoragePathUnder(worldRoot)

    internal fun canonicalStoragePathUnder(worldRoot: Path): Path =
        when (this) {
            OVERWORLD -> worldRoot
            THE_NETHER -> pathChildOf(worldRoot, "DIM-1")
            THE_END -> pathChildOf(worldRoot, "DIM1")
            else -> namespacedStoragePathUnder(worldRoot)
        }

    internal fun namespacedStoragePathUnder(worldRoot: Path): Path =
        pathResolveRelative(pathChildOf(pathChildOf(worldRoot, "dimensions"), namespace), path)

    internal fun storageCandidatesUnder(worldRoot: Path): List<Path> =
        when (this) {
            OVERWORLD -> listOf(worldRoot, namespacedStoragePathUnder(worldRoot))
            THE_NETHER -> listOf(canonicalStoragePathUnder(worldRoot), namespacedStoragePathUnder(worldRoot))
            THE_END -> listOf(canonicalStoragePathUnder(worldRoot), namespacedStoragePathUnder(worldRoot))
            else -> listOf(namespacedStoragePathUnder(worldRoot))
        }

    override fun toString(): String = key

    companion object {
        val OVERWORLD = DimensionId("minecraft", "overworld")
        val THE_NETHER = DimensionId("minecraft", "the_nether")
        val THE_END = DimensionId("minecraft", "the_end")

        fun parse(value: String): DimensionId {
            val separatorIndex = value.indexOf(':')
            require(separatorIndex > 0 && separatorIndex < value.lastIndex) {
                "Dimension id must be formatted as namespace:path"
            }
            return DimensionId(
                namespace = value.substring(0, separatorIndex),
                path = value.substring(separatorIndex + 1),
            )
        }

        internal fun canonicalize(namespace: String, path: String): DimensionId =
            when {
                namespace == OVERWORLD.namespace && path == OVERWORLD.path -> OVERWORLD
                namespace == THE_NETHER.namespace && path == THE_NETHER.path -> THE_NETHER
                namespace == THE_END.namespace && path == THE_END.path -> THE_END
                else -> DimensionId(namespace, path)
            }
    }
}

private fun pathExists(path: Path): Boolean = Filesystem.stat(path, followSymlinks = false).exists
