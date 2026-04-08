package one.wabbit.mcworld.internal.path

import kotlinx.io.files.Path

internal fun pathFileName(path: Path): String {
    val normalized = normalizePathComponents(path.toString())
    if (normalized.segments.isEmpty()) {
        return normalized.toPathString()
    }
    return normalized.segments.last()
}

internal fun pathParentOf(path: Path): Path? {
    val normalized = normalizePathComponents(path.toString())
    if (normalized.segments.isEmpty()) {
        return null
    }
    val parentSegments = normalized.segments.dropLast(1)
    if (parentSegments.isEmpty()) {
        return normalized.rootPath()?.let(::Path)
    }
    return Path(normalized.copy(segments = parentSegments).toPathString())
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
    if (normalizedBase != normalizedPath && normalizedBase.segments.isEmpty() && normalizedBase.root == normalizedPath.root && normalizedBase.absolute == normalizedPath.absolute) {
        return normalizedPath.segments.joinToString("/")
    }
    if (normalizedPath == normalizedBase) {
        return ""
    }
    if (normalizedBase.root != normalizedPath.root || normalizedBase.absolute != normalizedPath.absolute) {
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
    val (root, body, absolute) = splitRoot(raw)

    val normalized = ArrayList<String>()
    for (segment in body.split('/')) {
        when (segment) {
            "", "." -> {}
            ".." -> {
                if (normalized.isNotEmpty() && normalized.last() != "..") {
                    normalized.removeAt(normalized.lastIndex)
                } else if (!absolute) {
                    normalized += ".."
                }
            }

            else -> normalized += segment
        }
    }

    return NormalizedPath(root = root, segments = normalized, absolute = absolute)
}

private data class NormalizedPath(
    val root: String,
    val segments: List<String>,
    val absolute: Boolean,
) {
    fun rootPath(): String? =
        when {
            root.isEmpty() -> null
            root == "/" -> "/"
            root.startsWith("//") -> root
            absolute && root.length == 2 && root[1] == ':' -> "$root/"
            else -> root
        }

    fun toPathString(): String =
        when {
            root == "/" && segments.isEmpty() -> "/"
            root == "/" -> "/" + segments.joinToString("/")
            root.startsWith("//") && segments.isEmpty() -> root
            root.startsWith("//") -> "$root/${segments.joinToString("/")}"
            absolute && root.length == 2 && root[1] == ':' && segments.isEmpty() -> "$root/"
            absolute && root.length == 2 && root[1] == ':' -> "$root/${segments.joinToString("/")}"
            root.isNotEmpty() && segments.isEmpty() -> root
            root.isNotEmpty() -> "$root${segments.joinToString("/", prefix = if (absolute) "/" else "")}"
            else -> segments.joinToString("/")
        }
}

private fun splitRoot(raw: String): Triple<String, String, Boolean> {
    if (raw == "/") {
        return Triple("/", "", true)
    }
    if (raw.startsWith("//")) {
        val trimmed = raw.drop(2)
        val slashAfterServer = trimmed.indexOf('/')
        if (slashAfterServer >= 0) {
            val server = trimmed.substring(0, slashAfterServer)
            val afterServer = trimmed.substring(slashAfterServer + 1)
            val slashAfterShare = afterServer.indexOf('/')
            return if (slashAfterShare >= 0) {
                val share = afterServer.substring(0, slashAfterShare)
                Triple("//$server/$share", afterServer.substring(slashAfterShare + 1), true)
            } else {
                Triple("//$server/$afterServer", "", true)
            }
        }
        return Triple(raw, "", true)
    }
    if (raw.length >= 3 && raw[1] == ':' && raw[2] == '/') {
        return Triple(raw.substring(0, 2), raw.substring(3), true)
    }
    // kotlinx.io.files.Path on JVM is backed by java.io.File, which rewrites `C:/` to `C:`.
    // Treat bare drive prefixes as absolute roots so parent/relative logic stays correct.
    if (raw.length == 2 && raw[1] == ':') {
        return Triple(raw, "", true)
    }
    if (raw.length >= 2 && raw[1] == ':') {
        return Triple(raw.substring(0, 2), raw.substring(2).removePrefix("/"), false)
    }
    if (raw.startsWith('/')) {
        return Triple("/", raw.removePrefix("/"), true)
    }
    return Triple("", raw, false)
}
