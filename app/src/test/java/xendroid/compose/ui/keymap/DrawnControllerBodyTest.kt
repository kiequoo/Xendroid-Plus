package xendroid.compose.ui.keymap

import androidx.compose.ui.graphics.vector.PathNode
import androidx.compose.ui.graphics.vector.PathParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawnControllerBodyTest {
    private val nodes = PathParser().parsePathString(DrawnController.BODY).toNodes()
    private val curves = nodes.filterIsInstance<PathNode.CurveTo>()
    private val start = nodes.first() as PathNode.MoveTo

    @Test fun theOutlineIsAllCurvesAndEndsWhereItStartedSoThereIsNoClosingLine() {
        assertTrue(nodes.last() is PathNode.Close)
        assertTrue(nodes.drop(1).dropLast(1).all { it is PathNode.CurveTo })
        assertEquals(start.x, curves.last().x3, 0f)
        assertEquals(start.y, curves.last().y3, 0f)
    }

    @Test fun theLeftHalfIsTheMirrorOfTheRight() {
        val points = curves.flatMap { listOf(it.x1 to it.y1, it.x2 to it.y2, it.x3 to it.y3) } + (start.x to start.y)
        for ((x, y) in points) {
            val mirrored = 880f - x
            assertTrue("no mirror for ($x, $y)", points.any { (qx, qy) -> Math.abs(qx - mirrored) <= 0.5f && Math.abs(qy - y) <= 0.5f })
        }
    }
}
