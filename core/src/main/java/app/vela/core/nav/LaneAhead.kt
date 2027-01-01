package app.vela.core.nav

import app.vela.core.model.Lane
import app.vela.core.model.ManeuverType
import app.vela.core.model.Maneuver
import app.vela.core.model.distanceTo

/**
 * Lane guidance for the road under the car (SPEC 10.2, Lanes ahead). The lanes a junction gives
 * ([Maneuver.lanes]) are the lanes just before it. Shown early, an exit lane that only begins near
 * the exit reads as "turn here", and a driver leaves too soon. So the row shown is the road the
 * car is on now: its lane count and markings, each lane marked [State.USE] where it leads into the
 * junction's usable lanes, [State.OK] where it is one lane change off and there is still room for
 * that, and [State.AWAY] otherwise. The phone cannot see which lane the car is in, so nothing here
 * says "move left": it says which lanes are right.
 *
 * The road's lanes come from a [LaneProfile] (the offline region's `lanes` and `turn:lanes`). Where
 * the map gives no lane count there is no advice: a guessed row would send a driver to a lane that
 * is not there.
 *
 * Two lane decisions closer than [Dials.chainM] (an exit, then a keep on the ramp) give a step for
 * each, so the driver is already on the side the second one wants.
 */
object LaneAhead {
    enum class State { USE, OK, AWAY }

    /** One row of lanes, left to right: each lane's arrows (OSRM indications) and its state. */
    data class Row(val arrows: List<List<String>>, val states: List<State>) {
        val size get() = arrows.size
    }

    /** A later decision's lanes, [inM] meters ahead of the car, the [step] index it belongs to. */
    data class Stage(val step: Int, val inM: Double, val row: Row)

    /**
     * [now]: the road under the car. [okUntilM]: meters until an [State.OK] lane must have been
     * left (null when no lane is OK). [stages]: the decisions ahead in order, the first being the
     * next maneuver's junction; one stage alone is the preview of that junction. [band]: the lanes
     * of [now] to paint on the map, first and last index. [arrow]: the one of them the car's arrow
     * is drawn in ([arrowLane]). The turn card's row is [LanesShown]'s.
     */
    data class Advice(
        val now: Row,
        val okUntilM: Double?,
        val stages: List<Stage>,
        val band: IntRange,
        val arrow: Int,
        val freeway: Boolean,
    )

