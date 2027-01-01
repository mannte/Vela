package app.vela.core.nav

import app.vela.core.model.LatLng
import app.vela.core.model.Maneuver
import app.vela.core.model.Route
import app.vela.core.model.distanceTo

/**
 * A faster route on the map (SPEC 10.2, Lanes ahead): where it leaves the route being driven, its
 * line from there until it is back on that route, and the lanes that lead onto it, drawn in green
 * beside the blue ones. The lanes need the junction's own, from either route's step there.
 */
object LaneAlternative {
    /** The two routes' lines are told apart a while after the junction they part at: its step is
     *  looked for this far before, and [AFTER_M] past, where they do. */
    const val BEFORE_M = 600.0
    const val AFTER_M = 60.0
    /** The alternative is back once it has been off the route for this far and lies this near it. */
    private const val OFF_M = 200.0
    private const val BACK_M = 15.0
    private const val STEP_M = 25.0

    /**
     * [line]: the alternative from the junction until it is back. [junctionM]: that junction along
     * the current route. [step]: the junction's step with the lanes flagged for the alternative,
     * null when neither route has lanes there. [currentStep]: this route's step index there, null
     * where it only goes on.
     */
    class Plan(val line: List<LatLng>, val junctionM: Double, val step: Maneuver?, val currentStep: Int?)

    /** The plan for [alt] against [current] ([cum] its cumulative meters), which it leaves about
     *  [partM] meters along ([NavSession.partsAtM]); null when its line is not to be had. */
    fun plan(current: Route, cum: DoubleArray, alt: Route, partM: Double): Plan? {
        if (current.polyline.size < 2 || alt.polyline.size < 2 || !partM.isFinite()) return null
        fun near(m: Maneuver): Double? = RouteProjection.alongMeters(current.polyline, cum, m.location, 40.0)
            ?.takeIf { it >= partM - BEFORE_M && it <= partM + AFTER_M }
        val theirs = alt.maneuvers.filter { LaneAhead.decides(it.lanes) }.mapNotNull { m -> near(m)?.let { m to it } }.maxByOrNull { it.second }
        val ours = current.maneuvers.withIndex().filter { LaneAhead.decides(it.value.lanes) }.mapNotNull { m -> near(m.value)?.let { m to it } }.maxByOrNull { it.second }
        // Steps of both within a few meters are one junction; otherwise the later one is where they part.
        val at = listOfNotNull(theirs?.second, ours?.second).maxOrNull() ?: partM
        val own = ours?.takeIf { at - it.second < SAME_M }
        val other = theirs?.takeIf { at - it.second < SAME_M }
        val step = when {
            other != null -> other.first
            own != null -> own.first.value.let { m -> m.copy(lanes = m.lanes.map { it.copy(valid = !it.valid || "straight" in it.indications) }) }
            else -> null
        }

        val cumAlt = RouteProjection.cumulative(alt.polyline)
        val from = RouteProjection.alongMeters(alt.polyline, cumAlt, RouteProjection.pointAt(current.polyline, cum, at), 60.0) ?: return null
        val grid = app.vela.core.data.RouteGeometry.SegmentGrid(current.polyline, cum)
        val line = ArrayList<LatLng>()
        var m = from
        var off = 0.0
        while (m < cumAlt.last()) {
            val p = RouteProjection.pointAt(alt.polyline, cumAlt, m)
            line += p
            if (grid.along(p, BACK_M) == null) off += STEP_M else if (off >= OFF_M) break
            m += STEP_M
        }
        if (m >= cumAlt.last()) line += alt.polyline.last()
        return if (line.size < 2) null else Plan(line, at, step, own?.first?.index)
    }

    private const val SAME_M = 60.0

    /**
     * The lane drawing with the alternative in it, for a car at [carM], [toNextM] before step
     * [next] of [steps]: on the next step's own junction when they part there, or at a junction
     * before it where this route only goes on. Null when neither is so, and the drawing is the
     * usual one.
     */
    fun draw(
        plan: Plan, line: List<LatLng>, cum: DoubleArray, steps: List<Maneuver>, next: Int, carM: Double, toNextM: Double,
        speedMps: Double?, profile: LaneProfile?, dials: LaneAhead.Dials,
    ): LaneBand.Drawing? {
        val step = plan.step ?: return null
        val alt = LaneBand.Alternative(step, plan.line)
        if (plan.currentStep == next) return LaneBand.draw(line, cum, steps, next, carM, toNextM, speedMps, profile, dials, alt)
        val to = plan.junctionM - carM
        if (plan.currentStep != null || to <= 0 || to >= toNextM - SAME_M) return null
        val on = LaneBand.goingOn(step).copy(distanceMeters = toNextM - to)
        return LaneBand.draw(line, cum, listOf(on) + steps.drop(next), 0, carM, to, speedMps, profile, dials, alt)
    }
}
