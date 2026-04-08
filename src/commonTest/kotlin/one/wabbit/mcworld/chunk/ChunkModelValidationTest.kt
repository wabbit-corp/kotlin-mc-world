package one.wabbit.mcworld.chunk

import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.stringTagOf
import kotlin.test.Test
import kotlin.test.assertFailsWith

class ChunkModelValidationTest {
    @Test
    fun `packed index storage rejects invalid backing array sizes`() {
        assertFailsWith<IllegalArgumentException> {
            PackedIndexStorage(size = 64, bitsPerEntry = 1, data = longArrayOf())
        }
        assertFailsWith<IllegalArgumentException> {
            PackedIndexStorage(size = 64, bitsPerEntry = 1, data = longArrayOf(0L, 0L))
        }
    }

    @Test
    fun `palette container rejects impossible storage shapes`() {
        assertFailsWith<IllegalArgumentException> {
            PaletteContainer(
                palette =
                    listOf(
                        BlockStateRef("minecraft:stone", emptyMap(), emptyMap(), compoundTagOf("Name" to stringTagOf("minecraft:stone"))),
                        BlockStateRef("minecraft:dirt", emptyMap(), emptyMap(), compoundTagOf("Name" to stringTagOf("minecraft:dirt"))),
                    ),
                storage = null,
                logicalSize = 4,
                preservedUnknownFields = emptyMap(),
                rawPaletteTags = emptyList(),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            PaletteContainer(
                palette = listOf(BiomeRef("minecraft:plains", stringTagOf("minecraft:plains"))),
                storage = PackedIndexStorage(size = 4, bitsPerEntry = 1, data = longArrayOf(1L)),
                logicalSize = 4,
                preservedUnknownFields = emptyMap(),
                rawPaletteTags = emptyList(),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            PaletteContainer(
                palette = listOf(BiomeRef("minecraft:plains", stringTagOf("minecraft:plains"))),
                storage = null,
                logicalSize = 4,
                preservedUnknownFields = emptyMap(),
                rawPaletteTags = listOf(stringTagOf("minecraft:plains"), stringTagOf("minecraft:desert")),
            )
        }
    }

    @Test
    fun `mutable palette container factories reject invalid parameters`() {
        val source =
            PaletteContainer(
                palette = listOf(BiomeRef("minecraft:plains", stringTagOf("minecraft:plains"))),
                storage = null,
                logicalSize = 4,
                preservedUnknownFields = emptyMap(),
                rawPaletteTags = emptyList(),
            )

        assertFailsWith<IllegalArgumentException> {
            MutablePaletteContainer.from(source, minimumBitsPerEntry = 0)
        }
        assertFailsWith<IllegalArgumentException> {
            MutablePaletteContainer.uniform(
                value = BiomeRef("minecraft:plains", stringTagOf("minecraft:plains")),
                logicalSize = 0,
                minimumBitsPerEntry = 1,
            )
        }
    }
}
