package app.vela.ui.nav

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.vela.R
import app.vela.core.nav.LaneAhead
import app.vela.ui.formatDistance

/** The lane you should be in: filled. Blue with white arrows reads on the day green, the night
 *  teal and a wallpaper card alike. */
internal val LaneUseFill = Color(0xFF2F6FE4)
/** A lane that is fine for now: a dashed outline of a lighter blue and a faint fill. */
internal val LaneOkLine = Color(0xFF9CC0FF)

/**
 * The turn card's lane strip for the road under the car ([LaneAhead.Advice], SPEC 10.2, Lanes
 * ahead): each lane a cell, [LaneAhead.State.USE] filled, [LaneAhead.State.OK] outlined dashed,
 * [LaneAhead.State.AWAY] plain with gray arrows. Under it, how long a dashed lane stays fine, then
 * the junction ahead: one junction is a small preview row, two or more close together are steps.
 */
@Composable
internal fun LaneNowStrip(advice: LaneAhead.Advice, on: Color, compact: Boolean, modifier: Modifier = Modifier) {
    val dim = Color(0xFF9AA5A3)
    val cell = if (compact) 34.dp else 44.dp
    val said = laneSaid(advice)
    Column(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp).semantics { contentDescription = said },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (advice.stages.size >= 2) {
            // Steps: the road now, framed, then each junction with how far it is.
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                StageBox(stringResource(R.string.nav_lanes_now), advice.now, on, dim, cell * 0.62f, framed = true)
                advice.stages.forEach { st ->
                    StageBox(formatDistance(st.inM), st.row, on, dim, cell * 0.5f, framed = false)
                }
            }
        } else {
            LaneRow(advice.now, on, dim, cell)
        }
        advice.okUntilM?.let { m ->
            Text(
                stringResource(R.string.nav_lanes_ok_until, formatDistance(m)),
                color = on.copy(alpha = 0.9f), fontSize = 13.sp, fontWeight = FontWeight.Medium,
            )
        }
        if (advice.stages.size == 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.nav_lanes_at_junction), color = on.copy(alpha = 0.8f), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                LaneRow(advice.stages[0].row, on, dim, cell * 0.5f)
            }
        }
    }
}

@Composable
private fun StageBox(label: String, row: LaneAhead.Row, on: Color, dim: Color, cell: Dp, framed: Boolean) {
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(10.dp)
    Column(
        Modifier
            .then(if (framed) Modifier.background(on.copy(alpha = 0.12f), shape) else Modifier)
            .border(2.dp, if (framed) on else on.copy(alpha = 0.25f), shape)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(label, color = on.copy(alpha = if (framed) 1f else 0.85f), fontSize = 11.sp, fontWeight = FontWeight.Bold)
        LaneRow(row, on, dim, cell)
    }
}

/** One row of lane cells, each [cell] wide, its arrows drawn with the turn card's glyphs. */
@Composable
internal fun LaneRow(row: LaneAhead.Row, on: Color, dim: Color, cell: Dp) {
    Row(horizontalArrangement = Arrangement.spacedBy(cell * 0.12f)) {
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
    val use = a.now.states.indices.filter { a.now.states[it] == LaneAhead.State.USE }.map { it + 1 }
    return stringResource(R.string.nav_lanes_use_said, use.joinToString(", "), a.now.size)
}