    /** Thresholds, each a tuning dial (SPEC 11.5). */
    data class Dials(
        val on: Boolean = true,
        val cityM: Double = CITY_M,
        val freewayM: Double = FREEWAY_M,
        val okMinFreewayM: Double = OK_MIN_FREEWAY_M,
        val okMinCityM: Double = OK_MIN_CITY_M,
        val chainM: Double = CHAIN_M,
        val bandScale: Double = BAND_SCALE,
        val bandScaleCity: Double = BAND_SCALE_CITY,
        val bandZoom: Double = BAND_ZOOM,
        val bandZoomM: Double = BAND_ZOOM_M,
        val bandOut: Double = BAND_OUT,
        val bandOutM: Double = BAND_OUT_M,
        val sideRoads: Boolean = true,
        /** Draw the lanes on the map before a real turn too, not only before a fork or an exit. */
        val atTurns: Boolean = false,
        /** Draw the whole crossing before a turn where the map has the lanes of all its streets. */
        val crossings: Boolean = true,
        /** On a ramp, line the lanes up with the road it joins, and draw them from [mergeM] before that. */
        val merges: Boolean = true,
        val mergeM: Double = MERGE_M,
        /** The map draws the lanes only where it has them for at least this far up to the junction. */
        val knownM: Double = KNOWN_M,
        /** The card shows the lanes of the junctions the route goes straight past too. */
        val passes: Boolean = true,
    ) {
        companion object {
            fun current(): Dials {
                val c = app.vela.core.config.CalibrationStore.latest
                return Dials(
                    on = c.tune("lanesNow", 1.0) >= 0.5,
                    cityM = c.tune("lanesNowCityM", CITY_M).coerceIn(50.0, 1500.0),
                    freewayM = c.tune("lanesNowFreewayM", FREEWAY_M).coerceIn(300.0, 5000.0),
                    okMinFreewayM = c.tune("lanesOkMinFreewayM", OK_MIN_FREEWAY_M).coerceIn(100.0, 3000.0),
                    okMinCityM = c.tune("lanesOkMinCityM", OK_MIN_CITY_M).coerceIn(20.0, 500.0),
                    chainM = c.tune("lanesChainM", CHAIN_M).coerceIn(100.0, 3000.0),
                    bandScale = c.tune("lanesBandScale", BAND_SCALE).coerceIn(1.0, 6.0),
                    bandScaleCity = c.tune("lanesBandScaleCity", BAND_SCALE_CITY).coerceIn(1.0, 6.0),
                    bandZoom = c.tune("lanesBandZoom", BAND_ZOOM).coerceIn(0.0, 2.0),
                    bandZoomM = c.tune("lanesBandZoomM", BAND_ZOOM_M).coerceIn(0.0, 2000.0),
                    bandOut = c.tune("lanesBandOut", BAND_OUT).coerceIn(0.0, 2.0),
                    bandOutM = c.tune("lanesBandOutM", BAND_OUT_M).coerceIn(0.0, 3000.0),
                    sideRoads = c.tune("lanesSideRoads", 1.0) >= 0.5,
                    atTurns = c.tune("lanesAtTurns", 0.0) >= 0.5,
                    crossings = c.tune("lanesCrossings", 1.0) >= 0.5,
                    merges = c.tune("lanesMerges", 1.0) >= 0.5,
                    mergeM = c.tune("lanesMergeM", MERGE_M).coerceIn(50.0, 2000.0),
                    knownM = c.tune("lanesKnownM", KNOWN_M).coerceIn(0.0, 1000.0),
                    passes = c.tune("lanesPasses", 1.0) >= 0.5,
                )
            }
        }
    }

    /** Lanes show this far before a city junction. */
    const val CITY_M = 500.0
    /** And this far before a freeway junction. By distance alone: with the speed in it the lanes
     *  came and went as the car sped up and slowed down. */
    const val FREEWAY_M = 2000.0
    /** A lane one change off counts as fine until this far before the junction. */
    const val OK_MIN_FREEWAY_M = 800.0
    const val OK_MIN_CITY_M = 100.0
    /** Two lane decisions closer than this are shown as steps. */
    const val CHAIN_M = 1000.0
    /** How many times their true width the map draws the lanes, before a freeway and a city junction. */
    const val BAND_SCALE = 4.0
    const val BAND_SCALE_CITY = 2.0
    /** The drive camera comes this many zoom levels closer, this far before the junction. */
    const val BAND_ZOOM = 0.5
    const val BAND_ZOOM_M = 300.0
    /** Farther off than [BAND_OUT_M] it stays this many levels back instead, so the split is on
     *  screen from there on. */
    const val BAND_OUT = 0.45
    const val BAND_OUT_M = 640.0
    /** On a ramp the lanes show from this far before the road it joins. */
    const val MERGE_M = 250.0
    /** The lanes after a merge are read this far past it. */
    private const val MERGED_M = 45.0
    /** The least length of road with known lanes the map draws them for. */
    const val KNOWN_M = 150.0

    /**
     * Zoom levels the drive camera adds to its own while the lanes are drawn, [toM] meters before
     * the junction: [Dials.bandOut] back from [Dials.bandOutM] on out, [Dials.bandZoom] closer from
     * [Dials.bandZoomM] on in, and evenly from one to the other between them, which keeps the split
     * about where it is on the screen.
     */
    fun zoomStep(toM: Double, dials: Dials): Double = when {
        toM <= dials.bandZoomM -> dials.bandZoom
        toM >= dials.bandOutM -> -dials.bandOut
        else -> dials.bandZoom - (dials.bandZoom + dials.bandOut) * (toM - dials.bandZoomM) / (dials.bandOutM - dials.bandZoomM)
    }

