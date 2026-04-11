package one.wabbit.mcworld.chunk

import one.wabbit.mcworld.McWorldFormatException
import one.wabbit.nbt.CompoundTag
import one.wabbit.nbt.Tag
import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.stringTagOf

class ChunkDecodeException(
    message: String,
    cause: Throwable? = null,
) : McWorldFormatException(message, cause)

enum class ChunkNbtLayout {
    ROOT,
    LEVEL_WRAPPED,
}

data class ChunkFieldLayout(
    val sectionsKey: String = "sections",
    val blockEntitiesKey: String = "block_entities",
    val entitiesKey: String = "entities",
    val structuresKey: String = "structures",
)

data class ChunkDataEnvelope(
    val chunkCoordinate: ChunkCoordinate,
    val dataVersion: Int?,
    val status: String?,
    val minSectionY: Int?,
    val lastUpdateTime: Long?,
    val inhabitedTime: Long?,
    val lightCorrect: Boolean,
    val sections: List<ChunkSection>,
    val heightmaps: Map<String, LongArray>,
    val blockEntities: List<CompoundTag>,
    val entities: List<CompoundTag>,
    val structures: CompoundTag?,
    val blendingData: Tag?,
    val belowZeroRetrogen: Tag?,
    val upgradeData: Tag?,
    val preservedUnknownTopLevelFields: Map<String, Tag>,
    val preservedUnknownHeightmapFields: Map<String, Tag> = emptyMap(),
    val nbtLayout: ChunkNbtLayout = ChunkNbtLayout.ROOT,
    val preservedUnknownLevelFields: Map<String, Tag> = emptyMap(),
    val fieldLayout: ChunkFieldLayout = ChunkFieldLayout(),
) {
    fun section(y: Int): ChunkSection? = sections.firstOrNull { it.y == y }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ChunkDataEnvelope) return false

        return chunkCoordinate == other.chunkCoordinate &&
            dataVersion == other.dataVersion &&
            status == other.status &&
            minSectionY == other.minSectionY &&
            lastUpdateTime == other.lastUpdateTime &&
            inhabitedTime == other.inhabitedTime &&
            lightCorrect == other.lightCorrect &&
            sections == other.sections &&
            heightmaps.contentEquals(other.heightmaps) &&
            blockEntities == other.blockEntities &&
            entities == other.entities &&
            structures == other.structures &&
            blendingData == other.blendingData &&
            belowZeroRetrogen == other.belowZeroRetrogen &&
            upgradeData == other.upgradeData &&
            preservedUnknownTopLevelFields == other.preservedUnknownTopLevelFields &&
            preservedUnknownHeightmapFields == other.preservedUnknownHeightmapFields &&
            nbtLayout == other.nbtLayout &&
            preservedUnknownLevelFields == other.preservedUnknownLevelFields &&
            fieldLayout == other.fieldLayout
    }

    override fun hashCode(): Int {
        var result = chunkCoordinate.hashCode()
        result = 31 * result + dataVersion.hashCode()
        result = 31 * result + status.hashCode()
        result = 31 * result + minSectionY.hashCode()
        result = 31 * result + lastUpdateTime.hashCode()
        result = 31 * result + inhabitedTime.hashCode()
        result = 31 * result + lightCorrect.hashCode()
        result = 31 * result + sections.hashCode()
        result = 31 * result + heightmaps.contentHashCode()
        result = 31 * result + blockEntities.hashCode()
        result = 31 * result + entities.hashCode()
        result = 31 * result + structures.hashCode()
        result = 31 * result + blendingData.hashCode()
        result = 31 * result + belowZeroRetrogen.hashCode()
        result = 31 * result + upgradeData.hashCode()
        result = 31 * result + preservedUnknownTopLevelFields.hashCode()
        result = 31 * result + preservedUnknownHeightmapFields.hashCode()
        result = 31 * result + nbtLayout.hashCode()
        result = 31 * result + preservedUnknownLevelFields.hashCode()
        result = 31 * result + fieldLayout.hashCode()
        return result
    }

    fun toMutable(): MutableChunkDataEnvelope =
        MutableChunkDataEnvelope(
            chunkCoordinate = chunkCoordinate,
            dataVersion = dataVersion,
            status = status,
            minSectionY = minSectionY,
            lastUpdateTime = lastUpdateTime,
            inhabitedTime = inhabitedTime,
            lightCorrect = lightCorrect,
            sections = sections.map { it.toMutable() }.toMutableList(),
            heightmaps = heightmaps.mapValuesTo(linkedMapOf()) { (_, value) -> value.copyOf() },
            blockEntities = blockEntities.toMutableList(),
            entities = entities.toMutableList(),
            structures = structures,
            blendingData = blendingData,
            belowZeroRetrogen = belowZeroRetrogen,
            upgradeData = upgradeData,
            preservedUnknownTopLevelFields = preservedUnknownTopLevelFields.toMap(),
            preservedUnknownHeightmapFields = preservedUnknownHeightmapFields.toMap(),
            nbtLayout = nbtLayout,
            preservedUnknownLevelFields = preservedUnknownLevelFields.toMap(),
            fieldLayout = fieldLayout,
        )
}

