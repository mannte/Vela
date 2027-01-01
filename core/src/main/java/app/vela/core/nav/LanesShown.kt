package app.vela.core.nav

import app.vela.core.data.RouteGeometry
import app.vela.core.model.Lane
import app.vela.core.model.Maneuver
import app.vela.core.model.ManeuverType
import app.vela.core.model.Route

/**
 * The turn card's row of lanes (SPEC 10.2, Lanes ahead): the lanes at the next junction on the
 * route, the ones the route may use lit. The next junction is often not the next step: an exit the
 * route goes past has no step, and its lanes are the ones that matter until it is behind the car.
 * With only the step's lanes on the card, two right lanes lit for an exit a mile on read as the two
 * right lanes that leave first.
 */
object LanesShown {
    /** A junction the route goes straight past, [atM] along it, with its [lanes]. */
    data class Pass(val atM: Double, val lanes: List<Lane>)

    /** The junctions [route] goes past ([Route.passLanes]) in order along its line ([cum] its
     *  cumulative meters), without those that are part of a step's own junction. */
    fun passes(route: Route, cum: DoubleArray): List<Pass> {
        if (route.passLanes.isEmpty() || route.polyline.size < 2) return emptyList()
        val grid = RouteGeometry.SegmentGrid(route.polyline, cum)
        val steps = route.maneuvers
        val at = DoubleArray(steps.size)
        for (i in 1 until steps.size) at[i] = at[i - 1] + steps[i - 1].distanceMeters
        val on = route.passLanes.mapNotNull { j -> grid.along(j.at, ON_LINE_M)?.let { Pass(it, j.lanes) } }.sortedBy { it.atM }
        val out = ArrayList<Pass>()
        for (p in on) {
            // The far side of a crossing just turned at, or the near side of the next step's.
            if (steps.indices.any { LaneAhead.decides(steps[it].lanes) && p.atM - at[it] in -SAME_M..0.0 }) continue
            if (steps.indices.any { steps[it].type !in STRAIGHT && p.atM - at[it] in 0.0..SAME_M }) continue
            val last = out.lastOrNull()
            if (last != null && p.atM - last.atM <= SAME_M) out[out.lastIndex] = last.copy(lanes = across(last.lanes, p.lanes)) else out += p
        }
        return out
    }

    /**
     * The lanes [near] at the first side of a divided crossing, with the ones its far side [far]
     * turns off taken out: a left lane goes on past the first side and turns at the second. As they
     * are where the two sides do not line up.
     */
    internal fun across(near: List<Lane>, far: List<Lane>): List<Lane> {
        val s = (0..near.size - far.size).filter { s -> far.indices.all { near[s + it].indications == far[it].indications } }.singleOrNull() ?: return near
        val out = near.mapIndexed { i, l -> if (l.valid && far.getOrNull(i - s)?.valid == false) l.copy(valid = false) else l }
        return if (LaneAhead.decides(out)) out else near
    }

    /**
     * The row for a car at [carM] along the route, [toNextM] before step [next] of [steps]: the
     * first of the [passes] ahead and that step with a lane decision, when it is within its show
     * distance; null for none. Where the step follows a junction passed so closely that there is no
     * room left to change lanes, only the lanes that lead to both are lit.
     */
    fun row(steps: List<Maneuver>, next: Int, toNextM: Double, carM: Double, passes: List<Pass>, profile: LaneProfile?, dials: LaneAhead.Dials): LaneAhead.Row? {
        if (!dials.on) return null
        val step = steps.getOrNull(next) ?: return null
        val stepM = carM + toNextM
        val pass = if (dials.passes) passes.firstOrNull { it.atM > carM && it.atM < stepM && LaneAhead.decides(it.lanes) } else null
        if (pass != null) {
            val freeway = profile?.roadBefore(pass.atM).let { it != null && it != LaneProfile.Road.OTHER }
            if (pass.atM - carM > (if (freeway) dials.freewayM else dials.cityM)) return null
            val row = LaneAhead.junctionRow(pass.lanes)
            val room = stepM - pass.atM
            if (!LaneAhead.decides(step.lanes) || room > (if (freeway) dials.okMinFreewayM else dials.okMinCityM)) return row
            val on = LaneAhead.advise(steps, next, room + 1, profile, pass.atM - 1, dials)?.now?.takeIf { it.size == row.size } ?: return row
            val both = row.states.indices.map { if (row.states[it] == LaneAhead.State.USE && on.states[it] == LaneAhead.State.USE) LaneAhead.State.USE else LaneAhead.State.AWAY }
            return if (LaneAhead.State.USE in both) row.copy(states = both) else row
        }
        if (!LaneAhead.decides(step.lanes) || toNextM > LaneAhead.showM(step, profile, stepM, dials)) return null
        return LaneAhead.junctionRow(step.lanes)
    }

    private val STRAIGHT = setOf(ManeuverType.DEPART, ManeuverType.CONTINUE, ManeuverType.STRAIGHT)
    private const val ON_LINE_M = 15.0
    /** Two points of one junction are this close: the two sides of a divided crossing. */
    private const val SAME_M = 60.0
}
