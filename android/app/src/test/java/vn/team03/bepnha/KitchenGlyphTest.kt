package vn.team03.bepnha

import androidx.compose.ui.graphics.vector.VectorPath
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class KitchenGlyphTest {
    @Test fun everyGlyphHasACached24By24VectorWithPathNodes() {
        for (glyph in KitchenGlyph.entries) {
            val vector = glyph.imageVector()
            assertSame(glyph.name, vector, glyph.imageVector())
            assertEquals(glyph.name, 24.dp, vector.defaultWidth)
            assertEquals(glyph.name, 24.dp, vector.defaultHeight)
            assertEquals(glyph.name, 24f, vector.viewportWidth, 0f)
            assertEquals(glyph.name, 24f, vector.viewportHeight, 0f)

            val paths = vector.root.filterIsInstance<VectorPath>()
            assertTrue("${glyph.name} has no paths", paths.isNotEmpty())
            assertTrue("${glyph.name} has a path with no nodes", paths.all { it.pathData.isNotEmpty() })
        }
    }
}