    internal val FREEWAY_TYPES = setOf(
        ManeuverType.RAMP_LEFT, ManeuverType.RAMP_RIGHT, ManeuverType.FORK_LEFT, ManeuverType.FORK_RIGHT,
        ManeuverType.KEEP_LEFT, ManeuverType.KEEP_RIGHT, ManeuverType.MERGE,
    )
    private val LEFT_TYPES = setOf(
        ManeuverType.TURN_LEFT, ManeuverType.SLIGHT_LEFT, ManeuverType.SHARP_LEFT, ManeuverType.RAMP_LEFT,
        ManeuverType.FORK_LEFT, ManeuverType.KEEP_LEFT, ManeuverType.UTURN,
    )
    private val RIGHT_TYPES = setOf(
        ManeuverType.TURN_RIGHT, ManeuverType.SLIGHT_RIGHT, ManeuverType.SHARP_RIGHT, ManeuverType.RAMP_RIGHT,
        ManeuverType.FORK_RIGHT, ManeuverType.KEEP_RIGHT,
    )

    /**
     * Whether step [m], [atM] meters along the route, is a freeway junction: a ramp, a fork, a keep
     * or a merge, on a fast road ([LaneProfile.Road]). A street that forks at 50 km/h has the same
     * steps and is a city junction. Where the map does not say what road it is, the step decides.
     */
    internal fun freewayJunction(m: Maneuver, profile: LaneProfile?, atM: Double?): Boolean =
        m.type in FREEWAY_TYPES && (atM?.let { profile?.roadBefore(it) } != LaneProfile.Road.OTHER)

    /** Whether [lanes] say anything: two or more, at least one usable and at least one not. */
    fun decides(lanes: List<Lane>): Boolean = lanes.size >= 2 && lanes.any { it.valid } && lanes.any { !it.valid }

    /** How far before step [m], [atM] along the route, its lanes show. */
    internal fun showM(m: Maneuver, profile: LaneProfile?, atM: Double?, dials: Dials): Double =
        if (freewayJunction(m, profile, atM)) dials.freewayM else dials.cityM

    /**
     * The advice for a car [toNextM] meters before step [next] of [steps], or null
     * when there is nothing to show: the dial is off, step [next] has no lane decision, it is still
     * further than the show distance, or the map lacks the lanes of some of the road from the car to
     * the junction ([LaneProfile.knownTo]): lanes that stop on the way there, or show for a moment
     * between two gaps, say less than none. [profile] gives the road's own lanes by meters along
     * [steps] (step 0 at 0), [carM] is the car's position on that scale.
     */
    fun advise(
        steps: List<Maneuver>,
        next: Int,
        toNextM: Double,
        profile: LaneProfile? = null,
        carM: Double? = null,
        dials: Dials = Dials.current(),
    ): Advice? {
        if (!dials.on) return null
        val first = steps.getOrNull(next) ?: return null
        if (!decides(first.lanes)) return null
        val freeway = freewayJunction(first, profile, carM?.plus(toNextM))
        if (toNextM > showM(first, profile, carM?.plus(toNextM), dials)) return null
        if (profile == null || carM == null) return null
        val profile = if (dials.merges) profile.settled else profile
        val stretch = profile.at(carM) ?: return null
        if (!profile.knownTo(carM, carM + toNextM, dials.knownM)) return null
        val side = sideOf(first)
        // The roads that still join on the side away from the junction's: their lanes come in there.
        val joins = if (!dials.merges || side == null) emptyList()
            else profile.sideRoads.filter { it.joins && it.right == side && it.atM > carM && it.atM + MERGED_M < carM + toNextM }
        // On a ramp, a wide road still to be joined: its lanes mean nothing until it is alongside.
        if (joins.lastOrNull { it.lanes >= stretch.count }?.let { it.atM - carM > dials.mergeM } == true) return null

        // The decisions after this one that follow closely, each with its distance from the car.
        val stages = mutableListOf(Stage(next, toNextM, junctionRow(first.lanes)))
        var at = toNextM
        var i = next
        while (i + 1 < steps.size) {
            val gap = steps[i].distanceMeters
            val m = steps[i + 1]
            if (gap >= dials.chainM || !decides(m.lanes)) break
            at += gap
            i++
            stages += Stage(i, at, junctionRow(m.lanes))
        }

        val arrows = stretch.turns?.takeIf { it.size == stretch.count } ?: List(stretch.count) { listOf("straight") }
        // Lanes that turn off before this junction are out, and the rest line up without them.
        val (offLeft, offRight) = profile.leavingBefore(carM, carM + toNextM)
        val on = statesFor(arrows.subList(offLeft, arrows.size - offRight), first.lanes, side, toNextM, okMin(freeway, dials))
        val now = joins.firstOrNull()?.let { merged(steps, next, toNextM, profile, carM, dials, it, arrows, side == true) }
            ?: Row(arrows, List(offLeft) { State.AWAY } + on.states + List(offRight) { State.AWAY })
        val okUntil = if (now.states.any { it == State.OK }) toNextM - okMin(freeway, dials) else null
        val use = now.states.indices.filter { now.states[it] == State.USE }.ifEmpty { return null }
        // A single junction whose lanes look the same as the road now needs no preview.
        val shown = if (stages.size == 1 && stages[0].row.arrows == now.arrows) emptyList() else stages
        return Advice(now, okUntil, shown, use.first()..use.last(), arrowLane(steps, next, use, stretch.leftSide, dials) { m, gap -> freewayJunction(m, profile, carM + toNextM + gap) }, freeway)
    }