data class ChunkCoordinate(
    val x: Int,
    val z: Int,
)

data class ChunkSection(
    val y: Int,
    val blockStates: PaletteContainer<BlockStateRef>?,
    val biomes: PaletteContainer<BiomeRef>?,
    val blockLight: ByteArray?,
    val skyLight: ByteArray?,
    val preservedUnknownFields: Map<String, Tag>,
    val rawYTag: Tag? = null,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ChunkSection) return false

        return y == other.y &&
            blockStates == other.blockStates &&
            biomes == other.biomes &&
            nullableByteArrayContentEquals(blockLight, other.blockLight) &&
            nullableByteArrayContentEquals(skyLight, other.skyLight) &&
            preservedUnknownFields == other.preservedUnknownFields &&
            rawYTag == other.rawYTag
    }

    override fun hashCode(): Int {
        var result = y
        result = 31 * result + blockStates.hashCode()
        result = 31 * result + biomes.hashCode()
        result = 31 * result + nullableByteArrayContentHashCode(blockLight)
        result = 31 * result + nullableByteArrayContentHashCode(skyLight)
        result = 31 * result + preservedUnknownFields.hashCode()
        result = 31 * result + rawYTag.hashCode()
        return result
    }

    fun toMutable(): MutableChunkSection =
        MutableChunkSection(
            y = y,
            blockStates = blockStates?.toMutable(minimumBitsPerEntry = ChunkSectionLayout.MIN_BLOCK_STATE_BITS),
            biomes = biomes?.toMutable(minimumBitsPerEntry = ChunkSectionLayout.MIN_BIOME_BITS),
            blockLight = blockLight?.copyOf(),
            skyLight = skyLight?.copyOf(),
            preservedUnknownFields = preservedUnknownFields.toMap(),
            rawYTag = rawYTag,
        )

    fun blockStateAt(
        x: Int,
        y: Int,
        z: Int,
    ): BlockStateRef? {
        require(x in 0..15) { "Block x must be in [0, 15], got $x" }
        require(y in 0..15) { "Block y must be in [0, 15], got $y" }
        require(z in 0..15) { "Block z must be in [0, 15], got $z" }
        return blockStates?.get((y shl 8) or (z shl 4) or x)
    }

    fun biomeAtCell(
        x: Int,
        y: Int,
        z: Int,
    ): BiomeRef? {
        require(x in 0..3) { "Biome x must be in [0, 3], got $x" }
        require(y in 0..3) { "Biome y must be in [0, 3], got $y" }
        require(z in 0..3) { "Biome z must be in [0, 3], got $z" }
        return biomes?.get((y shl 4) or (z shl 2) or x)
    }

    fun biomeAtBlock(
        x: Int,
        y: Int,
        z: Int,
    ): BiomeRef? {
        require(x in 0..15) { "Biome block x must be in [0, 15], got $x" }
        require(y in 0..15) { "Biome block y must be in [0, 15], got $y" }
        require(z in 0..15) { "Biome block z must be in [0, 15], got $z" }
        return biomeAtCell(x ushr 2, y ushr 2, z ushr 2)
    }
}

data class BlockStateRef(
    val name: String,
    val properties: Map<String, String>,
    val preservedUnknownFields: Map<String, Tag>,
    val rawTag: Tag,
)

data class BiomeRef(
    val id: String,
    val rawTag: Tag,
)

