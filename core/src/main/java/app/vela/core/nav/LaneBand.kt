package app.vela.core.nav

import app.vela.core.model.Lane
import app.vela.core.model.LatLng
import app.vela.core.model.Maneuver
import app.vela.core.model.ManeuverType
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot

/**
 * The lanes on the map (SPEC 10.2, Lanes ahead): from a little behind the car to a little past the
 * next lane decision, a road surface laid over the route line with its lane lines, and the band
 * over the lanes to use. Lanes are drawn wider than they are ([LaneAhead.Dials.bandScale]), so the
 * surface covers the basemap's road and nothing has to line up with it. The route line runs down
 * the lane the car's arrow is drawn in ([LaneAhead.Advice.arrow]), one of the lanes to use.
 *
 * Every lane keeps its place across the road for as long as it exists. A lane that begins or ends
 * does so at the outer edge: only that edge moves, and no lane line ever shifts or crosses another
 * lane. A second exit lane is the exception: the first keeps to the outside and moves over with the
 * edge, and the new one opens between it and the road. Where the map has the road that leaves or joins there ([LaneProfile.SideRoad]), its lanes
 * are drawn running off along it, so an exit lane opens beside the road and bends away.
 *
 * Everything is worked out as points on the ground, never as a line offset in the renderer, which
 * spikes at close vertices.
 */
object LaneBand {
    /** A lane's true width, meters (a European motorway lane is 3.5 m, a US one 3.66 m). */
    const val LANE_M = 3.5
    /** How far apart the lanes are asked for along the line, meters. */
    const val ADVICE_M = 30.0
    /** How far past the junction the band runs on, onto the road taken, meters. */
    const val PAST_M = 150.0
    /** How far behind the car it starts, so it reaches under the puck, meters. */
    const val BEHIND_M = 60.0
    /** An outer edge that moves for a lane that begins or ends does so over this many meters after
     *  it, never before it: a road that narrowed early would say to leave early. */
    const val SLIDE_FREEWAY_M = 80.0
    const val SLIDE_CITY_M = 40.0
    /** The line moves over to another lane over this. */
    const val SHIFT_FREEWAY_M = 150.0
    const val SHIFT_CITY_M = 60.0
    /** Where the drawing stops short of the junction, it narrows onto the line over this. */
    const val STOP_M = 70.0
    /** The spacing of the drawn points, meters. A line is averaged over three each way. */
    const val POINT_FREEWAY_M = 10.0
    const val POINT_CITY_M = 5.0
    /** A change of lanes within this of a side road is that road's. */
    const val SIDE_MATCH_M = 45.0
    /** The line between lanes that part is a block marking over this, meters before they part. */
    const val BLOCK_M = 300.0
    /** A side road is drawn this far, fading out over the last [SIDE_FADE_M]. */
    const val SIDE_M = 220.0
    const val SIDE_FADE_M = 120.0
    /** Past a crossing drawn whole the lanes end this far before the next corner, but run on at least
     *  this far. */
    const val TURN_CLEAR_M = 15.0
    const val TURN_LEAST_M = 45.0
    /** And the blue keeps the lane it turned into for this far. */
    const val TURN_HOLD_M = 30.0
    /** The lanes of a road are the ones at its stop line this far before a crossing drawn whole. */
    const val SETTLE_M = 25.0
    private const val SMOOTH = 3

    /** One cross-section: the road's two edges and the band's two, on the ground. */
    data class Section(
        val atM: Double,
        val left: LatLng, val right: LatLng,
        val bandLeft: LatLng, val bandRight: LatLng,
    )

    /** A line to draw, or a part of one, at [opacity]. */
    data class Stroke(val pts: List<LatLng>, val opacity: Double = 1.0)

    /** A surface between two lines of as many points, each pair at its opacity. */
    data class Ribbon(val left: List<LatLng>, val right: List<LatLng>, val opacity: List<Double>)

    /**
     * What the map draws: the road and band from section to section, the road's [edges], the
     * [laneLines] and the [blocks] (lane lines between lanes that part). [sides]: the roads that
     * leave or join, under the road. [green]: the lanes of the alternative route, on the road and
     * past the junction ([Alternative]).
     */
    data class Drawing(
        val sections: List<Section>,
        val edges: List<Stroke>,
        val laneLines: List<Stroke>,
        val blocks: List<Stroke> = emptyList(),
        val sides: List<Ribbon> = emptyList(),
        val green: List<Ribbon> = emptyList(),
    )

    /** Another route that parts from this one at the junction the drawing runs to: the lanes there
     *  that lead onto it ([step], flags as for that route), and its [line] from there on. */
    data class Alternative(val step: Maneuver, val line: List<LatLng>)

    /**
     * Lanes from [from] to [to] along the line, by their place across the road: a lane's place is
     * a whole number that stays with it. The road runs from place [l] to [r], the band from [bl]
     * to [br], the line down the middle of the lane at [arrow]. [gl] and [gr]: the alternative's
     * lanes, equal when there are none. [step]: a side road takes or brings the lanes that change
     * at [from], so the edges change there at once.
     */
    private class Cut(
        val from: Double, val to: Double, val l: Int, val r: Int, val bl: Int, val br: Int, val arrow: Int,
        val gl: Int, val gr: Int, val stepL: Boolean, val stepR: Boolean,
    )

