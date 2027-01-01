package app.vela.ui.nav

import app.vela.ui.icons.Sym

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.scrollable
import app.vela.ui.dpadHighlight
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.vela.core.nav.RouteBar
import app.vela.ui.formatDistance

/**
 * The road ahead as a bar (issue #228, TomTom's RouteBar as the reference the reporter attached):
 * a track from the arrow at the bottom to the top of the look-ahead window, congestion painted on
 * it as red/amber segments, and what is coming up as ROUND ICON BADGES (speed and surveillance
 * cameras, level crossings, speed humps) or small dots (lights, stop signs, which are too frequent
 * in a town to badge). The arrow marker carries the remaining trip distance; the top cap says how
 * much road the bar spans, so it reads as a scale rather than as decoration. The first cut of this
 * (2026-09-02) was a 10 dp strip with 3 dp colored ticks: technically the same information, and
 * unreadable in practice (user 2026-09-04).
 *
 * Places to stop are badges too: a pump, a charger or a P. A tap on one calls [onStop] with its id. A drag scrolls the
 * bar: [onScroll] gets the meters of road the finger moved over and returns how many it used. While
 * scrolled, the arrow's place holds a button back to the car ([onBack]) and the label at the top
 * says how far ahead it is. Beside the arrow stands the distance to the next place to stop. The track is on the screen's side and the badges toward the map:
 * [trackLeft] for a bar at the left edge. A jam whose cost is known has it beside it in minutes.
 */
