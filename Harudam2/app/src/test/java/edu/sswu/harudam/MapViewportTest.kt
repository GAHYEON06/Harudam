package edu.sswu.harudam

import edu.sswu.harudam.ui.components.cameraPadding
import org.junit.Assert.*
import org.junit.Test

class MapViewportTest {
    @Test fun paddingAlwaysLeavesPositiveViewport() {
        for (width in listOf(1, 2, 20, 100, 400)) {
            for (height in listOf(1, 2, 10, 80, 200)) {
                val padding = cameraPadding(width, height, 144)
                assertTrue(width - 2 * padding > 0)
                assertTrue(height - 2 * padding > 0)
            }
        }
        assertEquals(48, cameraPadding(400, 220, 48))
    }
}
