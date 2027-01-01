package app.vela.core.nav

import app.vela.core.model.LatLng
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * The streets of a [Crossing] around the route's own lanes (SPEC 10.2, Whole crossings): the other
 * streets with their lanes, the oncoming lanes of the route's two streets, the surface between them
 * all and its stop lines. [LaneBand] draws the route's own lanes up to the crossing and past it,
 * and the blue band over it.
 *
 * Everything is in meters on [g]round. The route line runs in a lane and the map has each road's
 * line down its middle, so the other streets move over by what fits both of the route's streets.
 */
internal class CrossingBand(
    private val g: LaneBand.Ground, private val path: LaneBand.Path, private val crossing: Crossing,
    /** Where the corner is on the route, and a lane's drawn width. */
    private val nodeM: Double, private val lane: Double,
    /** The route's lanes before and after: their left and right edge, meters right of the line. */
    before: Pair<Double, Double>, after: Pair<Double, Double>,
) {
    /** A street as it meets the crossing: from [x], [y] outward along [ux], [uy], and its edges,
     *  meters right of that, looking outward. */
    private class Mouth(val x: Double, val y: Double, val ux: Double, val uy: Double, val lo: Double, val hi: Double) {
        var d = 0.0
        fun at(t: Double, across: Double) = doubleArrayOf(x + ux * t + uy * across, y + uy * t - ux * across)
    }

    /** One carriageway of another street: its line, and its left edge, meters right of that line. */
    private class Lanes(val arm: Int, val line: LaneBand.Path, val startM: Double, val left: Double, val leftCount: Int, val rightCount: Int, val inLeft: Boolean, val inRight: Boolean)

    private val right = !crossing.leftSide
    private val corner = path.at(nodeM)
    private val into = dir(path.at(nodeM - FAR), path.at(nodeM - NEAR))
    private val out = dir(path.at(nodeM + NEAR), path.at(nodeM + FAR))
    private val moveX: Double
    private val moveY: Double
    private val mouths: List<Mouth>
    private val others = ArrayList<Lanes>()
    /** The oncoming lanes of the street the route comes in on and the one it takes, and the room
     *  between them and the route's own. */
    private val facing: List<Pair<Int, Double>>

    /** Whether the streets lie so that they can be drawn. */
    val fits: Boolean
    /** The route's own lanes stop here and go on here, meters along it. */
    val stopM: Double
    val goM: Double

    init {
        val from = crossing.arms[crossing.from]; val onto = crossing.arms[crossing.onto]
        fun mid(e: Pair<Double, Double>) = (e.first + e.second) / 2
        /** How far right of a two-way road's line the lanes one way lie. */
        fun own(a: Crossing.Arm, facing: Int) = if (a.ways.size == 1) facing * lane / 2 * (if (right) 1 else -1) else 0.0
        val a = mid(before) - own(from, from.lanesOut); val b = mid(after) - own(onto, onto.lanesIn)
        val det = into[1] * -out[0] + into[0] * out[1]
        fits = abs(det) > 0.35
        moveX = if (fits) (a * -out[0] + into[0] * b) / det else 0.0
        moveY = if (fits) (into[1] * b - out[1] * a) / det else 0.0
        facing = listOf(room(from, before, into, -1.0), room(onto, after, out, 1.0))
        val cx = g.of(crossing.center)[0] + moveX; val cy = g.of(crossing.center)[1] + moveY
        mouths = crossing.arms.mapIndexed { i, arm ->
            when (i) {
                // Looking outward from the crossing, the street the route comes in on is the other way around.
                crossing.from -> span(before, facing[0]).let { Mouth(corner[0], corner[1], -into[0], -into[1], -it.second, -it.first) }
                crossing.onto -> span(after, facing[1]).let { Mouth(corner[0], corner[1], out[0], out[1], it.first, it.second) }
                else -> other(i, arm, cx, cy)
            }
        }
        // Each street begins where it is clear of the ones beside it.
        for ((i, m) in mouths.withIndex()) {
            val next = mouths[(i + 1) % mouths.size]; val prev = mouths[(i + mouths.size - 1) % mouths.size]
            m.d = (maxOf(meet(m, m.hi, next, next.lo), meet(m, m.lo, prev, prev.hi)) + CLEAR_M).coerceIn(CLEAR_M, MOST_M)
        }
        for (i in listOf(crossing.from, crossing.onto)) mouths[i].d = mouths[i].d.coerceAtLeast(LEAST_M)
        stopM = nodeM - mouths[crossing.from].d
        goM = nodeM + mouths[crossing.onto].d
    }

    private fun dir(a: DoubleArray, b: DoubleArray): DoubleArray {
        val x = b[0] - a[0]; val y = b[1] - a[1]; val l = hypot(x, y)
        return if (l > 1e-6) doubleArrayOf(x / l, y / l) else doubleArrayOf(0.0, 1.0)
    }

    /** The oncoming lanes beside the route's own on its street [arm], and the room between. */
    private fun room(arm: Crossing.Arm, edges: Pair<Double, Double>, along: DoubleArray, way: Double): Pair<Int, Double> {
        val n = if (way < 0) arm.lanesOut else arm.lanesIn
        if (arm.ways.size < 2 || n == 0) return n to 0.0
        val mine = arm.ways.first { (if (way < 0) it.lanesIn else it.lanesOut) > 0 }; val other = arm.ways.first { it !== mine }
        // As far apart as the map has the two carriageways, which drawn this wide may leave none.
        fun across(w: Crossing.Way) = RouteProjection.pointAt(w.line, RouteProjection.cumulative(w.line), FAR).let { g.of(it) }.let { (it[0] - corner[0]) * along[1] - (it[1] - corner[1]) * along[0] }
        val apart = abs(across(other) - across(mine))
        return n to (apart - (edges.second - edges.first) / 2 - n * lane / 2).coerceIn(MEDIAN_M, MEDIAN_MOST_M)
    }

    /** From edge to edge of a route's street, its oncoming lanes included, looking the route's way. */
    private fun span(e: Pair<Double, Double>, f: Pair<Int, Double>): Pair<Double, Double> {
        val more = if (f.first > 0) f.second + f.first * lane else 0.0
        return if (right) e.first - more to e.second else e.first to e.second + more
    }

    /** Another street: its carriageways go into [others], and it is as wide as they are together. */
    private fun other(i: Int, arm: Crossing.Arm, cx: Double, cy: Double): Mouth {
        val u = arm.ways.map { w -> RouteProjection.cumulative(w.line).let { c -> dir(g.of(RouteProjection.pointAt(w.line, c, NEAR)), g.of(RouteProjection.pointAt(w.line, c, FAR))) } }
            .reduce { a, b -> dir(doubleArrayOf(0.0, 0.0), doubleArrayOf(a[0] + b[0], a[1] + b[1])) }
        /** How far right of the crossing's middle a way runs, out on the street. */
        fun across(w: Crossing.Way) = g.of(RouteProjection.pointAt(w.line, RouteProjection.cumulative(w.line), FAR)).let { (it[0] + moveX - cx) * u[1] - (it[1] + moveY - cy) * u[0] }
        fun lay(w: Crossing.Way, center: Double) {
            val inLeft = right // Traffic toward the crossing is on the left, looking outward, where it drives on the right.
            val n = w.lanesIn + w.lanesOut
            val l = if (inLeft) w.lanesIn else w.lanesOut
            // Its line begins behind the crossing, so it can start anywhere.
            val s = g.of(w.line[0]); val sx = s[0] + moveX; val sy = s[1] + moveY
            val pts = listOf(g.at(doubleArrayOf(sx - u[0] * BACK_M, sy - u[1] * BACK_M))) + w.line.map { g.of(it).let { q -> g.at(doubleArrayOf(q[0] + moveX, q[1] + moveY)) } }
            val cum = RouteProjection.cumulative(pts)
            val line = LaneBand.Path(g, pts, cum, 0.0, cum.last(), LaneBand.POINT_CITY_M)
            val startM = BACK_M - ((sx - cx) * u[0] + (sy - cy) * u[1])
            others += Lanes(i, line, startM, center - across(w) - n * lane / 2, l, n - l, inLeft, !inLeft)
        }
        if (arm.ways.size == 1) {
            val w = arm.ways[0]; val c = across(w); val half = (w.lanesIn + w.lanesOut) * lane / 2
            lay(w, c)
            return Mouth(cx, cy, u[0], u[1], c - half, c + half)
        }
        val (l, r) = arm.ways.sortedBy { if ((it.lanesIn > 0) == right) 0 else 1 }
        val nl = l.lanesIn + l.lanesOut; val nr = r.lanesIn + r.lanesOut
        val mid = (across(l) + across(r)) / 2
        val apart = maxOf(abs(across(r) - across(l)), (nl + nr) * lane / 2 + MEDIAN_M)
        lay(l, mid - apart / 2); lay(r, mid + apart / 2)
        return Mouth(cx, cy, u[0], u[1], mid - apart / 2 - nl * lane / 2, mid + apart / 2 + nr * lane / 2)
    }

    /** How far out along [a] its edge at [across] meets the edge of [b] at [bAcross]; 0 where the two
     *  run on in line or never meet. */
    private fun meet(a: Mouth, across: Double, b: Mouth, bAcross: Double): Double {
        val det = a.ux * b.uy - a.uy * b.ux
        if (abs(det) < 0.35) return 0.0
        val p = a.at(0.0, across); val q = b.at(0.0, bAcross)
        return ((q[0] - p[0]) * b.uy - (q[1] - p[1]) * b.ux) / det
    }

    /** The point [across] meters right of the route's line at [m]. */
    private fun beside(m: Double, across: Double): DoubleArray {
        val c = path.at(m); val u = path.normal(m)
        return doubleArrayOf(c[0] + u[0] * across, c[1] + u[1] * across)
    }

    /** What the drawing gets: the surface, the other lanes, their edges and lane lines. [edges] gives
     *  the route's own left and right edge at a place along it, meters right of the line. */
    fun draw(start: Double, end: Double, space: Double, edges: (Double) -> Pair<Double, Double>, sides: MutableList<LaneBand.Ribbon>, lines: MutableList<LaneBand.Stroke>, dashes: MutableList<LaneBand.Stroke>) {
        fun stroke(p: List<DoubleArray>, into: MutableList<LaneBand.Stroke>) { if (p.size > 1) into += LaneBand.Stroke(p.map(g::at)) }
        // The surface, around its middle from street to street, and the curbs between them.
        val ends = mouths.mapIndexed { i, m ->
            // The route's own streets end where their lanes do, the line's bend included.
            val at = when (i) { crossing.from -> stopM; crossing.onto -> goM; else -> return@mapIndexed m.at(m.d, m.lo) to m.at(m.d, m.hi) }
            val e = span(edges(at), if (i == crossing.from) facing[0] else facing[1])
            if (i == crossing.from) beside(at, e.second) to beside(at, e.first) else beside(at, e.first) to beside(at, e.second)
        }
        val rim = ArrayList<DoubleArray>()
        for ((i, e) in ends.withIndex()) {
            rim += e.first; rim += e.second
            stroke(listOf(e.second, ends[(i + 1) % ends.size].first), lines)
        }
        rim += rim[0]
        val middle = doubleArrayOf(rim.dropLast(1).sumOf { it[0] } / (rim.size - 1), rim.dropLast(1).sumOf { it[1] } / (rim.size - 1))
        sides += LaneBand.Ribbon(rim.map(g::at), rim.map { g.at(middle) }, rim.map { 1.0 })

        /** Lanes along a line: [at] gives a point [t] meters out, [k] lanes from the left edge. */
        fun lay(n: Int, divider: Int, stopFrom: Int, stopTo: Int, length: Double, at: (Double, Double) -> DoubleArray) {
            val t = (0..(length / space).toInt()).map { it * space }
            if (t.size < 2 || n < 1) return
            // Cut short by the end of the drawing, it is not faded: that is behind the car.
            val fadeFrom = ARM_M - FADE_M
            sides += LaneBand.Ribbon(t.map { g.at(at(it, 0.0)) }, t.map { g.at(at(it, n.toDouble())) }, t.map { (1 - (it - fadeFrom) / FADE_M).coerceIn(0.0, 1.0) })
            val near = t.filter { it <= fadeFrom }; val far = t.filter { it in fadeFrom..fadeFrom + FADE_M / 2 }
            for (k in 0..n) {
                val to = if (k == 0 || k == n || k == divider) lines else dashes
                stroke(near.map { at(it, k.toDouble()) }, to)
                if (far.size > 1) to += LaneBand.Stroke(far.map { g.at(at(it, k.toDouble())) }, 0.4)
            }
            if (stopTo > stopFrom) stroke(listOf(at(0.0, stopFrom.toDouble()), at(0.0, stopTo.toDouble())), lines)
        }
        for (o in others) {
            val n = o.leftCount + o.rightCount
            val from = o.startM + mouths[o.arm].d
            lay(n, o.leftCount, if (o.inLeft) 0 else o.leftCount, if (o.inLeft) o.leftCount else n, minOf(ARM_M, o.line.length - from)) { t, k ->
                val c = o.line.at(from + t); val u = o.line.normal(from + t); val x = o.left + k * lane
                doubleArrayOf(c[0] + u[0] * x, c[1] + u[1] * x)
            }
        }
        for ((way, f) in listOf(-1, 1).zip(facing)) {
            val n = f.first
            val from = if (way < 0) stopM else goM
            val length = minOf(ARM_M, if (way < 0) from - start else end - from)
            // Away from the crossing on the street the route came by, toward it on the one it takes.
            lay(n, -1, 0, if (way > 0) n else 0, length) { t, k ->
                val m = from + way * t
                val e = edges(m)
                beside(m, if (right) e.first - f.second - k * lane else e.second + f.second + k * lane)
            }
        }
        // The route's own stop line.
        edges(stopM).let { stroke(listOf(beside(stopM, it.first), beside(stopM, it.second)), lines) }
    }

    /** The bearing each street is drawn at, for the tests, degrees. */
    internal fun bearings(): List<Double> = mouths.map { Math.toDegrees(atan2(it.ux, it.uy)) }

    companion object {
        /** A street's direction is taken between these, meters from the corner. */
        private const val NEAR = 15.0
        private const val FAR = 40.0
        /** The streets are drawn this far, fading out over the last [FADE_M]. */
        const val ARM_M = 90.0
        const val FADE_M = 50.0
        /** Room between two carriageways: at least, and at most. */
        private const val MEDIAN_M = 1.0
        private const val MEDIAN_MOST_M = 12.0
        /** A street begins this far past the corner it makes with the next one, and never farther out. */
        private const val CLEAR_M = 2.0
        private const val MOST_M = 50.0
        /** The route's own lanes stop at least this far from the corner, where the line starts to bend. */
        private const val LEAST_M = 15.0
        private const val BACK_M = 60.0
    }
}
