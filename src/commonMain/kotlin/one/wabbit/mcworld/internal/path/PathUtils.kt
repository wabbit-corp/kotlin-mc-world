package one.wabbit.mcworld.internal.path

import kotlinx.io.files.Path

internal fun pathFileName(path: Path): String {
    val normalized = normalizePath(path.toString())
    if (normalized.isEmpty() || normalized == "/") {
        return normalized
    }
    val separatorIndex = normalized.lastIndexOf('/')
    return normalized.substring(separatorIndex + 1)
}

internal fun pathParentOf(path: Path): Path? {
    val normalized = normalizePath(path.toString())
    if (normalized.isEmpty()) {
        return null
    }
    val separatorIndex = normalized.lastIndexOf('/')
    if (separatorIndex < 0) {
        return null
    }
    if (separatorIndex == 0) {
        return if (normalized.length == 1) null else Path("/")
    }
    return Path(normalized.substring(0, separatorIndex))
}

internal fun pathChildOf(
    parent: Path,
    child: String,
): Path {
    require(child.isNotEmpty()) { "child must not be empty" }
    require('/' !in child && '\\' !in child) { "child must be a single path segment" }
    require(child != "." && child != "..") { "child must not be '.' or '..'" }
    val base = normalizePath(parent.toString())
    return if (base.isEmpty() || base.endsWith('/') || base.endsWith('\\')) {
        Path(base + child)
    } else {
        Path("$base/$child")
    }
}

internal fun pathResolveRelative(
    base: Path,
    relativePath: String,
): Path {
    require(relativePath.isNotEmpty()) { "relativePath must not be empty" }
    require(!relativePath.startsWith('/')) { "relativePath must not start with '/'" }
    val segments = splitRelativePathSegments(relativePath)
    return segments.fold(base) { current, segment -> pathChildOf(current, segment) }
}

internal fun pathRelativeTo(
    base: Path,
    path: Path,
): String? {
    val normalizedBase = normalizePathComponents(base.toString())
    val normalizedPath = normalizePathComponents(path.toString())
    if (normalizedBase != normalizedPath && normalizedBase.segments.isEmpty() && normalizedBase.prefix == normalizedPath.prefix) {
        return normalizedPath.segments.joinToString("/")
    }
    if (normalizedPath == normalizedBase) {
        return ""
    }
    if (normalizedBase.prefix != normalizedPath.prefix) {
        return null
    }
    if (normalizedPath.segments.size < normalizedBase.segments.size) {
        return null
    }
    if (normalizedPath.segments.subList(0, normalizedBase.segments.size) != normalizedBase.segments) {
        return null
    }
    return normalizedPath.segments.drop(normalizedBase.segments.size).joinToString("/")
}

private fun normalizePath(path: String): String = normalizePathComponents(path).toPathString()

private fun splitRelativePathSegments(relativePath: String): List<String> =
    normalizeRelativeSegments(relativePath.replace('\\', '/').split('/'))

private fun normalizeRelativeSegments(rawSegments: List<String>): List<String> {
    val normalized = ArrayList<String>(rawSegments.size)
    for (segment in rawSegments) {
        when (segment) {
            "", "." -> {}
            ".." -> {
                require(normalized.isNotEmpty()) { "relative path must not escape its base" }
                normalized.removeAt(normalized.lastIndex)
            }

            else -> normalized += segment
        }
    }
    return normalized
}

private fun normalizePathComponents(path: String): NormalizedPath {
    val raw = path.replace('\\', '/')
    if (raw == "/") {
        return NormalizedPath(prefix = "/", segments = emptyList())
    }

    val prefix =
        when {
            raw.startsWith('/') -> "/"
            raw.length >= 2 && raw[1] == ':' -> raw.substring(0, 2)
            else -> ""
        }
    val body =
        when {
            prefix == "/" -> raw.removePrefix("/")
            prefix.isNotEmpty() -> raw.removePrefix(prefix).removePrefix("/")
            else -> raw
        }

    val normalized = ArrayList<String>()
    for (segment in body.split('/')) {
        when (segment) {
            "", "." -> {}
            ".." -> {
                if (normalized.isNotEmpty() && normalized.last() != "..") {
                    normalized.removeAt(normalized.lastIndex)
                } else if (prefix.isEmpty()) {
                    normalized += ".."
                }
            }

            else -> normalized += segment
        }
    }

    return NormalizedPath(prefix = prefix, segments = normalized)
}

private data class NormalizedPath(
    val prefix: String,
    val segments: List<String>,
) {
    fun toPathString(): String =
        when {
            prefix == "/" && segments.isEmpty() -> "/"
            prefix == "/" -> "/" + segments.joinToString("/")
            prefix.isNotEmpty() && segments.isEmpty() -> prefix
            prefix.isNotEmpty() -> "$prefix/${segments.joinToString("/")}"
            else -> segments.joinToString("/")
        }
}