data class PaletteContainer<T>(
    val palette: List<T>,
    val storage: PackedIndexStorage?,
    val logicalSize: Int,
    val preservedUnknownFields: Map<String, Tag>,
    val rawPaletteTags: List<Tag>,
) {
    init {
        require(palette.isNotEmpty()) { "PaletteContainer palette must not be empty" }
        require(logicalSize > 0) { "PaletteContainer logicalSize must be positive" }
        require(rawPaletteTags.isEmpty() || rawPaletteTags.size == palette.size) {
            "PaletteContainer rawPaletteTags must be empty or match palette size ${palette.size}, got ${rawPaletteTags.size}"
        }
        if (storage == null) {
            require(palette.size == 1) {
                "PaletteContainer without packed storage must have exactly one palette entry, got ${palette.size}"
            }
        } else {
            require(storage.size == logicalSize) {
                "PaletteContainer storage size ${storage.size} must equal logical size $logicalSize"
            }
            for (index in 0 until logicalSize) {
                val paletteIndex = storage.get(index)
                require(paletteIndex in palette.indices) {
                    "PaletteContainer storage index $paletteIndex at logical index $index is outside palette size ${palette.size}"
                }
            }
        }
    }

    operator fun get(index: Int): T {
        require(index in 0 until logicalSize) { "Palette index must be in [0, ${logicalSize - 1}], got $index" }
        val paletteIndex = storage?.get(index) ?: 0
        require(paletteIndex in palette.indices) {
            "Decoded palette index $paletteIndex is outside palette size ${palette.size}"
        }
        return palette[paletteIndex]
    }

    fun paletteIndexAt(index: Int): Int {
        require(index in 0 until logicalSize) { "Palette index must be in [0, ${logicalSize - 1}], got $index" }
        return storage?.get(index) ?: 0
    }
}

data class PackedIndexStorage(
    val size: Int,
    val bitsPerEntry: Int,
    val data: LongArray,
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PackedIndexStorage) return false

        return size == other.size &&
            bitsPerEntry == other.bitsPerEntry &&
            data.contentEquals(other.data)
    }

    override fun hashCode(): Int {
        var result = size
        result = 31 * result + bitsPerEntry
        result = 31 * result + data.contentHashCode()
        return result
    }

    init {
        require(size > 0) { "PackedIndexStorage size must be positive" }
        require(bitsPerEntry in 1..32) { "PackedIndexStorage bitsPerEntry must be in [1, 32], got $bitsPerEntry" }
        val expectedLongCount = packedLongCount(size, bitsPerEntry)
        require(data.size == expectedLongCount) {
            "PackedIndexStorage data must contain exactly $expectedLongCount longs for size=$size bitsPerEntry=$bitsPerEntry, got ${data.size}"
        }
    }

    operator fun get(index: Int): Int {
        require(index in 0 until size) { "Packed index must be in [0, ${size - 1}], got $index" }
        val bitIndex = index * bitsPerEntry
        val longIndex = bitIndex ushr 6
        val bitOffset = bitIndex and 63
        val mask = if (bitsPerEntry == 64) ULong.MAX_VALUE else ((1uL shl bitsPerEntry) - 1uL)
        var value = data[longIndex].toULong() shr bitOffset
        if (bitOffset + bitsPerEntry > 64) {
            value = value or (data[longIndex + 1].toULong() shl (64 - bitOffset))
        }
        return (value and mask).toInt()
    }

    companion object {
        fun fromPackedLongArray(
            size: Int,
            data: LongArray,
        ): PackedIndexStorage {
            require(size > 0) { "size must be positive" }
            require(data.isNotEmpty()) { "Packed palette data must not be empty" }
            val totalBits = data.size * Long.SIZE_BITS
            require(totalBits % size == 0) {
                "Packed palette data of $totalBits bits does not divide evenly across logical size $size"
            }
            val bitsPerEntry = totalBits / size
            return PackedIndexStorage(size = size, bitsPerEntry = bitsPerEntry, data = data.copyOf())
        }
    }
}

object ChunkSectionLayout {
    const val BLOCKS_PER_SECTION: Int = 16 * 16 * 16
    const val BIOMES_PER_SECTION: Int = 4 * 4 * 4
    const val MIN_BLOCK_STATE_BITS: Int = 4
    const val MIN_BIOME_BITS: Int = 1
}

