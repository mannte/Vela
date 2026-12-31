package app.vela.core.nav

import app.vela.core.model.LatLng
import app.vela.core.model.Maneuver

/**
 * The lane band on the map (SPEC 10.2, Lanes ahead): the route line from the car to a little past
 * the next lane decision, cut into [Piece]s that each say where the usable lanes sit across the
 * road there ([Piece.offsetM], right of the line's direction, and [Piece.widthM]) and where the
 * road's lane lines are ([Piece.lineOffsetsM]). The map draws the band over the lanes to use and
 * the lane lines over the road, so the route shows in its lanes.
 *
 * The line is taken as the middle of the carriageway, and every lane [LANE_M] wide.
 */
object LaneBand {
    /** A lane's width, meters (a European motorway lane is 3.5 m, a US one 3.66 m). */
    const val LANE_M = 3.5
    /** How far apart the band is worked out along the line, meters. */
    const val STEP_M = 30.0
    /** How far past the junction the band runs on, onto the road taken, meters. */
    const val PAST_M = 150.0
    /** How far behind the car it starts, so it reaches under the puck, meters. */
    const val BEHIND_M = 40.0

    data class Piece(
        val points: List<LatLng>,
        val offsetM: Double,
        val widthM: Double,
        val lineOffsetsM: List<Double>,
        val edgeOffsetsM: List<Double>,
    )

    /**
     * The band for a car at [carM] meters along [line] ([cum] its cumulative meters), [toNextM]
     * before step [next] of [steps], or empty when [LaneAhead] has no advice there.
     */
    fun pieces(
        line: List<LatLng>,
        cum: DoubleArray,
        steps: List<Maneuver>,
        next: Int,
        carM: Double,
        toNextM: Double,
        speedMps: Double?,
        profile: LaneProfile?,
        dials: LaneAhead.Dials,
    ): List<Piece> {
        if (line.size < 2 || cum.size != line.size) return emptyList()
        val junction = carM + toNextM
        data class Cut(val from: Double, val to: Double, val off: Double, val w: Double, val count: Int)
        val cuts = ArrayList<Cut>()
        var x = maxOf(0.0, carM - BEHIND_M)
        while (x < junction) {
            val to = minOf(junction, x + STEP_M)
            val a = LaneAhead.advise(steps, next, junction - x, speedMps, profile, x, dials)
            val band = a?.band
            if (a != null && band != null) {
                val c = a.now.size
                val off = ((band.first + band.last) / 2.0 - (c - 1) / 2.0) * LANE_M
                val w = (band.last - band.first + 1) * LANE_M
                val last = cuts.lastOrNull()
                if (last != null && last.to >= x - 1e-6 && last.off == off && last.w == w && last.count == c) cuts[cuts.lastIndex] = last.copy(to = to)
                else cuts += Cut(x, to, off, w, c)
            }
            x = to
        }
        if (cuts.isEmpty()) return emptyList()
        // On past the junction: the lanes it leads into, centered on the line of the road taken.
        val into = steps.getOrNull(next)?.lanes?.count { it.valid } ?: 0
        if (into > 0) cuts += Cut(junction, minOf(cum.last(), junction + PAST_M), 0.0, into * LANE_M, into)
        return cuts.mapNotNull { c ->
            val pts = slice(line, cum, c.from, c.to)
            if (pts.size < 2) return@mapNotNull null
            val half = c.count / 2.0
            Piece(
                pts, c.off, c.w,
                (1 until c.count).map { k -> (k - half) * LANE_M },
                listOf(-half * LANE_M, half * LANE_M),
            )
        }
    }

    /** The part of [line] from [fromM] to [toM] along it. */
    fun slice(line: List<LatLng>, cum: DoubleArray, fromM: Double, toM: Double): List<LatLng> {
        if (toM <= fromM) return emptyList()
        val out = ArrayList<LatLng>()
        out += RouteProjection.pointAt(line, cum, fromM)
        if (fromM >= cum.last()) return emptyList()
        // The first vertex past fromM, by binary search: this runs on a whole trip's line.
        var lo = 0; var hi = cum.lastIndex
        while (lo < hi) { val mid = (lo + hi) ushr 1; if (cum[mid] <= fromM) lo = mid + 1 else hi = mid }
        var i = lo
        while (i < cum.size && cum[i] < toM) { out += line[i]; i++ }
        out += RouteProjection.pointAt(line, cum, minOf(toM, cum.last()))
        return out
    }
}
