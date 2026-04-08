package one.wabbit.mcworld.chunk

import one.wabbit.mcworld.compat.WorldCompatibilityProfile
import one.wabbit.mcworld.compat.WorldCompatibilityProfiles
import one.wabbit.nbt.NBTScan
import one.wabbit.nbt.nbtSelection

data class ChunkMetadata(
    val dataVersion: Int?,
    val status: String?,
    val xPos: Int?,
    val zPos: Int?,
    val sectionYValues: List<Int>,
)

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
        val selected = NBTScan.selectNamed(bytes, chunkSelection)
        val level = selected.compound("Level")
        val dataVersion = selected.intLike("DataVersion")?.toInt()
        compatibility.validateDataVersion(dataVersion, "Chunk")
        val rootSections =
            selected
                .compounds("sections")
                .mapNotNull { section -> section.intLike("Y")?.toInt() }
        val levelSections =
            buildList {
                if (level != null) {
                    addAll(level.compounds("sections").mapNotNull { section -> section.intLike("Y")?.toInt() })
                    addAll(level.compounds("Sections").mapNotNull { section -> section.intLike("Y")?.toInt() })
                }
            }
        return ChunkMetadata(
            dataVersion = dataVersion,
            status = selected.string("Status") ?: level?.string("Status"),
            xPos = selected.intLike("xPos")?.toInt() ?: level?.intLike("xPos")?.toInt(),
            zPos = selected.intLike("zPos")?.toInt() ?: level?.intLike("zPos")?.toInt(),
            sectionYValues = rootSections.ifEmpty { levelSections },
        )
    }
}
