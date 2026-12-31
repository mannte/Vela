package app.vela.core.nav

import app.vela.core.model.LatLng
import app.vela.core.model.Maneuver
import kotlin.math.cos
import kotlin.math.hypot

/**
 * The lane band on the map (SPEC 10.2, Lanes ahead): from a little behind the car to a little past
 * the next lane decision, a road surface laid over the route line with its lane lines, and the
 * band over the lanes to use. Lanes are drawn wider than they are ([LaneAhead.Dials.bandScale]),
 * so the surface covers the basemap's road and nothing has to line up with it. The route line runs
 * down the lane the car's arrow is drawn in ([LaneAhead.Advice.arrow]), one of the lanes to use, so
 * the band never leaves the line and the other lanes fall away beside it at the split.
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
    /** A change of lanes, the other lanes falling away at the split included, is spread over this
     *  many meters after it, never before it: a road that narrowed early would say to leave early. */
    const val SLIDE_FREEWAY_M = 80.0
    const val SLIDE_CITY_M = 40.0
    /** Where the drawing stops short of the junction, it narrows onto the line over this. */
    const val STOP_M = 70.0
    /** The spacing of the drawn points, meters. The line is averaged over three each way. */
    const val POINT_FREEWAY_M = 10.0
    const val POINT_CITY_M = 5.0
    private const val SMOOTH = 3

    /** One cross-section: the road's two edges and the band's two, on the ground. */
    data class Section(
        val atM: Double,
        val left: LatLng, val right: LatLng,
        val bandLeft: LatLng, val bandRight: LatLng,
    )

    /** What the map draws: the road and band from section to section, and the [laneLines]. */
    data class Drawing(val sections: List<Section>, val laneLines: List<List<LatLng>>)

    /** Lanes from [from] to [to] along the line: [count] of them, [first] to [last] to use, the
     *  line down the middle of lane [arrow]. */
    private class Cut(val from: Double, val to: Double, val count: Int, val first: Int, val last: Int, val arrow: Int) {
        val edges = doubleArrayOf(0.0, count.toDouble(), first.toDouble(), last + 1.0).also { for (i in it.indices) it[i] -= arrow + 0.5 }
        fun same(o: Cut) = count == o.count && first == o.first && last == o.last && arrow == o.arrow
    }

    /**
     * The drawing for a car at [carM] meters along [line] ([cum] its cumulative meters), [toNextM]
     * before step [next] of [steps], or null when [LaneAhead] has no
     * advice there. Where the map stops giving a lane count, the drawing stops too.
     */
    fun draw(
        line: List<LatLng>,
        cum: DoubleArray,
        steps: List<Maneuver>,
        next: Int,
        carM: Double,
        toNextM: Double,
        speedMps: Double?,
        profile: LaneProfile?,
        dials: LaneAhead.Dials,
    ): Drawing? {
        if (line.size < 2 || cum.size != line.size) return null
        val junction = minOf(carM + toNextM, cum.last())
        val start = maxOf(0.0, carM - BEHIND_M)
        val cuts = ArrayList<Cut>()
        var x = start
        while (x < junction) {
            val to = minOf(junction, x + ADVICE_M)
            val at = maxOf(x, minOf(carM, junction)) // behind the car, the car's own lanes
            val a = LaneAhead.advise(steps, next, junction - at, speedMps, profile, at, dials)
                ?: break
            val c = Cut(x, to, a.now.size, a.band.first, a.band.last, a.arrow)
            val last = cuts.lastOrNull()
            if (last != null && last.same(c)) cuts[cuts.lastIndex] = Cut(last.from, to, c.count, c.first, c.last, c.arrow) else cuts += c
            x = to
        }
        if (cuts.isEmpty()) return null
        // By the kind of junction, not the speed, so braking for a turn does not change the size.
        val fast = steps[next].type in LaneAhead.FREEWAY_TYPES
        val into = if (x >= junction) steps[next].lanes.count { it.valid } else 0
        val end = if (into > 0) minOf(cum.last(), junction + PAST_M) else x
        if (end > junction) {
            // Every lane of the road taken is one to use; the arrow keeps its place among them, from
            // the side it was nearer to.
            val c = cuts.last()
            val arrow = (if (c.arrow == c.last) into - 1 else c.arrow - c.first).coerceIn(0, into - 1)
            cuts += Cut(junction, end, into, 0, into - 1, arrow)
        }

        val step = if (fast) POINT_FREEWAY_M else POINT_CITY_M
        val n = maxOf(2, kotlin.math.ceil((end - start) / step).toInt() + 1)
        val s = DoubleArray(n) { minOf(end, start + it * step) }
        val origin = RouteProjection.pointAt(line, cum, start)
        val mLat = 111_320.0
        val mLng = mLat * cos(Math.toRadians(origin.lat))
        val rx = DoubleArray(n); val ry = DoubleArray(n)
        for (i in 0 until n) {
            val p = RouteProjection.pointAt(line, cum, s[i])
            rx[i] = (p.lng - origin.lng) * mLng; ry[i] = (p.lat - origin.lat) * mLat
        }
        val cx = smooth(rx); val cy = smooth(ry)

        // The four edges in lanes from the line, each the average over the slide behind it.
        val slide = if (fast) SLIDE_FREEWAY_M else SLIDE_CITY_M
        val back = (slide / step).toInt()
        val cutOf = IntArray(n)
        var c = 0
        for (i in 0 until n) { while (c < cuts.lastIndex && s[i] >= cuts[c].to) c++; cutOf[i] = c }
        val edges = Array(n) { i ->
            DoubleArray(4) { k ->
                var sum = 0.0
                for (j in i - back..i) sum += cuts[cutOf[maxOf(0, j)]].edges[k]
                sum / (back + 1)
            }
        }
        // Lanes are drawn wide up to the slide's end, then narrow to true size where the band stops.
        val scale = if (fast) dials.bandScale else dials.bandScaleCity
        val narrowFrom = if (into > 0) junction + slide else maxOf(carM, end - STOP_M)
        fun narrowed(m: Double) = if (m <= narrowFrom || end <= narrowFrom) 0.0 else (m - narrowFrom) / (end - narrowFrom)
        fun laneM(m: Double): Double = LANE_M * (scale + (1.0 - scale) * narrowed(m))
        // There the band also centers on the line and the other lanes go, so it runs out as the line.
        for (i in 0 until n) {
            val t = narrowed(s[i])
            val half = (edges[i][3] - edges[i][2]) / 2
            for (k in 0..3) edges[i][k] += ((if (k % 2 == 0) -half else half) - edges[i][k]) * t
        }
        val nx = DoubleArray(n); val ny = DoubleArray(n) // to the right of travel
        for (i in 0 until n) {
            val a = maxOf(0, i - 1); val b = minOf(n - 1, i + 1)
            val dx = cx[b] - cx[a]; val dy = cy[b] - cy[a]
            val len = hypot(dx, dy)
            if (len > 1e-6) { nx[i] = dy / len; ny[i] = -dx / len } else if (i > 0) { nx[i] = nx[i - 1]; ny[i] = ny[i - 1] }
        }
        /** The points [off] lanes right of the line; one that would run backward, inside a bend
         *  tighter than the offset, stays where the last one was. */
        fun side(from: Int, to: Int, off: (Int) -> Double): List<LatLng> {
            var px = 0.0; var py = 0.0
            return (from..to).map { i ->
                val o = off(i) * laneM(s[i])
                val qx = cx[i] + nx[i] * o; val qy = cy[i] + ny[i] * o
                // Forward is the right-hand normal turned left.
                if (i == from || (qx - px) * -ny[i] + (qy - py) * nx[i] >= 0) { px = qx; py = qy }
                LatLng(origin.lat + py / mLat, origin.lng + px / mLng)
            }
        }
        val sides = (0..3).map { k -> side(0, n - 1) { edges[it][k] } }
        val sections = (0 until n).map { Section(s[it], sides[0][it], sides[1][it], sides[2][it], sides[3][it]) }
        val lines = ArrayList<List<LatLng>>()
        for ((ci, cut) in cuts.withIndex()) {
            if (cut.from >= junction) break // the lane lines end at the split
            val a = cutOf.indexOfFirst { it == ci }
            if (a < 0) continue
            val b = minOf(n - 1, cutOf.indexOfLast { it == ci } + 1)
            if (b > a) for (k in 1 until cut.count) {
                lines += side(a, b) { edges[it][0] + (edges[it][1] - edges[it][0]) * k / cut.count }
            }
        }
        return Drawing(sections, lines)
    }

    /** Each value averaged with its neighbors, nearer ones weighing more; the ends stay put. */
    private fun smooth(v: DoubleArray): DoubleArray = DoubleArray(v.size) { i ->
        val r = minOf(SMOOTH, i, v.size - 1 - i)
        var sum = 0.0; var w = 0.0
        for (d in -r..r) { val k = (r + 1 - kotlin.math.abs(d)).toDouble(); sum += v[i + d] * k; w += k }
        sum / w
    }
}