    /**
     * The row of a road with lanes [arrows] that [join] adds lanes to on the way: as they are
     * once it has, without the ones it brings at the far side. Null when it adds none.
     */
    private fun merged(
        steps: List<Maneuver>, next: Int, toNextM: Double, profile: LaneProfile, carM: Double, dials: Dials,
        join: LaneProfile.SideRoad, arrows: List<List<String>>, left: Boolean,
    ): Row? {
        val past = join.atM + MERGED_M - carM
        val after = advise(steps, next, toNextM - past, profile, carM + past, dials)?.now ?: return null
        if (after.size <= arrows.size) return null
        val own = if (join.right) after.states.take(arrows.size) else after.states.takeLast(arrows.size)
        if (State.USE in own) return Row(arrows, own)
        return Row(arrows, own.mapIndexed { j, s -> if (j == (if (left) 0 else own.lastIndex)) State.USE else s })
    }

    /**
     * Which of the usable lanes [use] the car's arrow is drawn in: the one at the side the next
     * maneuver after step [next] leaves by, when that comes soon enough to matter, so one lane
     * does for both. With none coming up, the slow lane: the rightmost, or the leftmost where
     * traffic drives on the left ([leftSide]).
     */
    internal fun arrowLane(steps: List<Maneuver>, next: Int, use: List<Int>, leftSide: Boolean, dials: Dials,
        freeway: (Maneuver, Double) -> Boolean = { m, _ -> m.type in FREEWAY_TYPES },
    ): Int {
        var gap = 0.0
        for (i in next until steps.lastIndex) {
            gap += steps[i].distanceMeters
            val m = steps[i + 1]
            if (gap > dials.freewayM) break
            val left = sideOf(m) ?: continue // straight on: look past it
            val soon = if (freeway(m, gap)) dials.freewayM else dials.chainM
            if (gap > soon) break
            return if (left) use.first() else use.last()
        }
        return if (leftSide) use.first() else use.last()
    }

    private fun okMin(freeway: Boolean, d: Dials) = if (freeway) d.okMinFreewayM else d.okMinCityM

    /** A junction's own lanes: usable ones [State.USE], the rest [State.AWAY]. */
    fun junctionRow(lanes: List<Lane>): Row =
        Row(lanes.map { it.indications.ifEmpty { listOf("straight") } }, lanes.map { if (it.valid) State.USE else State.AWAY })

