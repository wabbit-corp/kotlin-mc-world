package one.wabbit.mcworld.chunk

import one.wabbit.mcworld.McWorldFormatException
import one.wabbit.mcworld.compat.WorldCompatibilityProfile
import one.wabbit.mcworld.compat.WorldCompatibilityProfiles
import one.wabbit.nbt.NBTScan
import one.wabbit.nbt.NbtSelectedCompound
import one.wabbit.nbt.NbtScanException
import one.wabbit.nbt.nbtSelection

data class ChunkMetadata(
    val dataVersion: Int?,
    val status: String?,
    val xPos: Int?,
    val zPos: Int?,
    val sectionYValues: List<Int>,
)

class ChunkMetadataScanException(
    message: String,
    cause: Throwable? = null,
) : McWorldFormatException(message, cause)

object ChunkMetadataScanner {
    private val chunkSelection =
        nbtSelection {
            intLike("DataVersion")
            string("Status")
            intLike("xPos")
            intLike("zPos")
            listOfCompounds("sections") {
                intLike("Y")
            }
            listOfCompounds("Sections") {
                intLike("Y")
            }
            compound("Level") {
                string("Status")
                intLike("xPos")
                intLike("zPos")
                listOfCompounds("sections") {
                    intLike("Y")
                }
                listOfCompounds("Sections") {
                    intLike("Y")
                }
            }
        }

    fun scanNamedChunkNbt(
        bytes: ByteArray,
        compatibility: WorldCompatibilityProfile = WorldCompatibilityProfiles.OpaquePassThrough,
    ): ChunkMetadata {
        val selected =
            try {
                NBTScan.selectNamed(bytes, chunkSelection)
            } catch (e: NbtScanException) {
                throw ChunkMetadataScanException("Failed to scan named chunk NBT", e)
            } catch (e: IllegalArgumentException) {
                throw ChunkMetadataScanException("Failed to scan named chunk NBT", e)
            }
        val level = selected.compound("Level")
        val dataVersion = selected.intLike("DataVersion").toExactIntOrNull("DataVersion")
        compatibility.validateDataVersion(dataVersion, "Chunk")
        val content = level ?: selected
        val sectionYValues =
            if (level != null) {
                levelSectionYValues(level)
            } else {
                rootSectionYValues(selected)
            }
        return ChunkMetadata(
            dataVersion = dataVersion,
            status = content.string("Status"),
            xPos = content.intLike("xPos").toExactIntOrNull(if (level != null) "Level.xPos" else "xPos"),
            zPos = content.intLike("zPos").toExactIntOrNull(if (level != null) "Level.zPos" else "zPos"),
            sectionYValues = sectionYValues,
        )
    }
}

private fun rootSectionYValues(selected: NbtSelectedCompound): List<Int> {
    val modern = selected.compounds("sections")
    if (modern.isNotEmpty()) {
        return modern.mapNotNull { section -> section.intLike("Y").toExactIntOrNull("sections[].Y") }
    }
    return selected.compounds("Sections").mapNotNull { section -> section.intLike("Y").toExactIntOrNull("Sections[].Y") }
}

private fun levelSectionYValues(level: NbtSelectedCompound): List<Int> {
    val modern = level.compounds("sections")
    if (modern.isNotEmpty()) {
        return modern.mapNotNull { section -> section.intLike("Y").toExactIntOrNull("Level.sections[].Y") }
    }
    return level.compounds("Sections").mapNotNull { section -> section.intLike("Y").toExactIntOrNull("Level.Sections[].Y") }
}

private fun Long?.toExactIntOrNull(fieldName: String): Int? {
    if (this == null) {
        return null
    }
    if (this !in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) {
        throw ChunkMetadataScanException("$fieldName value $this is outside Int range")
    }
    return toInt()
}