@Composable
fun RouteBarStrip(
    model: RouteBar.Model,
    onScroll: (Double) -> Double,
    onBack: () -> Unit,
    onStop: (String) -> Unit,
    modifier: Modifier = Modifier,
    trackLeft: Boolean = false,
) {
    val scrolled = model.fromM > 0.0
    val trackPx = androidx.compose.runtime.remember { androidx.compose.runtime.mutableIntStateOf(1) }
    val span = androidx.compose.runtime.rememberUpdatedState(model.spanM)
    val scroll = androidx.compose.runtime.rememberUpdatedState(onScroll)
    // A finger moving down pulls the road further on into view.
    val scrollState = androidx.compose.foundation.gestures.rememberScrollableState { dy ->
        val mPerPx = span.value / trackPx.intValue.coerceAtLeast(1)
        if (mPerPx <= 0.0) 0f else (scroll.value(dy * mPerPx) / mPerPx).toFloat()
    }
    val gasLabel = androidx.compose.ui.res.stringResource(app.vela.R.string.cat_gas)
    val chargerLabel = androidx.compose.ui.res.stringResource(app.vela.R.string.nav_bar_charger)
    val restLabel = androidx.compose.ui.res.stringResource(app.vela.R.string.nav_bar_rest_stop)
    val backLabel = androidx.compose.ui.res.stringResource(app.vela.R.string.mapscreen_recenter)
    val track = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.9f)
    val chip = MaterialTheme.colorScheme.surface
    val ink = MaterialTheme.colorScheme.onSurface
    val lightImage = androidx.compose.runtime.remember { app.vela.ui.map.trafficLightBitmap().asImageBitmap() }
    val stopImage = androidx.compose.runtime.remember { app.vela.ui.map.stopSignBitmap().asImageBitmap() }
    Column(
        modifier
            .width(STRIP_W.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(chip.copy(alpha = 0.72f))
            .scrollable(scrollState, androidx.compose.foundation.gestures.Orientation.Vertical)
            .padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            formatDistance(model.fromM + model.spanM),
            style = MaterialTheme.typography.labelSmall,
            color = ink.copy(alpha = 0.8f),
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(STRIP_W.dp).padding(bottom = 2.dp),
        )
        Box(Modifier.fillMaxWidth().weight(1f)) {
            Layout(content = {
                // The track: a rounded channel the badges sit on.
                Box(
                    Modifier
                        .width(TRACK_W.dp)
                        .clip(RoundedCornerShape((TRACK_W / 2).dp))
                        .background(track)
                        .span(0.0, 1.0, kind = ROLE_TRACK),
                )
                for (b in model.bands) {
                    Box(
                        Modifier
                            .width(TRACK_W.dp)
                            .clip(RoundedCornerShape((TRACK_W / 2).dp))
                            .background(congestionColor(b.level))
                            .span(b.from, b.to, kind = ROLE_BAND),
                    )
                }
                for (p in model.pins) {
                    when (p.kind) {
                        // A light and a stop sign are the map's own glyphs on the track (issue #828),
                        // the light's housing and the sign's octagon; small, since a town has many of both.
                        RouteBar.Mark.SIGNAL -> androidx.compose.foundation.Image(
                            bitmap = lightImage, contentDescription = null,
                            modifier = Modifier.size(width = (MINI / 2).dp, height = MINI.dp).span(p.at, p.at, kind = ROLE_DOT),
                        )
                        RouteBar.Mark.STOP -> androidx.compose.foundation.Image(
                            bitmap = stopImage, contentDescription = null,
                            modifier = Modifier.size(MINI.dp).span(p.at, p.at, kind = ROLE_DOT),
                        )
                        // A speed limit drop (issue #857) is the new limit's sign, drawn like the
                        // speed badge: a black-edged rectangle in the US, a red-ring disc elsewhere.
                        RouteBar.Mark.LIMIT_DROP -> {
                            val rectangle = app.vela.core.nav.RegionRules.rectangleSpeedSign(app.vela.ui.Units.region, app.vela.ui.Units.imperial.value)
                            val shape = if (rectangle) RoundedCornerShape(4.dp) else CircleShape
                            Box(
                                Modifier
                                    .size(BADGE.dp)
                                    .shadow(2.dp, shape)
                                    .clip(shape)
                                    .background(Color.White)
                                    .border(if (rectangle) 2.dp else 3.dp, if (rectangle) Color.Black else pinColor(p.kind), shape)
                                    .span(p.at, p.at, kind = ROLE_BADGE),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    app.vela.ui.formatSpeedLimit(p.limitKmh ?: 0.0).first.toString(),
                                    color = Color.Black,
                                    // Sized in dp so a large font setting cannot push three digits out of the sign.
                                    fontSize = with(LocalDensity.current) { 10.dp.toSp() },
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                )
                            }
                        }
                        else -> Box(
                            Modifier
                                .size(BADGE.dp)
                                .shadow(2.dp, CircleShape)
                                .clip(CircleShape)
                                .background(pinColor(p.kind))
                                .span(p.at, p.at, kind = ROLE_BADGE),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                when (p.kind) {
                                    RouteBar.Mark.CAMERA -> Sym.Videocam
                                    RouteBar.Mark.RAIL_CROSSING -> Sym.Train
                                    else -> Sym.Warning
                                },
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size((BADGE - 10).dp),
                            )
                        }
                    }
                }
                for (s in model.stops) {
                    val (stopLabel, stopIcon, stopColor) = when (s.kind) {
                        RouteBar.StopKind.FUEL -> Triple(gasLabel, Sym.LocalGasStation, STOP_BLUE)
                        RouteBar.StopKind.CHARGER -> Triple(chargerLabel, Sym.EvStation, STOP_GREEN)
                        RouteBar.StopKind.REST -> Triple(restLabel, Sym.LocalParking, STOP_INDIGO)
                    }
                    // The whole row takes the tap, so the target is bigger than the badge.
                    Box(
                        Modifier
                            .size(width = STRIP_W.dp, height = TAP_H.dp)
                            .dpadHighlight(RoundedCornerShape(12.dp))
                            .clickable(onClickLabel = stopLabel) { onStop(s.id) }
                            .span(s.at, s.at, kind = ROLE_STOP),
                        contentAlignment = if (trackLeft) androidx.compose.ui.AbsoluteAlignment.CenterRight else androidx.compose.ui.AbsoluteAlignment.CenterLeft,
                    ) {
                        Box(
                            Modifier
                                .padding(horizontal = 1.dp)
                                .size(STOP_D.dp)
                                .shadow(2.dp, RoundedCornerShape(8.dp))
                                .clip(RoundedCornerShape(8.dp))
                                .background(stopColor),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(stopIcon, contentDescription = stopLabel, tint = Color.White, modifier = Modifier.size(20.dp))
                        }
                    }
                }
                for (d in model.delays) {
                    val said = androidx.compose.ui.res.stringResource(app.vela.R.string.nav_bar_delay_said, d.minutes)
                    Text(
                        "+${d.minutes}",
                        color = DELAY_RED,
                        fontSize = with(LocalDensity.current) { (if (d.minutes >= 100) 10 else 12).dp.toSp() },
                        lineHeight = with(LocalDensity.current) { 14.dp.toSp() },
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(Color.White)
                            .padding(horizontal = 3.dp, vertical = 1.dp)
                            .semantics { contentDescription = said }
                            .span(d.at, d.at, kind = ROLE_DELAY),
                    )
                }
                // How far the next place to stop is, beside the arrow: the number over its unit.
                model.nextStopM?.let { m ->
                    val (number, unit) = app.vela.ui.distanceParts(m)
                    val said = androidx.compose.ui.res.stringResource(app.vela.R.string.nav_bar_next_stop_said, formatDistance(m))
                    Column(
                        Modifier.clearAndSetSemantics { contentDescription = said }.span(0.0, 0.0, kind = ROLE_NEXT),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        // In dp, so a large font setting cannot push it out of the bar.
                        @Composable fun line(text: String, dp: Int, weight: FontWeight) = Text(
                            text, color = ink, fontWeight = weight, maxLines = 1, softWrap = false,
                            fontSize = with(LocalDensity.current) { dp.dp.toSp() },
                            lineHeight = with(LocalDensity.current) { (dp + 1).dp.toSp() },
                        )
                        line(number, 14, FontWeight.Bold)
                        line(unit, 10, FontWeight.Normal)
                    }
                }
                // The arrow, at the bottom of the track, where you are. Scrolled ahead it is the
                // way back instead.
                Box(
                    Modifier
                        .size(BADGE.dp)
                        .then(if (scrolled) Modifier.clickable(onClick = onBack) else Modifier)
                        .shadow(2.dp, CircleShape)
                        .clip(CircleShape)
                        .background(chip)
                        .span(0.0, 0.0, kind = ROLE_PUCK),
                    contentAlignment = Alignment.Center,
                ) {
                    if (scrolled) Icon(Sym.KeyboardArrowDown, contentDescription = backLabel, tint = ink, modifier = Modifier.size(22.dp))
                    else Icon(Sym.Navigation, contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
                }
            }) { measurables, constraints ->
                val h = constraints.maxHeight
                val w = constraints.maxWidth
                // The track runs from the arrow's center (bottom) to the top cap. The road on it
                // begins above the arrow's row, so a badge near the car never covers the distance there.
                val inset = (BADGE.dp.roundToPx() / 2)
                val trackH = (h - 2 * inset).coerceAtLeast(1)
                val foot = inset + ((BADGE + STOP_D) / 2 + 2).dp.roundToPx()
                val roadH = (h - inset - foot).coerceAtLeast(1)
                trackPx.intValue = roadH
                fun yAt(f: Double) = h - foot - (f * roadH).toInt()
                val puckY = h - inset
                val placed = measurables.map { m ->
                    val d = m.parentData as RouteBarSpan
                    val p = when (d.kind) {
                        ROLE_TRACK -> m.measure(constraints.copy(minHeight = trackH, maxHeight = trackH, minWidth = 0))
                        ROLE_BAND -> {
                            // coerceIn throws when min > max: on a strip shorter than the track width
                            // (a tiny multi-window pane) clamp to the track height instead.
                            // A jam the car is in runs down to the arrow.
                            val bh = ((if (d.from <= 0.0) puckY else yAt(d.from)) - yAt(d.to)).coerceAtMost(trackH).coerceAtLeast(minOf(TRACK_W.dp.roundToPx(), trackH))
                            m.measure(constraints.copy(minHeight = bh, maxHeight = bh, minWidth = 0))
                        }
                        else -> m.measure(constraints.copy(minWidth = 0, minHeight = 0))
                    }
                    Triple(p, d, d.kind)
                }
                // The track on the screen's side, the badges toward the map.
                val trackCx = (TRACK_COL.dp.roundToPx() / 2).let { if (trackLeft) it else w - it }
                val badgeCx = (1 + STOP_D / 2).dp.roundToPx().let { if (trackLeft) w - it else it }
                val badgeYs = placed.filter { it.third == ROLE_BADGE }.map { yAt(it.second.from).toFloat() }.sortedDescending()
                val clear = ((BADGE + STOP_D) / 2).dp.toPx()
                fun stopY(f: Double): Int = BarPlacing.stopY(yAt(f).toFloat(), badgeYs, clear).toInt()
                val stopYs = placed.filter { it.third == ROLE_STOP }.map { stopY(it.second.from) }
                val taken = (badgeYs.map { it to BADGE.dp.toPx() / 2 } + stopYs.map { it.toFloat() to STOP_D.dp.toPx() / 2 }).sortedByDescending { it.first }
                fun delayY(f: Double, half: Int): Int = BarPlacing.delayY(yAt(f).toFloat(), half.toFloat(), taken).toInt()
                layout(w, h) {
                    for ((p, d, kind) in placed) {
                        // Badges ride in their own lane on the map's side; the track, its congestion
                        // bands, the dots and the arrow stay in the track column.
                        val cx = when (kind) { ROLE_BADGE, ROLE_DELAY, ROLE_NEXT -> badgeCx; ROLE_STOP -> w / 2; else -> trackCx }
                        val x = (cx - p.width / 2).coerceAtLeast(0)
                        val y = when (kind) {
                            ROLE_TRACK -> inset
                            ROLE_BAND -> yAt(d.to)
                            ROLE_STOP -> stopY(d.from) - p.height / 2
                            ROLE_PUCK, ROLE_NEXT -> puckY - p.height / 2
                            ROLE_DELAY -> delayY(d.from, p.height / 2) - p.height / 2
                            else -> yAt(d.from) - p.height / 2
                        }
                        p.place(x, y.coerceIn(0, (h - p.height).coerceAtLeast(0)))
                    }
                }
            }
        }
    }
}