    private class Raw(val from: Double, val to: Double, val count: Int, val first: Int, val last: Int, val arrow: Int, val green: IntRange?, val off: Pair<Int, Int>) {
        fun same(o: Raw) = off == o.off && count == o.count && first == o.first && last == o.last && arrow == o.arrow && green == o.green
    }

    /** A value that follows its target over [overM] after each change, or at once on a step. */
    private class Track(value: Double, private val usualM: Double) {
        private var overM = usualM
        private var a = value
        private var b = value
        private var at = Double.NEGATIVE_INFINITY
        fun to(target: Double, m: Double, step: Boolean, over: Double = usualM) {
            if (target == b) { if (step) { a = b; at = Double.NEGATIVE_INFINITY }; return }
            a = if (step) target else at(m)
            b = target
            at = m
            overM = over
        }
        fun at(m: Double): Double {
            if (at == Double.NEGATIVE_INFINITY) return b
            return a + (b - a) * eased((m - at) / overM)
        }
    }

    private fun eased(f: Double): Double { val t = f.coerceIn(0.0, 1.0); return t * t * (3 - 2 * t) }

    /** [lanes] opening from [from] over [overM] beside place [at], inside the lanes already marked
     *  for the exit on the [right] or the left, which move out for them. */
    private class Opening(val from: Double, val overM: Double, val at: Int, val lanes: Int, val right: Boolean) {
        /** How far the line at place [k] still is from it at [m]. */
        fun shift(k: Int, m: Double): Double = when {
            m < from -> 0.0
            right && k > at -> -lanes * (1 - eased((m - from) / overM))
            !right && k < at -> lanes * (1 - eased((m - from) / overM))
            else -> 0.0
        }
        fun moves(k: Int) = if (right) k > at else k < at
    }

    /** A junction the drawing runs through or to: where its [step] has it, and [m], the split itself
     *  where the map has the road not taken, which the step can sit a little off. */
    private class Node(val step: Int, val turnM: Double, val split: LaneProfile.SideRoad?) {
        val m: Double get() = split?.atM ?: turnM
    }

    /** Whether the map draws the lanes of step [m], [atM] along the route: at a fork, an exit or a
     *  keep, and at a real turn where the map has the lanes of the whole crossing. The lanes of one
     *  arm of a crossing without the rest of it read wrong, and there the card's arrows are enough. */
    private fun drawn(m: Maneuver, atM: Double, profile: LaneProfile?, dials: LaneAhead.Dials) =
        dials.atTurns || m.type !in CORNERS || (dials.crossings && m.type != ManeuverType.UTURN && profile?.crossingAt(atM) != null)

    /**
     * Whether the lanes of the junction just behind a car at [carM] are still drawn: it is less than
     * [PAST_M] past step [next] - 1, which had a lane decision. A step ends at the point where the
     * map splits the road, and the lanes part on the ground well after that.
     */
    fun passing(steps: List<Maneuver>, next: Int, carM: Double, toNextM: Double, profile: LaneProfile?, dials: LaneAhead.Dials): Boolean {
        val prev = steps.getOrNull(next - 1) ?: return false
        val m = carM + toNextM - prev.distanceMeters
        return dials.on && drawn(prev, m, profile, dials) && LaneAhead.decides(prev.lanes) && carM - m in -BEHIND_M..PAST_M - 1 && profile != null && hadLanes(profile, m, dials)
    }

    /** Whether the map has the lanes of the road up to a junction at [m], so they were drawn before it. */
    private fun hadLanes(profile: LaneProfile, m: Double, dials: LaneAhead.Dials): Boolean =
        (if (dials.merges) profile.settled else profile).let { p -> p.at(m - 1) != null && p.knownTo(maxOf(0.0, m - maxOf(dials.knownM, 1.0)), m, dials.knownM) }

    /**
     * The junctions to draw, in order: the one just passed while its road is still in the drawing
     * (its lanes are not the next one's), step [next] when it has advice, and with [chain] the ones
     * that follow it so closely that their lanes show right after it.
     */
    private fun nodes(
        length: Double, steps: List<Maneuver>, next: Int, carM: Double, toNextM: Double,
        profile: LaneProfile, known: List<LaneProfile.SideRoad>, dials: LaneAhead.Dials, chain: Boolean,
    ): List<Node> {
        val out = ArrayList<Node>()
        fun add(step: Int, turnM: Double) {
            val from = out.lastOrNull()?.m ?: Double.NEGATIVE_INFINITY
            val split = if (steps[step].type in CORNERS && profile.crossingAt(turnM) != null) null else known.filter { !it.joins && it.line.size > 1 && it.atM > from && abs(it.atM - turnM) <= SIDE_MATCH_M }
                .minByOrNull { abs(it.atM - turnM) }
            if ((split?.atM ?: turnM) > from) out += Node(step, turnM, split)
        }
        var at = carM + toNextM
        val prev = steps.getOrNull(next - 1)
        if (prev != null && drawn(prev, at - prev.distanceMeters, profile, dials) && LaneAhead.decides(prev.lanes)) {
            val m = at - prev.distanceMeters
            if (m > maxOf(0.0, carM - maxOf(BEHIND_M + SHIFT_FREEWAY_M, PAST_M)) && hadLanes(profile, m, dials)) add(next - 1, m)
        }
        if (!drawn(steps[next], at, profile, dials) || LaneAhead.advise(steps, next, toNextM, profile, carM, dials) == null) {
            return if (passing(steps, next, carM, toNextM, profile, dials)) out else emptyList()
        }
        add(next, minOf(at, length))
        var i = next
        while (chain && i + 1 < steps.size) {
            // Nothing past a junction this far off is on the screen yet.
            if (at - carM > LaneAhead.CHAIN_M) break
            val gap = steps[i].distanceMeters
            val m = steps[i + 1]
            if (!drawn(m, at + gap, profile, dials) || !LaneAhead.decides(m.lanes) || gap > LaneAhead.showM(m, profile, at + gap, dials)) break
            at += gap
            if (at > length) break
            add(++i, at)
        }
        return out
    }