class MutableChunkDataEnvelope(
    var chunkCoordinate: ChunkCoordinate,
    var dataVersion: Int?,
    var status: String?,
    var minSectionY: Int?,
    var lastUpdateTime: Long?,
    var inhabitedTime: Long?,
    var lightCorrect: Boolean,
    val sections: MutableList<MutableChunkSection>,
    val heightmaps: MutableMap<String, LongArray>,
    val blockEntities: MutableList<CompoundTag>,
    val entities: MutableList<CompoundTag>,
    var structures: CompoundTag?,
    var blendingData: Tag?,
    var belowZeroRetrogen: Tag?,
    var upgradeData: Tag?,
    val preservedUnknownTopLevelFields: Map<String, Tag>,
    val preservedUnknownHeightmapFields: Map<String, Tag> = emptyMap(),
    var nbtLayout: ChunkNbtLayout = ChunkNbtLayout.ROOT,
    val preservedUnknownLevelFields: Map<String, Tag> = emptyMap(),
    var fieldLayout: ChunkFieldLayout = ChunkFieldLayout(),
) {
    fun section(y: Int): MutableChunkSection? = sections.firstOrNull { it.y == y }

    fun getOrCreateSection(y: Int): MutableChunkSection {
        val existing = section(y)
        if (existing != null) {
            return existing
        }
        return MutableChunkSection(y = y).also { sections += it }
    }

    fun toImmutable(): ChunkDataEnvelope =
        ChunkDataEnvelope(
            chunkCoordinate = chunkCoordinate,
            dataVersion = dataVersion,
            status = status,
            minSectionY = minSectionY,
            lastUpdateTime = lastUpdateTime,
            inhabitedTime = inhabitedTime,
            lightCorrect = lightCorrect,
            sections = sections.map { it.toImmutable() }.sortedBy { it.y },
            heightmaps = heightmaps.mapValuesTo(linkedMapOf()) { (_, value) -> value.copyOf() },
            blockEntities = blockEntities.toList(),
            entities = entities.toList(),
            structures = structures,
            blendingData = blendingData,
            belowZeroRetrogen = belowZeroRetrogen,
            upgradeData = upgradeData,
            preservedUnknownTopLevelFields = preservedUnknownTopLevelFields,
            preservedUnknownHeightmapFields = preservedUnknownHeightmapFields,
            nbtLayout = nbtLayout,
            preservedUnknownLevelFields = preservedUnknownLevelFields,
            fieldLayout = fieldLayout,
        )
}

data class MutableChunkSection(
    var y: Int,
    var blockStates: MutablePaletteContainer<BlockStateRef>? = null,
    var biomes: MutablePaletteContainer<BiomeRef>? = null,
    var blockLight: ByteArray? = null,
    var skyLight: ByteArray? = null,
    val preservedUnknownFields: Map<String, Tag> = emptyMap(),
    var rawYTag: Tag? = null,
) {
    fun blockStateAt(
        x: Int,
        y: Int,
        z: Int,
    ): BlockStateRef? {
        require(x in 0..15) { "Block x must be in [0, 15], got $x" }
        require(y in 0..15) { "Block y must be in [0, 15], got $y" }
        require(z in 0..15) { "Block z must be in [0, 15], got $z" }
        return blockStates?.get((y shl 8) or (z shl 4) or x)
    }

    fun setBlockStateAt(
        x: Int,
        y: Int,
        z: Int,
        value: BlockStateRef,
    ) {
        require(x in 0..15) { "Block x must be in [0, 15], got $x" }
        require(y in 0..15) { "Block y must be in [0, 15], got $y" }
        require(z in 0..15) { "Block z must be in [0, 15], got $z" }
        val container =
            blockStates
                ?: initializeBlockStates()
        container[(y shl 8) or (z shl 4) or x] = value
    }

    fun biomeAtBlock(
        x: Int,
        y: Int,
        z: Int,
    ): BiomeRef? {
        require(x in 0..15) { "Biome block x must be in [0, 15], got $x" }
        require(y in 0..15) { "Biome block y must be in [0, 15], got $y" }
        require(z in 0..15) { "Biome block z must be in [0, 15], got $z" }
        return biomes?.get(((y ushr 2) shl 4) or ((z ushr 2) shl 2) or (x ushr 2))
    }

    fun setBiomeAtBlock(
        x: Int,
        y: Int,
        z: Int,
        value: BiomeRef,
    ) {
        require(x in 0..15) { "Biome block x must be in [0, 15], got $x" }
        require(y in 0..15) { "Biome block y must be in [0, 15], got $y" }
        require(z in 0..15) { "Biome block z must be in [0, 15], got $z" }
        val container =
            biomes
                ?: throw IllegalStateException(
                    "Biome storage is absent for section $this. Initialize biomes first or call setBiomeAtBlock with a default biome.",
                )
        container[((y ushr 2) shl 4) or ((z ushr 2) shl 2) or (x ushr 2)] = value
    }

    fun setBiomeAtBlock(
        x: Int,
        y: Int,
        z: Int,
        value: BiomeRef,
        defaultBiome: BiomeRef,
    ) {
        if (biomes == null) {
            initializeBiomes(defaultBiome)
        }
        setBiomeAtBlock(x, y, z, value)
    }

    fun initializeBlockStates(defaultValue: BlockStateRef = DEFAULT_AIR_BLOCK_STATE): MutablePaletteContainer<BlockStateRef> =
        blockStates
            ?: MutablePaletteContainer.uniform(
                value = defaultValue,
                logicalSize = ChunkSectionLayout.BLOCKS_PER_SECTION,
                minimumBitsPerEntry = ChunkSectionLayout.MIN_BLOCK_STATE_BITS,
            ).also { blockStates = it }

    fun initializeBiomes(defaultValue: BiomeRef): MutablePaletteContainer<BiomeRef> =
        biomes
            ?: MutablePaletteContainer.uniform(
                value = defaultValue,
                logicalSize = ChunkSectionLayout.BIOMES_PER_SECTION,
                minimumBitsPerEntry = ChunkSectionLayout.MIN_BIOME_BITS,
            ).also { biomes = it }

    fun toImmutable(): ChunkSection =
        ChunkSection(
            y = y,
            blockStates = blockStates?.freeze(),
            biomes = biomes?.freeze(),
            blockLight = blockLight?.copyOf(),
            skyLight = skyLight?.copyOf(),
            preservedUnknownFields = preservedUnknownFields,
            rawYTag = rawYTag,
        )
}

