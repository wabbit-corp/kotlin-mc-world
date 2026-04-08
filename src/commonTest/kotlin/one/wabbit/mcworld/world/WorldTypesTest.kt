package one.wabbit.mcworld.world

import kotlinx.io.files.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class WorldTypesTest {
    @Test
    fun `dimension ids parse and map to canonical storage paths`() {
        val root = Path("/tmp/example-world")

        assertEquals("minecraft:overworld", DimensionId.OVERWORLD.toString())
        assertEquals("minecraft:the_nether", DimensionId.parse("minecraft:the_nether").toString())
        assertEquals("/tmp/example-world", DimensionId.OVERWORLD.storagePathUnder(root).toString())
        assertEquals("/tmp/example-world/DIM-1", DimensionId.THE_NETHER.storagePathUnder(root).toString())
        assertEquals("/tmp/example-world/DIM1", DimensionId.THE_END.storagePathUnder(root).toString())
        assertEquals(
            "/tmp/example-world/dimensions/example/moons/alpha",
            DimensionId("example", "moons/alpha").storagePathUnder(root).toString(),
        )
    }

    @Test
    fun `dimension ids reject escaping segments`() {
        assertFailsWith<IllegalArgumentException> {
            DimensionId("example/evil", "moon")
        }
        assertFailsWith<IllegalArgumentException> {
            DimensionId(".", "moon")
        }
        assertFailsWith<IllegalArgumentException> {
            DimensionId("example", "../moon")
        }
        assertFailsWith<IllegalArgumentException> {
            DimensionId("example", "moon/./alpha")
        }
        assertFailsWith<IllegalArgumentException> {
            DimensionId("example", "moon/../alpha")
        }
        assertFailsWith<IllegalArgumentException> {
            DimensionId("../..", "../escape")
        }
    }
}
