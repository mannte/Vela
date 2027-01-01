package app.vela.ui.nav

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vela.R
import app.vela.core.nav.LaneAhead

/** The lane you should be in: filled. Blue with white arrows reads on the day green, the night
 *  teal and a wallpaper card alike. */
internal val LaneUseFill = Color(0xFF2F6FE4)
/** A lane that is fine for now: a dashed outline of a lighter blue and a faint fill. */
internal val LaneOkLine = Color(0xFF9CC0FF)

/**
 * The turn card's lane strip while lane guidance is on ([LaneAhead.Advice], SPEC 10.2, Lanes
 * ahead): one row, the lanes at the next junction, the ones to use filled. The road under the car
 * is the map's to show, with its lanes drawn on it.
 */
@Composable
internal fun LaneNowStrip(advice: LaneAhead.Advice, on: Color, compact: Boolean, modifier: Modifier = Modifier) {
    val said = laneSaid(advice)
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp).semantics { contentDescription = said },
        contentAlignment = Alignment.Center,
    ) {
        // Cells with a gap of LANE_GAP of their width: a wide junction draws them smaller.
        val n = advice.junction.size
        val fits = maxWidth / (n + (n - 1) * LANE_GAP)
        LaneRow(advice.junction, on, Color(0xFF9AA5A3), minOf(fits, if (compact) 30.dp else 36.dp))
    }
}

/** The gap between two lane cells, as a share of a cell's width. */
private const val LANE_GAP = 0.12f

/** One row of lane cells, each [cell] wide, its arrows drawn with the turn card's glyphs. */
@Composable
internal fun LaneRow(row: LaneAhead.Row, on: Color, dim: Color, cell: Dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(cell * LANE_GAP)) {
        row.arrows.forEachIndexed { i, ind ->
            val state = row.states[i]
            Canvas(Modifier.size(width = cell, height = cell * 1.15f)) {
                val r = CornerRadius(size.minDimension * 0.18f)
                when (state) {
                    LaneAhead.State.USE -> drawRoundRect(LaneUseFill, cornerRadius = r)
                    LaneAhead.State.OK -> {
                        val w = 2.dp.toPx()
                        drawRoundRect(LaneUseFill.copy(alpha = 0.22f), cornerRadius = r)
                        drawRoundRect(
                            LaneOkLine, topLeft = Offset(w / 2, w / 2), size = Size(size.width - w, size.height - w), cornerRadius = r,
                            style = Stroke(w, pathEffect = PathEffect.dashPathEffect(floatArrayOf(w * 2.5f, w * 2f))),
                        )
                    }
                    LaneAhead.State.AWAY -> drawRoundRect(Color.Black.copy(alpha = 0.18f), cornerRadius = r)
                }
                // The glyph is 97 units tall with room below: fit it to 72% of the cell's height.
                val u = size.height * 0.72f / LANE_GLYPH
                val foot = size.height * 0.86f
                val color = when (state) {
                    LaneAhead.State.USE -> Color.White
                    LaneAhead.State.OK -> on
                    LaneAhead.State.AWAY -> dim
                }
                val body = Stroke(u * LANE_STROKE, cap = StrokeCap.Butt, join = StrokeJoin.Round)
                laneGlyphs(ind.map { if (it == "none") "straight" else it }, size.width / 2f, foot, u).forEach { g ->
                    drawPath(path(g.body), color, style = body)
                    drawPath(path(laneHeadOutline(g, u)).apply { close() }, color)
                }
            }
        }
    }
}

private fun path(points: List<Offset>) = Path().apply {
    moveTo(points[0].x, points[0].y)
    points.drop(1).forEach { lineTo(it.x, it.y) }
}

/** What a screen reader says for the strip: which lanes to use, counted from the left. */
@Composable
private fun laneSaid(a: LaneAhead.Advice): String {
    val use = a.junction.states.indices.filter { a.junction.states[it] == LaneAhead.State.USE }.map { it + 1 }
    return stringResource(R.string.nav_lanes_use_said, use.joinToString(", "), a.junction.size)
}