private val DEFAULT_AIR_BLOCK_STATE =
    BlockStateRef(
        name = "minecraft:air",
        properties = emptyMap(),
        preservedUnknownFields = emptyMap(),
        rawTag = compoundTagOf("Name" to stringTagOf("minecraft:air")),
    )

class MutablePaletteContainer<T> private constructor(
    private val original: PaletteContainer<T>?,
    private val uniformLogicalSize: Int?,
    val minimumBitsPerEntry: Int,
) {
    init {
        require(minimumBitsPerEntry in 1..32) {
            "MutablePaletteContainer minimumBitsPerEntry must be in [1, 32], got $minimumBitsPerEntry"
        }
        require((original == null) != (uniformLogicalSize == null)) {
            "MutablePaletteContainer must have exactly one logical source"
        }
        if (uniformLogicalSize != null) {
            require(uniformLogicalSize > 0) { "MutablePaletteContainer uniformLogicalSize must be positive" }
        }
    }

    private var mutablePalette: MutableList<T>? = null
    private var mutableIndices: IntArray? = null
    private var dirty: Boolean = false

    val logicalSize: Int
        get() = original?.logicalSize ?: uniformLogicalSize ?: error("MutablePaletteContainer has no logical size")

    operator fun get(index: Int): T {
        require(index in 0 until logicalSize) { "Palette index must be in [0, ${logicalSize - 1}], got $index" }
        val palette = mutablePalette
        val indices = mutableIndices
        if (palette != null && indices != null) {
            return palette[indices[index]]
        }
        val source = original ?: error("MutablePaletteContainer has no source palette")
        return source[index]
    }

    operator fun set(
        index: Int,
        value: T,
    ) {
        require(index in 0 until logicalSize) { "Palette index must be in [0, ${logicalSize - 1}], got $index" }
        materialize()
        val palette = mutablePalette ?: error("mutable palette missing after materialize")
        val indices = mutableIndices ?: error("mutable indices missing after materialize")
        val currentIndex = indices[index]
        val paletteIndex = palette.indexOf(value).takeIf { it >= 0 } ?: palette.size.also { palette += value }
        if (currentIndex == paletteIndex) {
            return
        }
        indices[index] = paletteIndex
        dirty = true
    }

    fun freeze(): PaletteContainer<T> {
        val source = original
        val palette = mutablePalette
        val indices = mutableIndices
        if (palette == null || indices == null) {
            return source
                ?: error("Cannot freeze a mutable palette container that has neither source nor materialized state")
        }
        if (!dirty && source != null) {
            return source
        }

        val usedPaletteIndices = LinkedHashMap<Int, Int>()
        val compactedIndices = IntArray(indices.size)
        for (index in indices.indices) {
            val originalIndex = indices[index]
            val compactedIndex = usedPaletteIndices.getOrPut(originalIndex) { usedPaletteIndices.size }
            compactedIndices[index] = compactedIndex
        }

        val compactedPalette = MutableList(usedPaletteIndices.size) { palette[0] }
        for ((originalIndex, compactedIndex) in usedPaletteIndices) {
            compactedPalette[compactedIndex] = palette[originalIndex]
        }

        return PaletteContainer(
            palette = compactedPalette,
            storage =
                if (compactedPalette.size == 1) {
                    null
                } else {
                    PackedIndexStorage(
                        size = logicalSize,
                        bitsPerEntry = maxOf(minimumBitsPerEntry, bitsRequired(compactedPalette.size - 1)),
                        data = packIndices(compactedIndices, maxOf(minimumBitsPerEntry, bitsRequired(compactedPalette.size - 1))),
                    )
                },
            logicalSize = logicalSize,
            preservedUnknownFields = source?.preservedUnknownFields ?: emptyMap(),
            rawPaletteTags = emptyList(),
        )
    }

    private fun materialize() {
        if (mutablePalette != null && mutableIndices != null) {
            return
        }

        val source = original
        if (source != null) {
            mutablePalette = source.palette.toMutableList()
            mutableIndices = IntArray(source.logicalSize) { index -> source.paletteIndexAt(index) }
            dirty = false
            return
        }

        error("Cannot materialize mutable palette container without a source palette")
    }

    companion object {
        fun <T> from(
            container: PaletteContainer<T>,
            minimumBitsPerEntry: Int,
        ): MutablePaletteContainer<T> =
            MutablePaletteContainer(
                original = container,
                uniformLogicalSize = null,
                minimumBitsPerEntry = minimumBitsPerEntry,
            )

        fun <T> uniform(
            value: T,
            logicalSize: Int,
            minimumBitsPerEntry: Int,
        ): MutablePaletteContainer<T> =
            MutablePaletteContainer<T>(
                original =
                    PaletteContainer(
                        palette = listOf(value),
                        storage = null,
                        logicalSize = logicalSize,
                        preservedUnknownFields = emptyMap(),
                        rawPaletteTags = emptyList(),
                    ),
                uniformLogicalSize = null,
                minimumBitsPerEntry = minimumBitsPerEntry,
            )
    }
}

