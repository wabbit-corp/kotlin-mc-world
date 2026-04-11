package one.wabbit.mcworld.world

import java.nio.file.Files
import kotlinx.io.files.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WorldDirectoryJvmTest {
    @Test
    fun `special dimension ids resolve to discovered namespaced roots when legacy roots are absent`() {
        val tempDir = Files.createTempDirectory("mcworld-dimension-resolution")
        val world = WorldDirectory(Path(tempDir.toString()))
        val namespacedNetherRoot = tempDir.resolve("dimensions").resolve("minecraft").resolve("the_nether")
        Files.createDirectories(namespacedNetherRoot.resolve("region"))

        val discovered = world.discoverDimensions()

        assertTrue(DimensionId.THE_NETHER in discovered)
        assertEquals(
            namespacedNetherRoot.toString().replace('\\', '/'),
            world.dimension(DimensionId.THE_NETHER).root.toString(),
        )
        assertFalse(Files.exists(tempDir.resolve("DIM-1")))
    }

    @Test
    fun `discoverDimensions skips invalid on disk dimension ids instead of aborting`() {
        val tempDir = Files.createTempDirectory("mcworld-dimension-invalid")
        val world = WorldDirectory(Path(tempDir.toString()))
        Files.createDirectories(tempDir.resolve("dimensions").resolve("example").resolve("valid").resolve("region"))
        Files.createDirectories(tempDir.resolve("dimensions").resolve("bad:name").resolve("broken").resolve("region"))
        Files.createDirectories(tempDir.resolve("dimensions").resolve("example").resolve("bad").resolve("..oops").resolve("region"))

        val discovered = world.discoverDimensions()

        assertTrue(DimensionId("example", "valid") in discovered)
        assertFalse(discovered.any { it.namespace == "bad:name" })
        assertFalse(discovered.any { it.path.contains("..") })
    }
}