    /** Which edge the maneuver leaves by, or null for neither (straight on, a middle split). */
    internal fun sideOf(m: Maneuver): Boolean? {
        if (m.type in LEFT_TYPES) return true
        if (m.type in RIGHT_TYPES) return false
        val valid = m.lanes.indices.filter { m.lanes[it].valid }
        return when {
            valid.isEmpty() -> null
            valid.first() == 0 && valid.last() < m.lanes.lastIndex -> true
            valid.last() == m.lanes.lastIndex && valid.first() > 0 -> false
            else -> null
        }
    }

    /** How many lanes of [lanes] from the left and from the right edge are for turning that way
     *  only, null when there is none between them. */
    internal fun turnLanes(lanes: List<Lane>): Pair<Int, Int>? {
        fun only(l: List<Lane>, side: String) = l.takeWhile { a -> a.indications.isNotEmpty() && a.indications.all { side in it } }.size
        val l = only(lanes, "left")
        val r = only(lanes.asReversed(), "right")
        return if (l + r < lanes.size) l to r else null
    }

    /** Whether the lanes a junction adds to its road open on the left: the side its turn lanes are
     *  on. Null when it has them on both sides or on neither. */
    internal fun opensLeft(lanes: List<Lane>): Boolean? =
        turnLanes(lanes)?.let { (l, r) -> if (l > 0 && r == 0) true else if (r > 0 && l == 0) false else null }

    /**
     * How many of the junction's lanes [target] lie left of a road of [count] lanes that leads to
     * it. The lanes a junction adds are its turn lanes, whichever way the route goes: on
     * "straight, straight, right, right" a road of two lanes leads to the two straight ones, for a
     * step to the left as well. Where the markings do not tell, lanes are added on the side the
     * step leaves by ([left]). Where the road has more lanes than the junction, its own markings
     * [arrows] say which of them go on, when one way of lining them up fits best.
     */
    private fun shift(target: List<Lane>, arrows: List<List<String>>, left: Boolean?): Int {
        val more = target.size - arrows.size
        if (more < 0 && arrows.distinct().size > 1) {
            val fits = (more..0).map { s -> target.indices.count { ways(arrows[it - s]) == ways(target[it].indications) } }
            val best = fits.max()
            if (best > 0 && fits.count { it == best } == 1) return more + fits.indexOf(best)
        }
        val onLeft = if (more <= 0) null else turnLanes(target)?.let { (l, r) ->
            when {
                l + r == 0 -> null
                l == 0 -> 0
                r == 0 -> more
                l + r == more -> l
                else -> null
            }
        }
        return onLeft ?: if (left == true) more else 0
    }

    /** The ways a lane leads, by its arrows; an unmarked one goes straight on. */
    private fun ways(arrows: List<String>): Set<String> =
        arrows.map { a -> if ("left" in a) "left" else if ("right" in a) "right" else "straight" }.toSet().ifEmpty { setOf("straight") }

    /**
     * The states of the [arrows] lanes under the car, [toM] before a junction whose lanes are
     * [target]. The two rows are lined up on the side where no lanes are added ([shift]). A lane lined up with a usable lane is
     * [State.USE]. When none is (the usable lanes begin later), the lane at the turn's side is,
     * the one the new lane opens from. Neighbors one change away are [State.OK] while more than
     * [okMin] remains.
     */
    internal fun statesFor(arrows: List<List<String>>, target: List<Lane>, left: Boolean?, toM: Double, okMin: Double): Row {
        val c = arrows.size
        val shift = shift(target, arrows, left)
        val use = BooleanArray(c) { j -> target.getOrNull(j + shift)?.valid == true }
        if (use.none { it } && c > 0) {
            val edge = when (left) {
                true -> 0
                false -> c - 1
                null -> target.indexOfFirst { it.valid }.coerceIn(0, c - 1)
            }
            use[edge] = true
        }
        val states = List(c) { j ->
            when {
                use[j] -> State.USE
                toM > okMin && ((j > 0 && use[j - 1]) || (j < c - 1 && use[j + 1])) -> State.OK
                else -> State.AWAY
            }
        }
        return Row(arrows, states)
    }
}

