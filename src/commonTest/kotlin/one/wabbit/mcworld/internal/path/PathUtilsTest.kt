package one.wabbit.mcworld.internal.path

import kotlinx.io.files.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PathUtilsTest {
    @Test
    fun `drive rooted parent preserves trailing slash at root`() {
        assertEquals(Path("C:/"), pathParentOf(Path("C:/world")))
        assertNull(pathParentOf(Path("C:")))
        assertEquals("world", pathFileName(Path("C:/world")))
    }

    @Test
    fun `relative path calculations preserve windows roots`() {
        assertEquals("region/r.0.0.mca", pathRelativeTo(Path("C:/world"), Path("C:/world/region/r.0.0.mca")))
        assertNull(pathRelativeTo(Path("C:/world"), Path("D:/world/region/r.0.0.mca")))
    }
}