    /**
     * The drawing for a car at [carM] meters along [line] ([cum] its cumulative meters), [toNextM]
     * before step [next] of [steps], or null when [LaneAhead] has no advice there and no junction was
     * just passed ([passing]). It runs on through junctions that follow closely. Where the map
     * stops giving a lane count, the drawing stops too. [alt]: an alternative route to show from
     * the same junction.
     */
    fun draw(
        line: List<LatLng>,
        cum: DoubleArray,
        steps: List<Maneuver>,
        next: Int,
        carM: Double,
        toNextM: Double,
        profile: LaneProfile?,
        dials: LaneAhead.Dials,
        alt: Alternative? = null,
    ): Drawing? {
        if (line.size < 2 || cum.size != line.size || profile == null) return null
        val profile = (if (dials.merges) profile.settled else profile).let { if (alt == null) it else LaneProfile(it.stretches, it.sideRoads, it.roads) }
        // A crossing drawn whole has its one-way streets already.
        val known = if (dials.sideRoads) profile.sideRoads.filter { r -> !dials.crossings || profile.crossings.none { abs(it.atM - r.atM) <= SIDE_MATCH_M } } else emptyList()
        val start = maxOf(0.0, carM - BEHIND_M)
        val nodes = nodes(cum.last(), steps, next, carM, toNextM, profile, known, dials, chain = alt == null)
        // The one ahead of the car, or the one just passed when nothing else is near.
        val main = nodes.firstOrNull { it.step == next } ?: nodes.lastOrNull() ?: return null
        val splits = nodes.mapNotNull { it.split }
        // By the kind of junction, not the speed, so braking for a turn does not change the size.
        val fast = LaneAhead.freewayJunction(steps[main.step], profile, main.turnM)
        val slide = if (fast) SLIDE_FREEWAY_M else SLIDE_CITY_M
        val shift = if (fast) SHIFT_FREEWAY_M else SHIFT_CITY_M

        // Lined up as this route's own lanes are, so the two never claim the same lane.
        val ways = alt?.let { it.copy(step = it.step.copy(type = steps[main.step].type)) }
        fun whole(node: Node) = dials.crossings && steps[node.step].type in CORNERS && profile.crossingAt(node.turnM) != null
        fun rawAt(node: Node, m: Double): Raw? {
            val to = maxOf(0.0, node.turnM - m)
            val a = LaneAhead.advise(steps, node.step, to, profile, m, dials) ?: return null
            val g = ways?.takeIf { node === main }?.let { LaneAhead.advise(listOf(it.step), 0, to, profile, m, dials)?.band }
            return Raw(m, m, a.now.size, a.band.first, a.band.last, a.arrow, g, profile.leavingBefore(m, node.turnM))
        }
        /** The lanes from [from] to [node], each run of the same ones; short of it where the map
         *  stops giving a count. */
        fun lanesTo(node: Node, from: Double): List<Raw> {
            val raw = ArrayList<Raw>()
            val known0 = rawAt(node, if (carM in from..node.m) minOf(carM, node.m - 0.01) else node.m - 1)
            var x = from
            while (x < node.m) {
                val to = minOf(node.m, if (x < carM && x + ADVICE_M > carM) maxOf(carM, x + 1.0) else x + ADVICE_M)
                // The first meters past a junction can still read as the road before it.
                val late = x == from && nodes.any { it.m == from } && profile.at(from - 1) === profile.at(from + 1)
                val a = rawAt(node, if (late) minOf(node.m - 1, from + SIDE_MATCH_M) else x) ?: (if (x < carM) known0 else null) ?: break
                val c = Raw(x, to, a.count, a.first, a.last, a.arrow, a.green, a.off)
                val last = raw.lastOrNull()
                if (last != null && last.same(c)) raw[raw.lastIndex] = Raw(last.from, to, c.count, c.first, c.last, c.arrow, c.green, c.off)
                else {
                    // A change is where the map has it, wherever the car was when this was worked out.
                    val began = profile.at(x)?.fromM?.takeIf { last != null && it > last.from && it < x && x - it <= ADVICE_M } ?: x
                    if (last != null) raw[raw.lastIndex] = Raw(last.from, began, last.count, last.first, last.last, last.arrow, last.green, last.off)
                    raw += Raw(began, to, c.count, c.first, c.last, c.arrow, c.green, c.off)
                }
                x = to
            }
            // The last meters can already read as the road taken, or the wider way into the split. Not
            // where the map has the whole crossing, and as many lanes at its stop line.
            val atLine = if (whole(node)) profile.crossingAt(node.turnM)?.let { it.arms[it.from].lanesIn } else null
            if (x >= node.m && raw.size > 1 && node.m - raw.last().from <= SIDE_MATCH_M && raw.last().count != atLine) {
                raw.removeAt(raw.lastIndex)
                raw[raw.lastIndex] = raw.last().let { Raw(it.from, node.m, it.count, it.first, it.last, it.arrow, it.green, it.off) }
            }
            return raw
        }
        // Worked out from further back than it is drawn: a lane that began just behind the car is
        // then drawn the same each time. Up to each junction in turn, as far as the map has the lanes.
        val runs = ArrayList<Pair<Node, List<Raw>>>()
        var x = maxOf(0.0, start - shift)
        for (node in nodes) {
            if (runs.isNotEmpty() && x < runs.last().first.m) break
            val raw = lanesTo(node, x)
            if (raw.isEmpty()) break
            runs += node to raw
            x = raw.last().to
            // Round a crossing the blue stays in its lane, and moves over for what follows after it.
            if (x >= node.m && whole(node)) nodes.firstOrNull { it.m > node.m }?.let { if (it.m - node.m > 2 * TURN_HOLD_M) x = node.m + TURN_HOLD_M }
        }
        if (runs.isEmpty() || x <= start && x < runs.last().first.m) return null
        val last = runs.last().first
        val junction = last.m
        val into = if (x >= junction) steps[last.step].lanes.count { it.valid } else 0
        // Past a crossing drawn whole the lanes stop before the next turn that has none to show.
        val whole = whole(last)
        val past = if (whole && steps.getOrNull(last.step + 1)?.type in CORNERS) (steps[last.step].distanceMeters - TURN_CLEAR_M).coerceIn(TURN_LEAST_M, PAST_M) else PAST_M
        val end = if (into > 0) minOf(cum.last(), junction + past) else x
        if (end <= maxOf(start, carM)) return null
        val sideRoads = known.filter { it.atM > runs[0].second[0].from && it.atM <= junction + SIDE_MATCH_M && it.line.size > 1 }

        // Each lane its place: a change adds or takes lanes at one edge, and the rest stay.
        val cuts = ArrayList<Cut>()
        val openings = ArrayList<Opening>()
        fun before(raw: List<Raw>, i: Int) = raw.getOrNull(i - 1)?.off ?: (0 to 0)
        /** The whole crossing at [node], where the map has it. */
        fun crossing(node: Node): Crossing? = if (whole(node)) profile.crossingAt(node.turnM) else null
        /** Past [node], onto the road taken: every lane of it is one to use, and the arrow keeps its
         *  place among them, from the side it was nearer to. */
        fun taken(node: Node, to: Double) {
            val c = cuts.last()
            val lanes = steps[node.step].lanes.count { it.valid }
            crossing(node)?.let { x ->
                // Every lane of the street taken, and the blue one the nearest to the side it turns to.
                val all = x.arms[x.onto].lanesOut
                val use = lanes.coerceIn(1, all)
                val left = LaneAhead.sideOf(steps[node.step]) == true
                val first = if (left) 0 else all - use
                val at = first + (if (left) c.arrow - c.bl else use - (c.br - c.arrow)).coerceIn(0, use - 1)
                val l = c.arrow - at
                cuts += Cut(node.m, to, l, l + all, l + first, l + first + use, c.arrow, l, l, true, true)
                return
            }
            val arrow = (if (c.arrow == c.br - 1) lanes - 1 else c.arrow - c.bl).coerceIn(0, lanes - 1)
            val l = c.arrow - arrow
            // The road not taken carries its own lanes on; with no such road they fall away.
            // Round a corner they would read as lanes that turn too, so there they end at the corner.
            val corner = steps[node.step].type in CORNERS
            cuts += Cut(node.m, to, l, l + lanes, l, l + lanes, c.arrow, l, l, corner || node.split?.right == false, corner || node.split?.right == true)
        }
        for ((ni, run) in runs.withIndex()) {
            val (node, raw) = run
            if (ni > 0) taken(runs[ni - 1].first, raw[0].from)
            val turnRight = LaneAhead.sideOf(steps[node.step]) != true
            // The lanes this junction adds open on the side of its turn lanes, whichever way the route goes.
            val opensRight = LaneAhead.opensLeft(steps[node.step].lanes)?.not() ?: turnRight
            for ((qi, q) in raw.withIndex()) {
                val p = cuts.lastOrNull()
                val d = if (p == null) 0 else q.count - (p.r - p.l)
                var from = q.from
                var l = p?.l ?: 0
                var step = false
                var right = opensRight
                // Lanes for a turn before the junction come and go at their own edge: a crossing on the
                // way can have them on both.
                val dl = if (p == null) 0 else q.off.first - before(raw, qi).first
                val dr = if (p == null) 0 else q.off.second - before(raw, qi).second
                val rest = d - dl - dr
                if (dl != 0 && dr != 0 && (d != 0 || rest == 0) && sideRoads.none { it !in splits && abs(it.atM - q.from) <= SIDE_MATCH_M }) {
                    l -= dl + (if (right) 0 else rest)
                } else if (d != 0) {
                    if (rest == 0) right = dl == 0
                    val own = sideRoads.filter { it !in splits && it.joins == (d > 0) && abs(it.atM - q.from) <= SIDE_MATCH_M }.minByOrNull { abs(it.atM - q.from) }
                    if (own != null) { from = own.atM.coerceIn(p!!.from, q.to); step = true; right = own.right }
                    else if (d > 0) sideRoads.firstOrNull { it !in splits && !it.joins && it.atM > q.from }?.let { right = it.right }
                    // Before a whole crossing a lane ends on the side that leaves the blue where it is.
                    if (own == null && d < 0 && whole(node) && p != null) {
                        fun moved(by: Int) = abs(p.l + by + q.last + 1 - p.br) + abs(p.l + by + q.first - p.bl)
                        right = if (moved(0) == moved(-d)) right else moved(0) < moved(-d)
                        // And it has ended at the stop line.
                        from = minOf(from, node.m - 2 * SETTLE_M).coerceAtLeast(minOf(from, p.from + 1))
                    }
                    if (!right) l -= d
                    // A lane more for an exit that has its lane: that one stays outside.
                    val exit = known.firstOrNull { it !in splits && !it.joins && it.atM > q.from && it.atM < node.m - SIDE_MATCH_M }
                    val exitLanes = when {
                        exit != null -> if (exit.right == right) exit.lanes else 0
                        right == turnRight -> steps[node.step].lanes.count { it.valid }
                        else -> LaneAhead.turnLanes(steps[node.step].lanes)?.let { (a, b) -> if (right) b else a } ?: 0
                    }
                    val had = if (d > 0 && own == null && (qi > 0 || q.from == 0.0)) profile.exitLanesAt(q.from, right, exitLanes) else 0
                    if (had > 0) {
                        val node = exit?.atM ?: node.m
                        openings += Opening(q.from, minOf(slide, maxOf(20.0, node - q.from)), if (right) p!!.r - had else p!!.l + had, d, right)
                    }
                }
                if (p != null && from != p.to) cuts[cuts.lastIndex] = Cut(p.from, from, p.l, p.r, p.bl, p.br, p.arrow, p.gl, p.gr, p.stepL, p.stepR)
                val g = q.green?.let { greens(it, q.first, q.last) }
                cuts += Cut(
                    from, q.to, l, l + q.count, l + q.first, l + q.last + 1, l + q.arrow,
                    l + (g?.first ?: 0), l + (g?.let { it.last + 1 } ?: 0), step && !right, step && right,
                )
            }
        }
        if (end > junction) taken(last, end)

        // Where things are, every few meters, and just before and after each step.
        val space = if (fast) POINT_FREEWAY_M else POINT_CITY_M
        val at = sortedSetOf<Double>()
        run { var m = start; while (m < end) { at += m; m += space }; at += end }
        val steps0 = cuts.filter { (it.stepL || it.stepR) && it.from > start + 0.1 && it.from < end - 0.1 }.map { it.from }
        for (m in steps0) { at.removeIf { abs(it - m) < 1.0 }; at += m - 0.05; at += m + 0.05 }
        val origin = RouteProjection.pointAt(line, cum, start)
        val g = Ground(origin)
        val path = Path(g, line, cum, start, end, space)

        // The crossings drawn whole. The route's own road stops at each and goes on past it.
        val crossings = runs.mapNotNull { (node, _) ->
            val x = crossing(node)?.takeIf { node.m in start + 1..end - 1 } ?: return@mapNotNull null
            val i = cuts.indexOfFirst { it.from == node.m && it !== cuts[0] }.takeIf { it > 0 } ?: return@mapNotNull null
            val lane = LANE_M * dials.bandScaleCity
            fun edges(c: Cut) = (c.l - c.arrow - 0.5) * lane to (c.r - c.arrow - 0.5) * lane
            CrossingBand(g, path, x, node.m, lane, edges(cuts[i - 1]), edges(cuts[i])).takeIf { it.fits }
        }
        for (x in crossings) for (m in listOf(x.stopM, x.goM)) if (m > start + 1 && m < end - 1) {
            at.removeIf { abs(it - m) < 1.0 && it !in steps0.flatMap { q -> listOf(q - 0.05, q + 0.05) } }; at += m - 0.05; at += m + 0.05
        }
        fun crossed(m: Double) = crossings.any { m > it.stopM && m < it.goM }
        val s = at.filter { it in start..end }.toDoubleArray()
        val n = s.size
        if (n < 2) return null
        // Just before and just after a step are one place on the ground, so no seam shows there.
        val on = DoubleArray(n) { i -> steps0.firstOrNull { abs(it - s[i]) < 0.06 } ?: s[i] }

        // Narrow to one lane's true size where the band stops.
        val scale = if (fast) dials.bandScale else dials.bandScaleCity
        val narrowFrom = if (into > 0) if (!whole) junction + slide else if (past < PAST_M) end else end - STOP_M else maxOf(carM, end - STOP_M)
        fun narrowed(m: Double) = if (m <= narrowFrom || end <= narrowFrom) 0.0 else (m - narrowFrom) / (end - narrowFrom)
        fun laneM(m: Double): Double = LANE_M * (scale + (1.0 - scale) * narrowed(m))

        // The places of the edges, the band and the line at every point.
        val c0 = cuts[0]
        val tl = Track(c0.l.toDouble(), slide); val tr = Track(c0.r.toDouble(), slide)
        val tbl = Track(c0.bl.toDouble(), slide); val tbr = Track(c0.br.toDouble(), slide)
        val tgl = Track(c0.gl.toDouble(), slide); val tgr = Track(c0.gr.toDouble(), slide)
        val ta = Track(c0.arrow + 0.5, shift)
        class At(val l: Double, val r: Double, val bl: Double, val br: Double, val gl: Double, val gr: Double, val line: Double)
        var ci = 0
        fun place(m: Double): At {
            while (ci < cuts.lastIndex && m >= cuts[ci + 1].from) {
                ci++
                val c = cuts[ci]; val p = cuts[ci - 1]
                val o = openings.firstOrNull { it.from == c.from }
                val over = o?.overM ?: runs.firstOrNull { it.first.m > c.from }?.first?.takeIf { whole(it) }?.let { (it.m - SETTLE_M - c.from).coerceIn(10.0, slide) } ?: slide
                tl.to(c.l.toDouble(), c.from, c.stepL, over); tr.to(c.r.toDouble(), c.from, c.stepR, over)
                // A band at the road's edge goes with that edge. Green lanes end at the split.
                tbl.to(c.bl.toDouble(), c.from, c.stepL && c.bl == c.l, over); tbr.to(c.br.toDouble(), c.from, c.stepR && c.br == c.r, over)
                val off = c.gl == c.gr || p.gl == p.gr
                tgl.to(c.gl.toDouble(), c.from, off || c.stepL, over); tgr.to(c.gr.toDouble(), c.from, off || c.stepR, over)
                // The line in a lane that moves out goes with it.
                ta.to(c.arrow + 0.5, c.from, false, if (o != null && c.arrow != p.arrow) over else shift)
            }
            val l = tl.at(m); val r = tr.at(m)
            return At(l, r, tbl.at(m).coerceIn(l, r), tbr.at(m).coerceIn(l, r), tgl.at(m).coerceIn(l, r), tgr.at(m).coerceIn(l, r), ta.at(m))
        }
        val places = Array(n) { i -> place(s[i]) }
        fun cutAt(m: Double) = cuts.last { it.from <= m || it === c0 }
        /** A place's distance right of the line at point [i], meters. */
        fun off(i: Int, place: Double): Double {
            val t = narrowed(s[i])
            val p = places[i]
            val mid = (p.bl + p.br) / 2
            // Where it narrows, the band centers on the line and what is left beside it goes.
            val o = place - p.line
            return laneM(s[i]) * (o + ((place.coerceIn(p.bl, p.br) - mid) - o) * t)
        }

        val el = path.side(on) { off(it, places[it].l) }; val er = path.side(on) { off(it, places[it].r) }
        val bl = path.side(on) { off(it, places[it].bl) }; val br = path.side(on) { off(it, places[it].br) }
        // On a crossing only the band is the route's own.
        val sections = (0 until n).map { if (crossed(s[it])) Section(s[it], g.at(bl[it]), g.at(br[it]), g.at(bl[it]), g.at(br[it])) else Section(s[it], g.at(el[it]), g.at(er[it]), g.at(bl[it]), g.at(br[it])) }

        /** The runs of points where [on] holds, broken at the [breaks]. */
        fun runs(breaks: List<Double>, on: (Int) -> Boolean): List<IntRange> {
            val out = ArrayList<IntRange>()
            var from = -1
            for (i in 0 until n) {
                val cut = i > 0 && breaks.any { it > s[i - 1] && it <= s[i] }
                if (from >= 0 && (cut || !on(i))) { if (i - 1 > from) out += from until i; from = -1 }
                if (from < 0 && on(i)) from = i
            }
            if (from in 0 until n - 1) out += from until n
            return out
        }
        val edges = ArrayList<Stroke>()
        runs(cuts.filter { it.stepL }.map { it.from }) { !crossed(s[it]) }.mapTo(edges) { r -> Stroke(r.map { g.at(el[it]) }) }
        runs(cuts.filter { it.stepR }.map { it.from }) { !crossed(s[it]) }.mapTo(edges) { r -> Stroke(r.map { g.at(er[it]) }) }

        // Lanes that part: the place of the line between them, and where.
        val parts = ArrayList<Pair<Int, Double>>()
        for (i in 1 until cuts.size) {
            val p = cuts[i - 1]; val c = cuts[i]
            if (crossed(c.from)) continue
            val taken = nodes.any { it.m == c.from && c.from > p.from && (c.bl == c.l && c.br == c.r) }
            if ((c.stepR || (taken && c.r < p.r)) && c.r < p.r) parts += c.r to c.from
            if ((c.stepL || (taken && c.l > p.l)) && c.l > p.l) parts += c.l to c.from
        }
        val lines = ArrayList<Stroke>()
        val blocks = ArrayList<Stroke>()
        for (k in cuts.minOf { it.l } + 1 until cuts.maxOf { it.r }) {
            val pos = { i: Int -> k + openings.sumOf { it.shift(k, s[i]) } }
            val edge = { i: Int -> places[i].l < pos(i) - EDGE && places[i].r > pos(i) + EDGE && s[i] <= narrowFrom && !crossed(s[i]) }
            val part = { i: Int -> parts.any { (q, m) -> q == k && s[i] <= m && s[i] >= m - BLOCK_M } }
            val starts = openings.filter { it.moves(k) }.map { it.from } + parts.filter { it.first == k }.flatMap { listOf(it.second - BLOCK_M, it.second) }
            val p = lazy { path.side(on) { off(it, pos(it)) } }
            runs(starts) { edge(it) && !part(it) }.mapTo(lines) { r -> Stroke(r.map { g.at(p.value[it]) }) }
            runs(starts) { edge(it) && part(it) }.mapTo(blocks) { r -> Stroke(r.map { g.at(p.value[it]) }) }
        }

        // The side roads, each from the lanes it takes or brings. Under the road, so one that
        // shares a lane with it comes out from beneath its edge.
        val sides = ArrayList<Ribbon>()
        val green = ArrayList<Ribbon>()
        /** Whether [q] is on the road: between its edges at the nearest point. */
        fun onRoad(q: DoubleArray): Boolean {
            val i = path.nearest(s, q)
            val o = path.across(s[i], q)
            return path.along(s[i], q).let { abs(it) <= space } && o > off(i, places[i].l) + 0.3 && o < off(i, places[i].r) - 0.3
        }
        fun side(nodeM: Double, out: List<LatLng>, joins: Boolean, l: Int, r: Int, into: MutableList<Ribbon>) {
            val ontoLine = into === green
            val side = Path(g, out, RouteProjection.cumulative(out), 0.0, minOf(SIDE_M, RouteProjection.cumulative(out).last()), space)
            val t = DoubleArray((side.length / space).toInt() + 1) { it * space }
            if (t.size < 2) return
            val k = s.indices.minByOrNull { abs(s[it] - nodeM) } ?: return
            val node = path.at(nodeM.coerceIn(start, end))
            val lane = laneM(nodeM)
            // It sets off square to the route's road, so its edges begin on the road's own.
            val square = path.normal(nodeM.coerceIn(start, end)).let { if (joins) doubleArrayOf(-it[0], -it[1]) else it }
            val turned = { i: Int ->
                val f = (1 - t[i] / SQUARE_M).coerceAtLeast(0.0); val u = side.normal(t[i])
                val ux = u[0] * (1 - f) + square[0] * f; val uy = u[1] * (1 - f) + square[1] * f; val len = hypot(ux, uy)
                if (len > 1e-6) doubleArrayOf(ux / len, uy / len) else u
            }
            // Its line begins on the route's line, whatever the map has there, and is its own soon after.
            val gapX = if (nodeM in start..end) node[0] - side.at(0.0)[0] else 0.0
            val gapY = if (nodeM in start..end) node[1] - side.at(0.0)[1] else 0.0
            fun lineAt(d: Double): Double { // the road moves over as the line changes lanes, and this with it
                val m = if (joins) nodeM - d else nodeM + d
                // A road that parts at a junction keeps to its own line from there.
                val upTo = nodes.firstOrNull { it.m >= nodeM - 1e-6 }?.m ?: junction
                val i = s.indices.minByOrNull { abs(s[it] - m.coerceIn(start, maxOf(start, upTo))) } ?: k
                return places[i].line
            }
            /** How far the alternative's lanes have closed onto its line at [d]. */
            fun closed(d: Double) = if (ontoLine) ((d - ALONE_M) / (side.length - ALONE_M)).coerceIn(0.0, 1.0) else 0.0
            fun edge(place: Double): List<DoubleArray> = side.side(t, turned) { i ->
                val wide = (place - lineAt(t[i])) * lane * (if (joins) -1 else 1)
                val onLine = LANE_M * ((place - l) / (r - l) - 0.5)
                wide + (onLine - wide) * closed(t[i])
            }
                .mapIndexed { i, q -> val f = (1 - t[i] / 100.0).coerceAtLeast(0.0); doubleArrayOf(q[0] + gapX * f, q[1] + gapY * f) }
            val fadeFrom = side.length - SIDE_FADE_M
            val o = t.map { if (ontoLine) 1.0 else (1 - (it - fadeFrom) / SIDE_FADE_M).coerceIn(0.0, 1.0) }
            val le = edge(l.toDouble()); val re = edge(r.toDouble())
            into += Ribbon(le.map(g::at), re.map(g::at), o)
            fun strokes(e: List<DoubleArray>, to: MutableList<Stroke>) {
                for (i in 0 until e.size - 1) if (!onRoad(e[i]) && !onRoad(e[i + 1])) {
                    val last = to.lastOrNull()
                    val q = Math.round(o[i] * 10) / 10.0
                    if (last != null && last.opacity == q && last.pts.last() == g.at(e[i])) to[to.lastIndex] = Stroke(last.pts + g.at(e[i + 1]), q)
                    else to += Stroke(listOf(g.at(e[i]), g.at(e[i + 1])), q)
                }
            }
            strokes(le, edges); strokes(re, edges)
            for (b in l + 1 until r) strokes(edge(b.toDouble()).filterIndexed { i, _ -> closed(t[i]) < 0.1 }, lines)
        }
        for (sd in sideRoads) {
            val m = sd.atM
            if (m < start - SIDE_M || m > end || (sd.joins && m < start)) continue
            val after = cuts.indexOfFirst { abs(it.from - m) < 1e-6 && it !== c0 }
            val c = cutAt(m - 0.1)
            val wide = if (sd.joins && after > 0) cuts[after] else c
            val moved = if (after > 0) (if (sd.right) abs(cuts[after].r - cuts[after - 1].r) else abs(cuts[after].l - cuts[after - 1].l)) else 0
            val lanes = (if (sd.lanes > 0) sd.lanes else maxOf(1, moved)).coerceAtMost(wide.r - wide.l)
            if (sd.right) side(m, sd.line, sd.joins, wide.r - lanes, wide.r, if (sd === main.split && alt != null) green else sides)
            else side(m, sd.line, sd.joins, wide.l, wide.l + lanes, if (sd === main.split && alt != null) green else sides)
        }
        for (x in crossings) x.draw(start, end, space, { m -> s.indices.minByOrNull { abs(s[it] - m) }!!.let { off(it, places[it].l) to off(it, places[it].r) } }, sides, edges, lines)
        // The alternative's lanes on the road, and where the map has no such road, along its own line.
        runs(steps0) { places[it].gr - places[it].gl > EDGE && s[it] <= main.m }.forEach { r ->
            val a = path.side(on) { off(it, places[it].gl) }; val b = path.side(on) { off(it, places[it].gr) }
            green += Ribbon(r.map { g.at(a[it]) }, r.map { g.at(b[it]) }, r.map { 1.0 })
        }
        val lastRoad = cutAt(main.m - 0.1)
        if (alt != null && main.split == null && end > main.m && alt.line.size > 1 && lastRoad.gr > lastRoad.gl) {
            side(main.m, alt.line, false, lastRoad.gl, lastRoad.gr, green)
        }
        return Drawing(sections, edges, lines, blocks, sides, green)
    }