/**
 * The lanes of the road along a route, by meters from the route's start (step 0): each [Stretch]
 * a run with one lane count, and the `turn:lanes` markings when the map has them for that run.
 * [sideRoads]: the one-way roads that leave it or join it on the way, in order. [roads]: what
 * kind of road it is, by stretch, with gaps where the map did not say. [lights]: the traffic
 * lights on the route's own roads.
 */
class LaneProfile(val stretches: List<Stretch>, val sideRoads: List<SideRoad> = emptyList(), val roads: List<RoadStretch> = emptyList(), val crossings: List<Crossing> = emptyList(), val lights: List<app.vela.core.model.LatLng> = emptyList()) {
    /** The crossing with every street's lanes known that the route turns at near [m], null for none. */
    fun crossingAt(m: Double): Crossing? = crossings.filter { kotlin.math.abs(it.atM - m) <= CROSSING_M }.minByOrNull { kotlin.math.abs(it.atM - m) }

    /**
     * This profile without the few meters where a road joins and the map has the lanes of both side
     * by side, before they are the lanes the road goes on with: those run from the merge. And with
     * the short pieces that have no lane count, as in the middle of a crossing or on a bridge, read
     * as the road they run on into.
     */
    val settled: LaneProfile by lazy {
        val out = ArrayList<Stretch>()
        for ((i, s) in stretches.withIndex()) {
            val before = stretches.getOrNull(i - 1)
            val next = stretches.getOrNull(i + 1)
            val gore = before != null && next != null && s.toM - s.fromM <= GORE_M && next.fromM - s.toM < 1 && s.fromM - before.toM < 1 &&
                s.count > next.count && next.count > before.count && sideRoads.any { it.joins && it.atM in s.fromM - GORE_M..s.toM }
            if (gore) continue
            val from = out.lastOrNull()?.toM?.takeIf { s.fromM - it <= GAP_M } ?: s.fromM
            out += if (from != s.fromM) s.copy(fromM = from) else s
        }
        if (out == stretches) this else LaneProfile(out, sideRoads, roads, crossings, lights)
    }

    /**
     * Whether the lanes are known all the way from [m] to a junction at [junctionM], on a run of at
     * least [leastM] of road that reaches it, or from the route's start. The last [AT_JUNCTION_M] can lack them, or already be
     * the road taken.
     */
    fun knownTo(m: Double, junctionM: Double, leastM: Double): Boolean {
        var i = stretches.indexOfFirst { m >= it.fromM && m < it.toM }
        if (i < 0) return false
        var from = i
        while (from > 0 && stretches[from].fromM - stretches[from - 1].toM < 1) from--
        while (i < stretches.lastIndex && stretches[i].toM < junctionM - AT_JUNCTION_M && stretches[i + 1].fromM - stretches[i].toM < 1) i++
        return stretches[i].toM >= junctionM - AT_JUNCTION_M && (stretches[from].fromM < 1 || junctionM - stretches[from].fromM >= leastM)
    }

    /** A motorway, or a trunk road as fast as one; another fast road; any other. */
    enum class Road { MOTORWAY, FAST, OTHER }

    /** [kmh]: its posted limit, null when the map gives none. */
    data class RoadStretch(val fromM: Double, val toM: Double, val road: Road, val kmh: Double? = null)

    /** The road the route is on at [m], null when it is not known. */
    fun roadAt(m: Double): RoadStretch? = roads.firstOrNull { m >= it.fromM && m < it.toM }

    /** The road just before a junction at [m], null when it is not known. The last meters can
     *  already read as the road taken. */
    fun roadBefore(m: Double): Road? = roadAt(m - AT_JUNCTION_M)?.road

    /**
     * Whether a traffic light at [loc], [m] meters along the route, is another road's: the route is on
     * a motorway there and no road of its own has that light, as with a street over a tunnel. The
     * last [AT_JUNCTION_M] of a ramp can have the light of the street it ends at.
     */
    fun lightOfAnotherRoad(m: Double, loc: app.vela.core.model.LatLng): Boolean =
        roadAt(m)?.road == Road.MOTORWAY && roadAt(m + AT_JUNCTION_M)?.road == Road.MOTORWAY && lights.none { it.distanceTo(loc) <= OWN_LIGHT_M }