/** The strip's width, for what stands beside it. */
internal const val ROUTE_BAR_W = 58f
private const val STRIP_W = 58 // the track column plus a badge lane beside it
private const val TRACK_COL = 26 // the track/dots/arrow column (a badge-wide column, so the arrow fits)
private const val TRACK_W = 8
private const val BADGE = 26
private const val DOT = 9   // the arrow marker's own dot
private const val MINI = 16 // a light's disc or a stop sign on the track
private const val ROLE_TRACK = 0
private const val ROLE_BAND = 1
private const val ROLE_DOT = 2
private const val ROLE_BADGE = 3
private const val ROLE_PUCK = 4
private const val ROLE_STOP = 5
private const val ROLE_DELAY = 6
private const val ROLE_NEXT = 7
private const val STOP_D = 30   // a station's badge
private const val TAP_H = 44    // and the height that takes the tap
private val DELAY_RED = Color(0xFFB3261E) // a jam's minutes, on white
private val STOP_BLUE = Color(0xFF1967D2) // the map's own fuel icon color
private val STOP_GREEN = Color(0xFF188038) // a charger
private val STOP_INDIGO = Color(0xFF3F51B5) // a rest stop

private fun congestionColor(level: Int): Color = when {
    level >= 3 -> Color(0xFF9C1C1C) // severe
    level == 2 -> Color(0xFFD93025) // heavy
    else -> Color(0xFFF9AB00)       // moderate
}

private fun pinColor(kind: RouteBar.Mark): Color = when (kind) {
    RouteBar.Mark.CAMERA -> Color(0xFF8E24AA)        // the purple the camera badge uses
    RouteBar.Mark.RAIL_CROSSING -> Color(0xFF37474F)
    RouteBar.Mark.SPEED_HUMP -> Color(0xFFFFA000)
    RouteBar.Mark.STOP -> Color(0xFFD32F2F)
    RouteBar.Mark.SIGNAL -> Color(0xFF388E3C)
    RouteBar.Mark.LIMIT_DROP -> Color(0xFFD32F2F)    // the limit sign's red ring
}

private fun Modifier.span(from: Double, to: Double, kind: Int) = this.then(RouteBarSpan(from, to, kind))

private data class RouteBarSpan(val from: Double, val to: Double, val kind: Int) :
    androidx.compose.ui.layout.ParentDataModifier, Modifier.Element {
    override fun androidx.compose.ui.unit.Density.modifyParentData(parentData: Any?) = this@RouteBarSpan
}