    /** The lanes of [alt] that are not among [first] to [last], the ones to use; null for none. */
    private fun greens(alt: IntRange, first: Int, last: Int): IntRange? = when {
        alt.last > last -> maxOf(alt.first, last + 1)..alt.last
        alt.first < first -> alt.first..minOf(alt.last, first - 1)
        else -> null
    }

    /**
     * The step to draw lanes for where this route goes straight on and the alternative leaves with
     * [other]: its lanes the other way around. A lane the junction marks for both ways is for both.
     */
    fun goingOn(other: Maneuver): Maneuver {
        val left = LaneAhead.sideOf(other) ?: false
        return other.copy(
            type = if (left) ManeuverType.KEEP_RIGHT else ManeuverType.KEEP_LEFT,
            lanes = other.lanes.map { Lane(it.indications, !it.valid || "straight" in it.indications) },
        )
    }

    private val CORNERS = setOf(
        ManeuverType.TURN_LEFT, ManeuverType.TURN_RIGHT, ManeuverType.SHARP_LEFT, ManeuverType.SHARP_RIGHT, ManeuverType.UTURN,
    )
    private const val EDGE = 0.05
    private const val SQUARE_M = 60.0
    private const val ALONE_M = 100.0

    /** Meters east and north of [origin], and back. */
    internal class Ground(val origin: LatLng) {
        private val mLat = 111_320.0
        private val mLng = mLat * cos(Math.toRadians(origin.lat))
        fun of(p: LatLng) = doubleArrayOf((p.lng - origin.lng) * mLng, (p.lat - origin.lat) * mLat)
        fun at(q: DoubleArray) = LatLng(origin.lat + q[1] / mLat, origin.lng + q[0] / mLng)
    }