    /** Whether the route is on a motorway at [m] and stays on one for the next [MOTORWAY_ON_M]: the
     *  end of a ramp, with its light or turn, is not. */
    fun onMotorway(m: Double): Boolean = roadAt(m)?.road == Road.MOTORWAY && (motorwayShare(m, m + MOTORWAY_ON_M) ?: 0.0) > 0.9

    /** The part of the road from [fromM] to [toM] that is motorway, 0 to 1; null with none of it known. */
    fun motorwayShare(fromM: Double, toM: Double): Double? {
        fun over(r: RoadStretch) = (minOf(r.toM, toM) - maxOf(r.fromM, fromM)).coerceAtLeast(0.0)
        if (toM <= fromM || roads.sumOf(::over) <= 0.0) return null
        return roads.filter { it.road == Road.MOTORWAY }.sumOf(::over) / (toM - fromM)
    }

    /**
     * A one-way road that leaves the route [atM] meters along it, or [joins] it there, on the
     * [right] or the left. [line] runs from the route outward, so a joining road's is against its
     * traffic. [lanes] is 0 where the map gives no count.
     */
    data class SideRoad(val atM: Double, val joins: Boolean, val right: Boolean, val lanes: Int, val line: List<app.vela.core.model.LatLng>)

    /** [leftSide]: traffic drives on the left there. */
    data class Stretch(val fromM: Double, val toM: Double, val count: Int, val turns: List<List<String>>?, val leftSide: Boolean = false)

    /**
     * How many lanes at the left and right edge of the road at [m] are gone before [junctionM]:
     * marked for a turn only, with fewer such lanes at that edge somewhere on the way there, or
     * ending on the way ([ending]). They belong to an earlier exit, or only brought a joining road's
     * cars in. The outermost leave first. At least one lane is always left.
     */
    fun leavingBefore(m: Double, junctionM: Double): Pair<Int, Int> {
        val here = at(m) ?: return 0 to 0
        val l = here.turnOnly("left")
        val r = here.turnOnly("right")
        val (endL, endR) = ending(here, junctionM)
        fun both(a: Int, b: Int) = (maxOf(a, endL) to maxOf(b, endR)).let { if (it.first + it.second < here.count) it else if (a + b < here.count) a to b else 0 to 0 }
        if (l + r == 0 || l + r >= here.count) return both(0, 0)
        var minL = l
        var minR = r
        for (s in stretches) {
            // The last meters before the junction may already read as the road taken.
            if (s.fromM < here.toM - 1e-6 || s.fromM >= junctionM - AT_JUNCTION_M) continue
            // Unmarked and no narrower: the markings may only be missing, so it says nothing.
            if (s.turns == null && s.count >= here.count) continue
            minL = minOf(minL, s.turnOnly("left"))
            minR = minOf(minR, s.turnOnly("right"))
        }
        return both(l - minL, r - minR)
    }

    /**
     * How many lanes at the left and right edge of stretch [here] end before [junctionM], from the
     * changes in the lane count on the way: a lane that comes in at an edge is outside the ones that
     * were there, and goes first. Counts alone do not say at which edge a lane goes, so one counts
     * only where a road leaves there, the markings say it, or a road brought it in shortly before.
     */
    private fun ending(here: Stretch, junctionM: Double): Pair<Int, Int> {
        // New lanes outside the ones of [here], and how many of those are gone, left and right.
        val more = IntArray(2)
        val gone = IntArray(2)
        fun take(side: Int, n: Int) { val t = minOf(n, more[side]); more[side] -= t; gone[side] += n - t }
        fun near(joins: Boolean, m: Double) = sideRoads.filter { it.joins == joins && kotlin.math.abs(it.atM - m) <= GORE_M }.minByOrNull { kotlin.math.abs(it.atM - m) }
        var prev = here
        for (s in stretches) {
            if (s.fromM < here.toM - 1e-6) continue
            if (s.fromM >= junctionM - AT_JUNCTION_M || s.fromM - prev.toM > 1) break
            val l = s.turnOnly("left") - prev.turnOnly("left")
            val r = s.turnOnly("right") - prev.turnOnly("right")
            val d = s.count - prev.count
            if (d > 0) {
                if (l > 0 && r > 0 && l + r == d) { more[0] += l; more[1] += r }
                else more[if (near(true, s.fromM)?.let { it.right } ?: (r > 0 || (l <= 0 && !s.leftSide))) 1 else 0] += d
            } else if (d < 0) {
                val left = near(false, s.fromM)
                when {
                    l < 0 && r < 0 && l + r == d -> { take(0, -l); take(1, -r) }
                    left != null -> take(if (left.right) 1 else 0, -d)
                    l < 0 && r >= 0 -> take(0, -d)
                    r < 0 && l >= 0 -> take(1, -d)
                    else -> broughtIn(s.fromM)?.let { take(if (it) 1 else 0, -d) } ?: return 0 to 0
                }
            }
            prev = s
        }
        return gone[0] to gone[1]
    }

