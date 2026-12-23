package ai.ebbflow.baseline.app.ui.rooms

import ai.ebbflow.baseline.app.ui.kit.Radium
import ai.ebbflow.baseline.app.ui.kit.Texture
import ai.ebbflow.baseline.app.ui.kit.cellPath
import ai.ebbflow.baseline.app.ui.kit.dark
import ai.ebbflow.baseline.app.ui.kit.hyle
import ai.ebbflow.baseline.app.ui.kit.texture
import ai.ebbflow.rhythm.Category
import ai.ebbflow.rhythm.Cells
import ai.ebbflow.rhythm.LifeEdge
import ai.ebbflow.rhythm.LifeNode
import ai.ebbflow.rhythm.Relation
import ai.ebbflow.rhythm.Thing
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp

/** A piece of living tissue with one lit cell: the same cells the graph is made of. */
@Composable
fun Emblem(modifier: Modifier = Modifier) {
    val c = hyle()
    val map = remember { Cells.map((0 until 17).map { LifeNode("$it", Thing.SIGNAL, "", Category.entries[it % 5], listOf(.2f, .9f, .4f, .7f, .1f)[it % 5]) }, (0 until 14).map { LifeEdge("$it", "${(it * 5 + 3) % 17}", Relation.LINK, effect = .4f) }, .8) }
    Canvas(modifier.clearAndSetSemantics {}) {
        val s = minOf(size.width, size.height / map.tall); val dx = (size.width - s) / 2
        map.cells.forEachIndexed { i, cell ->
            val p = cellPath(FloatArray(cell.corners.size) { k -> cell.corners[k] * s + if (k % 2 == 0) dx else 0f }, .3f, 2.dp.toPx())
            if (i == 7) { texture(p, Texture.SOLID, Radium); if (!c.dark) drawPath(p, c.textHigh, style = Stroke(1.6.dp.toPx())) }
            else { texture(p, listOf(Texture.HATCH, Texture.DOTS, Texture.LINES, Texture.CROSS)[i % 4], c.textHigh.copy(alpha = .2f + .12f * (i % 4)), .3f); drawPath(p, c.textHigh.copy(alpha = .5f), style = Stroke(1.dp.toPx())) }
        }
    }
}
