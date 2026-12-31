package app.vela.core.nav

import app.vela.core.model.Lane
import app.vela.core.model.ManeuverType
import app.vela.core.model.Maneuver

/**
 * Lane guidance for the road under the car (SPEC 10.2, Lanes ahead). The lanes a junction gives
 * ([Maneuver.lanes]) are the lanes just before it. Shown early, an exit lane that only begins near
 * the exit reads as "turn here", and a driver leaves too soon. So the row shown is the road the
 * car is on now: its lane count and markings, each lane marked [State.USE] where it leads into the
 * junction's usable lanes, [State.OK] where it is one lane change off and there is still room for
 * that, and [State.AWAY] otherwise. The phone cannot see which lane the car is in, so nothing here
 * says "move left": it says which lanes are right.
 *
 * The road's lanes come from a [LaneProfile] (the offline region's `lanes` and `turn:lanes`) when
 * there is one. Without it the junction's own lanes stand in, with a single exit-only lane at its
 * side left out until [Dials.exitOnlyM] before it, and the advice is marked [Advice.estimated]. Two
 * or more exit lanes are kept: they usually run a long way, and hiding them would be the worse guess.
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
     * of [now] to paint on the map, first and last index. [estimated]: no road profile, the row is
     * derived from the junction's lanes.
     */
    data class Advice(
        val now: Row,
        val okUntilM: Double?,
        val stages: List<Stage>,
        val band: IntRange?,
        val estimated: Boolean,
        val freeway: Boolean,
    )

    /** Thresholds, each a tuning dial (SPEC 11.5). */
    data class Dials(
        val on: Boolean = true,
        val cityM: Double = CITY_M,
        val freewayM: Double = FREEWAY_M,
        val freewayS: Double = FREEWAY_S,
        val okMinFreewayM: Double = OK_MIN_FREEWAY_M,
        val okMinCityM: Double = OK_MIN_CITY_M,
        val exitOnlyM: Double = EXIT_ONLY_M,
        val chainM: Double = CHAIN_M,
        val bandScale: Double = BAND_SCALE,
        val bandScaleCity: Double = BAND_SCALE_CITY,
        val bandZoom: Double = BAND_ZOOM,
        val bandZoomM: Double = BAND_ZOOM_M,
    ) {
        companion object {
            fun current(): Dials {
                val c = app.vela.core.config.CalibrationStore.latest
                return Dials(
                    on = c.tune("lanesNow", 1.0) >= 0.5,
                    cityM = c.tune("lanesNowCityM", CITY_M).coerceIn(50.0, 1500.0),
                    freewayM = c.tune("lanesNowFreewayM", FREEWAY_M).coerceIn(300.0, 5000.0),
                    freewayS = c.tune("lanesNowFreewayS", FREEWAY_S).coerceIn(10.0, 180.0),
                    okMinFreewayM = c.tune("lanesOkMinFreewayM", OK_MIN_FREEWAY_M).coerceIn(100.0, 3000.0),
                    okMinCityM = c.tune("lanesOkMinCityM", OK_MIN_CITY_M).coerceIn(20.0, 500.0),
                    exitOnlyM = c.tune("lanesExitOnlyM", EXIT_ONLY_M).coerceIn(100.0, 2000.0),
                    chainM = c.tune("lanesChainM", CHAIN_M).coerceIn(100.0, 3000.0),
                    bandScale = c.tune("lanesBandScale", BAND_SCALE).coerceIn(1.0, 6.0),
                    bandScaleCity = c.tune("lanesBandScaleCity", BAND_SCALE_CITY).coerceIn(1.0, 6.0),
                    bandZoom = c.tune("lanesBandZoom", BAND_ZOOM).coerceIn(0.0, 2.0),
                    bandZoomM = c.tune("lanesBandZoomM", BAND_ZOOM_M).coerceIn(0.0, 2000.0),
                )
            }
        }
    }

    /** Lanes show this far before a city junction. */
    const val CITY_M = 300.0
    /** And before a freeway junction: this far, or [FREEWAY_S] of travel, whichever is further. */
    const val FREEWAY_M = 2000.0
    const val FREEWAY_S = 60.0
    /** A lane one change off counts as fine until this far before the junction. */
    const val OK_MIN_FREEWAY_M = 800.0
    const val OK_MIN_CITY_M = 100.0
    /** Without a road profile, an exit-only lane at the junction's side is assumed to start here. */
    const val EXIT_ONLY_M = 400.0
    /** Two lane decisions closer than this are shown as steps. */
    const val CHAIN_M = 1000.0
    /** How many times their true width the map draws the lanes, before a freeway and a city junction. */
    const val BAND_SCALE = 3.0
    const val BAND_SCALE_CITY = 2.0
    /** The drive camera comes this many zoom levels closer, this far before the junction. */
    const val BAND_ZOOM = 0.5
    const val BAND_ZOOM_M = 500.0
    /** At or above this speed a junction is treated as a freeway one, in m/s (about 70 km/h). */
    const val FAST_MPS = 19.4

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

    /** Whether [lanes] say anything: two or more, at least one usable and at least one not. */
    fun decides(lanes: List<Lane>): Boolean = lanes.size >= 2 && lanes.any { it.valid } && lanes.any { !it.valid }

    /**
     * The advice for a car [toNextM] meters before step [next] of [steps], at [speedMps], or null
     * when there is nothing to show: the dial is off, step [next] has no lane decision, or it is
     * still further than the show distance. [profile] gives the road's own lanes by meters along
     * [steps] (step 0 at 0), [carM] is the car's position on that scale.
     */
    fun advise(
        steps: List<Maneuver>,
        next: Int,
        toNextM: Double,
        speedMps: Double?,
        profile: LaneProfile? = null,
        carM: Double? = null,
        dials: Dials = Dials.current(),
    ): Advice? {
        if (!dials.on) return null
        val first = steps.getOrNull(next) ?: return null
        if (!decides(first.lanes)) return null
        val v = speedMps ?: 0.0
        val freeway = first.type in FREEWAY_TYPES || v >= FAST_MPS
        val showM = if (freeway) maxOf(dials.freewayM, v * dials.freewayS) else dials.cityM
        if (toNextM > showM) return null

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

        val side = sideOf(first)
        val stretch = carM?.let { profile?.at(it) }
        val now: Row
        val estimated: Boolean
        if (stretch != null) {
            estimated = false
            val arrows = stretch.turns?.takeIf { it.size == stretch.count } ?: List(stretch.count) { listOf("straight") }
            now = statesFor(arrows, first.lanes, side, toNextM, okMin(freeway, dials))
        } else {
            estimated = true
            val exitOnly = exitOnlyCount(first.lanes, side)
            val arrows = if (exitOnly == 1 && toNextM > dials.exitOnlyM) List(first.lanes.size - exitOnly) { listOf("straight") }
            else first.lanes.map { it.indications.ifEmpty { listOf("straight") } }
            now = statesFor(arrows, first.lanes, side, toNextM, okMin(freeway, dials))
        }
        val okUntil = if (now.states.any { it == State.OK }) toNextM - okMin(freeway, dials) else null
        val use = now.states.indices.filter { now.states[it] == State.USE }
        // A single junction whose lanes look the same as the road now needs no preview.
        val shown = if (stages.size == 1 && stages[0].row.arrows == now.arrows) emptyList() else stages
        return Advice(now, okUntil, shown, use.takeIf { it.isNotEmpty() }?.let { it.first()..it.last() }, estimated, freeway)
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

    /** How many lanes at the [left]/right edge of [lanes] turn that way only and are usable: the
     *  exit lanes that begin before the junction rather than run the whole road. */
    internal fun exitOnlyCount(lanes: List<Lane>, left: Boolean?): Int {
        if (left == null) return 0
        val toward = if (left) setOf("left", "slight left", "sharp left") else setOf("right", "slight right", "sharp right")
        val order = if (left) lanes.indices else lanes.indices.reversed()
        var n = 0
        for (i in order) {
            val l = lanes[i]
            if (!l.valid || l.indications.isEmpty() || !l.indications.all { it in toward }) break
            n++
        }
        // Every lane turning is a turn, not an exit lane beside a through road.
        return if (n >= lanes.size) 0 else n
    }

    /**
     * The states of the [arrows] lanes under the car, [toM] before a junction whose lanes are
     * [target]. The two rows are lined up on the side away from the turn ([left]): lanes are
     * added and dropped at the side a junction leaves by. A lane lined up with a usable lane is
     * [State.USE]. When none is (the usable lanes begin later), the lane at the turn's side is,
     * the one the new lane opens from. Neighbors one change away are [State.OK] while more than
     * [okMin] remains.
     */
    internal fun statesFor(arrows: List<List<String>>, target: List<Lane>, left: Boolean?, toM: Double, okMin: Double): Row {
        val c = arrows.size
        val n = target.size
        val shift = if (left == true) n - c else 0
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
 */
class LaneProfile(val stretches: List<Stretch>) {
    data class Stretch(val fromM: Double, val toM: Double, val count: Int, val turns: List<List<String>>?)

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