    /** The side the last road before [m] brought lanes in at, true for the right; null for none
     *  within [BROUGHT_M], or with a road leaving since. */
    private fun broughtIn(m: Double): Boolean? {
        val j = sideRoads.lastOrNull { it.atM < m && it.atM >= m - BROUGHT_M } ?: return null
        val was = at(j.atM - GORE_M) ?: return null
        val now = at(j.atM + GORE_M) ?: return null
        return j.right.takeIf { j.joins && now.count > was.count }
    }

    private companion object {
        const val AT_JUNCTION_M = 60.0
        /** A step can sit this far from the corner its crossing has on the line. */
        const val CROSSING_M = 25.0
        const val MOTORWAY_ON_M = 300.0
        /** The lanes of two roads side by side where they join, before the road goes on, are this short. */
        const val GORE_M = 45.0
        /** A piece of road this short without a lane count is read as the road it runs on into. */
        const val GAP_M = 60.0
        /** A lane a joining road brought in ends within this. */
        const val BROUGHT_M = 1000.0
        /** The same light in two sources is this close. */
        const val OWN_LIGHT_M = 20.0
    }

    /** Lanes in a row from the [side] edge whose every arrow points that way. */
    private fun Stretch.turnOnly(side: String): Int {
        val t = turns ?: return 0
        return (if (side == "left") t else t.asReversed()).takeWhile { a -> a.isNotEmpty() && a.all { side in it } }.size
    }

    /**
     * Where the road gets more lanes at [m], how many it already has for the exit ahead on the
     * [right] or the left, which the new ones are for too; 0 when they are not. By the markings
     * where both sides of [m] have them. Without, by the counts: the lanes the road has gained
     * since the last road that left or joined, when the exit has room for those and the new ones
     * ([exitLanes] of its own; 0 when the map gives none).
     */
    fun exitLanesAt(m: Double, right: Boolean, exitLanes: Int): Int {
        val old = at(m - 1) ?: return 0
        val new = at(m + 1) ?: return 0
        val side = if (right) "right" else "left"
        val more = new.count - old.count
        if (old.turns != null && new.turns != null) return old.turnOnly(side).takeIf { new.turnOnly(side) - it == more } ?: 0
        val since = sideRoads.lastOrNull { it.atM <= m - 1 }?.atM ?: 0.0
        // A stretch that only begins as the last road leaves may still be that road's.
        val before = stretches.filter { it.toM > since + AT_JUNCTION_M && it.fromM < m - 1 }.minOfOrNull { it.count } ?: return 0
        val had = old.count - before
        if (new.turns != null && new.turnOnly(side) < had + more) return 0
        return if (had > 0 && exitLanes >= had + more) had else 0
    }

    /** The stretch at [m], or null where the map gave no lane count. */
    fun at(m: Double): Stretch? {
        var lo = 0
        var hi = stretches.lastIndex
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            val s = stretches[mid]
            when {
                m < s.fromM -> hi = mid - 1
                m >= s.toM -> lo = mid + 1
                else -> return s
            }
        }
        return null
    }
}