    /** A line from [from] to [to] meters along it, its bends eased over a few points. */
    internal class Path(g: Ground, line: List<LatLng>, cum: DoubleArray, private val from: Double, to: Double, private val space: Double) {
        val length = to - from
        private val n = maxOf(2, kotlin.math.ceil(length / space).toInt() + 1)
        private val xs: DoubleArray
        private val ys: DoubleArray
        init {
            val p = Array(n) { g.of(RouteProjection.pointAt(line, cum, minOf(to, from + it * space))) }
            xs = smooth(DoubleArray(n) { p[it][0] }); ys = smooth(DoubleArray(n) { p[it][1] })
        }
        fun at(m: Double): DoubleArray {
            val f = ((m - from) / space).coerceIn(0.0, (n - 1).toDouble())
            val i = minOf(n - 2, f.toInt())
            return doubleArrayOf(xs[i] + (xs[i + 1] - xs[i]) * (f - i), ys[i] + (ys[i + 1] - ys[i]) * (f - i))
        }
        /** The right-hand normal at [m]. */
        fun normal(m: Double): DoubleArray {
            val a = at(m - space); val b = at(m + space)
            val dx = b[0] - a[0]; val dy = b[1] - a[1]
            val len = hypot(dx, dy)
            return if (len > 1e-6) doubleArrayOf(dy / len, -dx / len) else doubleArrayOf(0.0, 0.0)
        }
        /** The points [off] meters right of the line at each of [s]; one that would run backward,
         *  inside a bend tighter than the offset, stays where the last one was. */
        fun side(s: DoubleArray, normal: (Int) -> DoubleArray = { normal(s[it]) }, off: (Int) -> Double): List<DoubleArray> {
            var last: DoubleArray? = null
            return s.indices.map { i ->
                val c = at(s[i]); val u = normal(i); val o = off(i)
                val q = doubleArrayOf(c[0] + u[0] * o, c[1] + u[1] * o)
                val p = last
                if (p == null || (q[0] - p[0]) * -u[1] + (q[1] - p[1]) * u[0] >= -1e-3) last = q
                last!!
            }
        }
        fun across(m: Double, q: DoubleArray): Double { val c = at(m); val u = normal(m); return (q[0] - c[0]) * u[0] + (q[1] - c[1]) * u[1] }
        fun along(m: Double, q: DoubleArray): Double { val c = at(m); val u = normal(m); return (q[0] - c[0]) * -u[1] + (q[1] - c[1]) * u[0] }
        fun nearest(s: DoubleArray, q: DoubleArray): Int = s.indices.minByOrNull { val c = at(s[it]); hypot(q[0] - c[0], q[1] - c[1]) } ?: 0
    }

    /** Each value averaged with its neighbors, nearer ones weighing more; the ends stay put. */
    private fun smooth(v: DoubleArray): DoubleArray = DoubleArray(v.size) { i ->
        val r = minOf(SMOOTH, i, v.size - 1 - i)
        var sum = 0.0; var w = 0.0
        for (d in -r..r) { val k = (r + 1 - abs(d)).toDouble(); sum += v[i + d] * k; w += k }
        sum / w
    }
}
