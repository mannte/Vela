package app.vela.core.nav

import app.vela.core.model.LatLng
import app.vela.core.model.bearingTo
import app.vela.core.model.distanceTo
import kotlin.math.abs

/**
 * A crossing the route turns at, where the map has the lanes of every street (SPEC 10.2, Whole
 * crossings). [center]: the middle of its nodes. [arms]: its streets, clockwise by the way they run
 * off. The route comes in on arm [from] and goes out on arm [onto], [atM] meters along it.
 */
data class Crossing(val atM: Double, val center: LatLng, val arms: List<Arm>, val from: Int, val onto: Int, val leftSide: Boolean = false) {
    /** One carriageway from the crossing outward along [line]: [lanesIn] toward the crossing and
     *  [lanesOut] away from it, one of them 0 on a one-way road. */
    data class Way(val line: List<LatLng>, val lanesIn: Int, val lanesOut: Int) {
        /** The way it runs off, degrees: over the stretch from [Crossings.ARM_NEAR_M] to [Crossings.ARM_FAR_M]. */
        internal val bearing: Double by lazy {
            val cum = RouteProjection.cumulative(line)
            RouteProjection.pointAt(line, cum, minOf(Crossings.ARM_NEAR_M, cum.last() / 2)).bearingTo(RouteProjection.pointAt(line, cum, minOf(Crossings.ARM_FAR_M, cum.last())))
        }
    }

    /** One street: a two-way road, a one-way road, or the two carriageways of a divided one. */
    data class Arm(val ways: List<Way>) {
        val lanesIn: Int get() = ways.sumOf { it.lanesIn }
        val lanesOut: Int get() = ways.sumOf { it.lanesOut }
        internal val bearing: Double get() = ways.first().let { a -> a.bearing + (ways.getOrNull(1)?.let { Crossings.turn(a.bearing, it.bearing) / 2 } ?: 0.0) }
    }
}

/** Finds the turns along a route and sorts the roads of a crossing into its streets. The road
 *  graph stays out of here, so this is tested on its own. */
object Crossings {
    internal const val ARM_NEAR_M = 12.0
    internal const val ARM_FAR_M = 50.0
    /** The line turns this much or more at a turn, degrees. */
    private const val TURN_DEG = 45.0
    /** Roads that run off within this of each other are one street. */
    private const val SAME_DEG = 25.0
    /** A street of the crossing is the route's within this. */
    private const val ROUTE_DEG = 40.0

    /** From bearing [a] to [b], -180 to 180, positive to the right. */
    internal fun turn(a: Double, b: Double): Double = ((b - a) % 360.0 + 540.0) % 360.0 - 180.0

    /** Where the line turns a corner, meters along it: the middle of each bend. */
    fun turns(line: List<LatLng>, cum: DoubleArray, samples: List<LaneProfiles.Sample>): List<Double> {
        val out = ArrayList<Double>()
        for (i in 1 until samples.size - 1) {
            val m = samples[i].m
            if (abs(turn(samples[i - 1].bearingDeg, samples[i + 1].bearingDeg)) < TURN_DEG - 10 || out.isNotEmpty() && m - out.last() < LaneProfiles.STEP_M) continue
            val at = (-9..9).map { m + it * 5.0 }.filter { it in 0.0..cum.last() }
            val bends = at.map { abs(StepAudit.bendAt(line, cum, it)) }
            val most = bends.maxOrNull() ?: continue
            if (most < TURN_DEG) continue
            val mid = at.filterIndexed { k, _ -> bends[k] > most - 5 }.average()
            if (out.isEmpty() || mid - out.last() > LaneProfiles.STEP_M) out += mid
        }
        return out
    }

    /** The lanes of a road toward the end and toward the start of its points, from its tags; null
     *  where the map does not say. Two lanes both ways together are one each way. */
    fun lanes(twoWay: Boolean, tag: (String) -> String?): Pair<Int, Int>? {
        fun way(back: Boolean) = LaneProfiles.laneTags(twoWay, back, tag).let { (n, t) -> if (n > 0) n else t?.split('|')?.size ?: 0 }
        val f = way(false)
        if (!twoWay) return if (f > 0) f to 0 else null
        val b = way(true)
        if (f > 0 && b > 0) return f to b
        val all = tag("lanes")?.trim()?.toIntOrNull() ?: 0
        return when {
            f == 0 && b == 0 && all == 2 -> 1 to 1
            f > 0 && all > f -> f to all - f
            b > 0 && all > b -> all - b to b
            else -> null
        }
    }

    /**
     * The crossing of [ways] around [center], where the route along [line] turns at [atM]; null when
     * it is a bend and not a crossing, when a street has more than two carriageways, or when the
     * route's own two streets are not among them.
     */
    fun of(ways: List<Crossing.Way>, center: LatLng, line: List<LatLng>, cum: DoubleArray, atM: Double, leftSide: Boolean): Crossing? {
        val groups = ArrayList<MutableList<Crossing.Way>>()
        for (w in ways.filter { it.line.size > 1 }) {
            val g = groups.firstOrNull { abs(turn(it[0].bearing, w.bearing)) < SAME_DEG }
            if (g == null) groups += mutableListOf(w) else g += w
        }
        if (groups.size < 3) return null
        for (g in groups) {
            if (g.size > 2) return null
            if (g.size == 2 && (g.any { it.lanesIn > 0 && it.lanesOut > 0 } || (g[0].lanesIn > 0) == (g[1].lanesIn > 0))) return null
        }
        val arms = groups.map { Crossing.Arm(it) }.sortedBy { (it.bearing + 360.0) % 360.0 }
        fun at(m: Double) = RouteProjection.pointAt(line, cum, m.coerceIn(0.0, cum.last()))
        val back = at(atM - ARM_NEAR_M).bearingTo(at(atM - ARM_FAR_M))
        val on = at(atM + ARM_NEAR_M).bearingTo(at(atM + ARM_FAR_M))
        fun arm(brg: Double, has: (Crossing.Arm) -> Int) = arms.indices.filter { has(arms[it]) > 0 && abs(turn(arms[it].bearing, brg)) < ROUTE_DEG }
            .minByOrNull { abs(turn(arms[it].bearing, brg)) }
        val from = arm(back) { it.lanesIn } ?: return null
        val onto = arm(on) { it.lanesOut } ?: return null
        return if (from == onto) null else Crossing(atM, center, arms, from, onto, leftSide)
    }

    /** The middle of [nodes]. */
    fun middle(nodes: List<LatLng>): LatLng = LatLng(nodes.sumOf { it.lat } / nodes.size, nodes.sumOf { it.lng } / nodes.size)
}
