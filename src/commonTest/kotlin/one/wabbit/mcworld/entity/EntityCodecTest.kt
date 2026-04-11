package one.wabbit.mcworld.entity

import one.wabbit.mcworld.chunk.ChunkCoordinate
import one.wabbit.mcworld.compat.WorldCompatibilityException
import one.wabbit.mcworld.compat.WorldCompatibilityProfiles
import one.wabbit.nbt.ByteTag
import one.wabbit.nbt.CompoundTag
import one.wabbit.nbt.IntTag
import one.wabbit.nbt.ListTag
import one.wabbit.nbt.NBTSerialization
import one.wabbit.nbt.StringTag
import one.wabbit.nbt.byteTagOf
import one.wabbit.nbt.compoundTagOf
import one.wabbit.nbt.intArrayTagOf
import one.wabbit.nbt.intTagOf
import one.wabbit.nbt.listTagOf
import one.wabbit.nbt.longTagOf
import one.wabbit.nbt.stringTagOf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull

class EntityCodecTest {
    @Test
    fun `entity chunk codec decodes known fields and preserves unknown data`() {
        val root =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "Position" to intArrayTagOf(intArrayOf(5, -3)),
                "Entities" to
                    listTagOf(
                        compoundTagOf(
                            "id" to stringTagOf("minecraft:cow"),
                            "Health" to intTagOf(10),
                        ),
                    ),
                "custom_root" to stringTagOf("keep-me"),
            )

        val decoded = EntityChunkCodec.decode(root)

        assertEquals(ChunkCoordinate(5, -3), decoded.chunkCoordinate)
        assertEquals(4189, decoded.dataVersion)
        assertEquals(1, decoded.entities.size)
        assertEquals("minecraft:cow", (decoded.entities[0]["id"] as? StringTag)?.value)
        assertEquals("keep-me", (decoded.preservedUnknownTopLevelFields["custom_root"] as? StringTag)?.value)
    }

    @Test
    fun `entity chunk codec round trips encoded data`() {
        val original =
            EntityChunkDataEnvelope(
                chunkCoordinate = ChunkCoordinate(-2, 7),
                dataVersion = 4189,
                entities =
                    listOf(
                        compoundTagOf(
                            "id" to stringTagOf("minecraft:sheep"),
                            "Age" to intTagOf(4),
                        ),
                    ),
                preservedUnknownTopLevelFields = mapOf("custom_root" to stringTagOf("keep-me")),
            )

        val roundTrip = EntityChunkCodec.decodeNamedChunkNbt(EntityChunkCodec.encodeNamedChunkNbt(original))

        assertEquals(original.chunkCoordinate, roundTrip.chunkCoordinate)
        assertEquals(original.dataVersion, roundTrip.dataVersion)
        assertEquals(original.entities.size, roundTrip.entities.size)
        assertEquals("minecraft:sheep", (roundTrip.entities[0]["id"] as? StringTag)?.value)
        assertEquals(4, (roundTrip.entities[0]["Age"] as? IntTag)?.value)
        assertNotNull(roundTrip.preservedUnknownTopLevelFields["custom_root"])
    }

    @Test
    fun `entity chunk round trip preserves position list encoding and absent entities`() {
        val root =
            compoundTagOf(
                "DataVersion" to intTagOf(4189),
                "Position" to listTagOf(intTagOf(5), intTagOf(-1)),
                "custom_root" to stringTagOf("keep-me"),
            )

        val decoded = EntityChunkCodec.decode(root)
        val encodedRoot = NBTSerialization.fromByteArray(EntityChunkCodec.encodeNamedChunkNbt(decoded)) as CompoundTag
        val roundTrip = EntityChunkCodec.decodeNamedChunkNbt(EntityChunkCodec.encodeNamedChunkNbt(decoded))

        assertEquals(ChunkCoordinate(5, -1), roundTrip.chunkCoordinate)
        assertEquals("keep-me", (roundTrip.preservedUnknownTopLevelFields["custom_root"] as? StringTag)?.value)
        assertEquals(true, encodedRoot["Position"] is ListTag<*>)
        assertEquals(false, "Entities" in encodedRoot)
    }

    @Test
    fun `entity chunk opaque round trip preserves wrong typed data version and entities`() {
        val root =
            compoundTagOf(
                "DataVersion" to stringTagOf("future-version"),
                "Position" to intArrayTagOf(intArrayOf(5, -1)),
                "Entities" to intTagOf(17),
            )

        val decoded = EntityChunkCodec.decode(root)
        val encodedRoot = NBTSerialization.fromByteArray(EntityChunkCodec.encodeNamedChunkNbt(decoded)) as CompoundTag

        assertEquals("future-version", (encodedRoot["DataVersion"] as? StringTag)?.value)
        assertEquals(17, (encodedRoot["Entities"] as? IntTag)?.value)
    }

    @Test
    fun `entity chunk accepts numeric like data version and reencodes it as int`() {
        val root =
            compoundTagOf(
                "DataVersion" to byteTagOf(12),
                "Position" to intArrayTagOf(intArrayOf(5, -1)),
            )

        val decoded = EntityChunkCodec.decode(root)
        val encodedRoot = NBTSerialization.fromByteArray(EntityChunkCodec.encodeNamedChunkNbt(decoded)) as CompoundTag

        assertEquals(12, decoded.dataVersion)
        assertEquals(12, (encodedRoot["DataVersion"] as? IntTag)?.value)
    }

    @Test
    fun `entity chunk strict compatibility rejects future numeric like data version`() {
        val root =
            compoundTagOf(
                "DataVersion" to longTagOf(WorldCompatibilityProfiles.CURRENT_SUPPORTED_DATA_VERSION.toLong() + 1L),
                "Position" to intArrayTagOf(intArrayOf(5, -1)),
            )

        assertFailsWith<WorldCompatibilityException> {
            EntityChunkCodec.decode(root, WorldCompatibilityProfiles.VanillaStrict)
        }
    }

    @Test
    fun `entity chunk decode throws a coherent format exception for malformed input`() {
        assertFailsWith<EntityChunkDecodeException> {
            EntityChunkCodec.decodeNamedChunkNbt(stringTagOf("nope").toByteArray("entities"))
        }

        assertFailsWith<EntityChunkDecodeException> {
            EntityChunkCodec.decode(
                compoundTagOf(
                    "Position" to stringTagOf("bad"),
                ),
            )
        }
    }
}