fun <T> PaletteContainer<T>.toMutable(minimumBitsPerEntry: Int): MutablePaletteContainer<T> =
    MutablePaletteContainer.from(this, minimumBitsPerEntry)

private fun bitsRequired(maxValue: Int): Int {
    if (maxValue <= 0) {
        return 1
    }
    return Int.SIZE_BITS - maxValue.countLeadingZeroBits()
}

private fun packIndices(
    indices: IntArray,
    bitsPerEntry: Int,
): LongArray {
    val longs = LongArray((indices.size * bitsPerEntry + 63) / 64)
    val mask = (1uL shl bitsPerEntry) - 1uL
    for (index in indices.indices) {
        val value = indices[index].toULong() and mask
        val bitIndex = index * bitsPerEntry
        val longIndex = bitIndex ushr 6
        val bitOffset = bitIndex and 63
        longs[longIndex] = (longs[longIndex].toULong() or (value shl bitOffset)).toLong()
        if (bitOffset + bitsPerEntry > 64) {
            longs[longIndex + 1] =
                (
                    longs[longIndex + 1].toULong() or
                        (value shr (64 - bitOffset))
                ).toLong()
        }
    }
    return longs
}

private fun packedLongCount(
    size: Int,
    bitsPerEntry: Int,
): Int = (((size.toLong() * bitsPerEntry.toLong()) + 63L) / 64L).toInt()

private fun nullableByteArrayContentEquals(
    left: ByteArray?,
    right: ByteArray?,
): Boolean =
    when {
        left === right -> true
        left == null || right == null -> false
        else -> left.contentEquals(right)
    }

private fun nullableByteArrayContentHashCode(value: ByteArray?): Int = value?.contentHashCode() ?: 0

private fun Map<String, LongArray>.contentEquals(other: Map<String, LongArray>): Boolean {
    if (size != other.size) {
        return false
    }
    for ((key, value) in entries) {
        val otherValue = other[key] ?: return false
        if (!value.contentEquals(otherValue)) {
            return false
        }
    }
    return true
}

private fun Map<String, LongArray>.contentHashCode(): Int {
    var result = 0
    for ((key, value) in entries) {
        result += key.hashCode() xor value.contentHashCode()
    }
    return result
}
