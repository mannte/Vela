package app.vela.core.nav

import app.vela.core.model.LatLng
import app.vela.core.model.bearingTo
import app.vela.core.model.distanceTo

/**
 * Builds a [LaneProfile] from road lookups along a route's line: [samples] places a sample every
 * [STEP_M] with the line's heading there, a road engine reads the road at each ([Read]), and
 * [build] joins runs of the same lanes into stretches. The engine and its map stay out of here,
 * so the joining is tested on its own.
 */
object LaneProfiles {
    /** Meters between samples: short enough to catch an exit lane, few enough for a long trip. */
    const val STEP_M = 30.0

    /** A sample [m] meters along the line at [at], heading [bearingDeg]. */
    data class Sample(val m: Double, val at: LatLng, val bearingDeg: Double)

    /** The road at a sample: its `lanes` count (0 when untagged), raw `turn:lanes` value, and
     *  whether traffic drives on the left there. */
    data class Read(val count: Int, val turnLanes: String?, val leftSide: Boolean = false, val road: LaneProfile.Road? = null, val kmh: Double? = null)

    /** A lookup that found no road, for this many samples in a row or fewer, between two of the
     *  same lanes is a miss (a bridge, a kink in the line), and the stretch goes on over it. A
     *  road found without a lane count always ends the stretch. */
    private const val MISSES = 2

    /** Routing regions where traffic drives on the left, by catalog id; a part's id starts with
     *  its parent's and a hyphen. */
    private val LEFT_SIDE = setOf(
        "great-britain", "ireland-and-northern-ireland", "isle-of-man", "guernsey-jersey", "malta", "cyprus",
        "australia", "new-zealand", "cook-islands", "fiji", "kiribati", "nauru", "niue", "papua-new-guinea",
        "pitcairn-islands", "samoa", "solomon-islands", "tokelau", "tonga", "tuvalu",
        "japan", "india", "indonesia", "thailand", "malaysia-singapore-brunei", "bangladesh", "bhutan",
        "east-timor", "maldives", "nepal", "pakistan", "sri-lanka", "china-hong-kong", "china-macau",
        "guyana", "suriname", "bahamas", "jamaica", "us-virgin-islands",
        "south-africa", "south-africa-and-lesotho", "kenya", "tanzania", "botswana", "lesotho", "malawi",
        "mauritius", "mozambique", "namibia", "saint-helena-ascension-and-tristan-da-cunha", "seychelles",
        "swaziland", "uganda", "zambia", "zimbabwe",
    )

    /** Whether traffic drives on the left in the routing region [id]. */
    fun leftSide(id: String): Boolean = LEFT_SIDE.any { id == it || id.startsWith("$it-") }

    fun samples(line: List<LatLng>, step: Double = STEP_M): List<Sample> {
        val out = ArrayList<Sample>()
        var base = 0.0
        var next = step / 2
        for (k in 0 until line.size - 1) {
            val a = line[k]
            val b = line[k + 1]
            val len = a.distanceTo(b)
            if (len <= 0.0) continue
            val brg = a.bearingTo(b)
            while (next <= base + len) {
                val f = (next - base) / len
                out += Sample(next, LatLng(a.lat + (b.lat - a.lat) * f, a.lng + (b.lng - a.lng) * f), brg)
                next += step
            }
            base += len
        }
        return out
    }

    /**
     * The lane count (0 when not mapped) and raw `turn:lanes` of a road for a car going along it,
     * or [back] against it, from its tags ([tag]). The plain `lanes` of a [twoWay] road counts both
     * ways together and how it is split is not known, so only the tags for the car's way count there.
     */
    fun laneTags(twoWay: Boolean, back: Boolean, tag: (String) -> String?): Pair<Int, String?> {
        val way = if (back) ":backward" else ":forward"
        fun of(key: String) = (tag(key + way) ?: if (twoWay) null else tag(key))?.takeIf { it.isNotBlank() }
        return (of("lanes")?.trim()?.toIntOrNull()?.coerceAtLeast(0) ?: 0) to of("turn:lanes")
    }

    /** The lane markings of a `turn:lanes` value in the open router's words, left to right:
     *  `through` is `straight`, `slight_right` is `slight right`, an empty lane is `none`. */
    fun turns(turnLanes: String): List<List<String>> =
        turnLanes.split('|').map { lane ->
            lane.split(';').map { it.trim().lowercase() }.map { t ->
                when (t) {
                    "", "none" -> "none"
                    "through" -> "straight"
                    "reverse" -> "uturn"
                    "merge_to_left", "merge_to_right" -> "straight"
                    else -> t.replace('_', ' ')
                }
            }.distinct()
        }

    /** A way out of (or into) a node of the route's road: its lanes and its line from the node outward. */
    data class Way(val lanes: Int, val line: List<LatLng>)

    /** How far out from the node ways are told apart, and how far a side road is followed, meters. */
    private const val APART_M = 60.0
    const val SIDE_ROAD_M = 260.0

    /**
     * The side roads among the [ways] that leave (or [joins]) the node [atM] meters along [line] ([cum] its cumulative meters),
     * which heads [bearingDeg] there. The one that stays nearest the line is the route's own road.
     * The rest count when they set off within [SIDE_ANGLE_DEG] of it: a sharper one is a turn.
     */
    fun sideRoads(ways: List<Way>, line: List<LatLng>, cum: DoubleArray, atM: Double, bearingDeg: Double, joins: Boolean): List<LaneProfile.SideRoad> {
        if (ways.size < 2) return emptyList()
        val node = ways[0].line[0]
        val mLng = 111_320.0 * kotlin.math.cos(Math.toRadians(node.lat))
        fun dx(p: LatLng) = (p.lng - node.lng) * mLng
        fun dy(p: LatLng) = (p.lat - node.lat) * 111_320.0
        /** The point [m] along a way, or its end. */
        fun out(w: Way, m: Double): LatLng {
            var left = m
            for (k in 0 until w.line.size - 1) {
                val d = w.line[k].distanceTo(w.line[k + 1])
                if (d >= left && d > 0) return LatLng(w.line[k].lat + (w.line[k + 1].lat - w.line[k].lat) * left / d, w.line[k].lng + (w.line[k + 1].lng - w.line[k].lng) * left / d)
                left -= d
            }
            return w.line.last()
        }
        // Only the line near the node, every 10 m: a cloverleaf comes back past it, and a straight
        // road has too few points of its own.
        val near = (-2..20).map { RouteProjection.pointAt(line, cum, (atM + it * 10.0 * (if (joins) -1 else 1)).coerceIn(0.0, cum.last())) }
        fun off(p: LatLng): Double = near.zipWithNext { u, v ->
            val ax = dx(u); val ay = dy(u); val bx = dx(v) - ax; val by = dy(v) - ay
            val l2 = bx * bx + by * by
            val t = if (l2 <= 0) 0.0 else (((dx(p) - ax) * bx + (dy(p) - ay) * by) / l2).coerceIn(0.0, 1.0)
            kotlin.math.hypot(dx(p) - ax - bx * t, dy(p) - ay - by * t)
        }.min()
        val ends = ways.map { out(it, APART_M) }
        val own = ways.indices.minByOrNull { w -> (1..5).sumOf { off(out(ways[w], it * APART_M / 2)) } } ?: return emptyList()
        val back = if (joins) 180.0 else 0.0
        val right = Math.toRadians(bearingDeg + 90.0)
        fun side(p: LatLng) = dx(p) * kotlin.math.sin(right) + dy(p) * kotlin.math.cos(right)
        return ways.indices.filter { it != own }.mapNotNull { i ->
            val set = (node.bearingTo(ends[i]) - bearingDeg - back + 540.0 + 360.0) % 360.0 - 180.0
            if (kotlin.math.abs(set) > SIDE_ANGLE_DEG) return@mapNotNull null
            LaneProfile.SideRoad(atM, joins, side(ends[i]) > side(ends[own]), ways[i].lanes, ways[i].line)
        }
    }

    private const val SIDE_ANGLE_DEG = 50.0

    /** What a step between two roads that do not connect costs in [match], meters off the line. */
    private const val JUMP_M = 300.0

    /**
     * Which road the route is on at each sample, by index into its candidates, -1 where it has
     * none. [offM]: for each sample how far each candidate is from the line. [linked] (i, a, b):
     * whether road b at sample i + 1 is road a at sample i or connects to it. The nearest road alone
     * is wrong in a tunnel, where a street above can lie nearer the line; the street does not
     * connect to the tunnel's road, so a chain of roads that do connect never takes it. [start]:
     * the candidate the first sample is on, when it is known.
     */
    fun match(offM: List<List<Double>>, start: Int? = null, linked: (Int, Int, Int) -> Boolean): List<Int> {
        if (offM.isEmpty()) return emptyList()
        val from = offM.map { IntArray(it.size) { -1 } }
        // Where a sample has no road the chain starts over from the best one so far.
        val gapFrom = IntArray(offM.size) { -1 }
        var cost = offM[0].mapIndexed { b, d -> if (start != null && b != start) d + JUMP_M else d }
        for (i in 1 until offM.size) {
            val best = cost.indices.minByOrNull { cost[it] } ?: -1
            if (offM[i].isEmpty()) gapFrom[i] = best
            val before = cost
            cost = offM[i].mapIndexed { b, d ->
                if (before.isEmpty()) return@mapIndexed d
                var at = best
                var c = before[best] + if (linked(i - 1, best, b)) 0.0 else JUMP_M
                for (a in before.indices) if (a != best && before[a] < c && linked(i - 1, a, b)) { at = a; c = before[a] }
                from[i][b] = at
                c + d
            }
        }
        val out = IntArray(offM.size) { -1 }
        var at = cost.indices.minByOrNull { cost[it] } ?: -1
        for (i in offM.indices.reversed()) {
            out[i] = at
            at = if (at >= 0) from[i][at] else gapFrom[i]
        }
        return out.toList()
    }

    /** Stretches from [samples] and their [reads] (null where no road was found). A sample
     *  stands for the [STEP_M] around it. A read with neither a count nor markings is a gap. */
    fun build(samples: List<Sample>, reads: List<Read?>, step: Double = STEP_M, sideRoads: List<LaneProfile.SideRoad> = emptyList(), crossings: List<Crossing> = emptyList(), lights: List<LatLng> = emptyList()): LaneProfile? {
        val out = ArrayList<LaneProfile.Stretch>()
        var cur: LaneProfile.Stretch? = null
        var missed = 0
        for ((i, s) in samples.withIndex()) {
            val r = reads.getOrNull(i)
            if (r == null && cur != null && missed < MISSES) { missed++; continue }
            val t = r?.turnLanes?.let(::turns)
            val count = when {
                t != null && (r.count <= 0 || r.count == t.size) -> t.size
                r != null && r.count > 0 -> r.count
                else -> 0
            }
            val from = s.m - step / 2
            val to = s.m + step / 2
            if (count < 1) {
                cur?.let(out::add); cur = null; missed = 0
                continue
            }
            val turnsKept = t?.takeIf { it.size == count }
            val c = cur
            cur = if (c != null && c.count == count && c.turns == turnsKept && from <= c.toM + missed * step + 1e-6) c.copy(toM = to)
            else { c?.let(out::add); LaneProfile.Stretch(maxOf(from, 0.0), to, count, turnsKept, r?.leftSide == true) }
            missed = 0
        }
        cur?.let(out::add)
        return if (out.isEmpty()) null else LaneProfile(out, sideRoads.sortedBy { it.atM }, roads(samples, reads, step), crossings, lights)
    }

    /** What kind of road the [samples] are on, equal neighbors as one. */
    private fun roads(samples: List<Sample>, reads: List<Read?>, step: Double): List<LaneProfile.RoadStretch> {
        val out = ArrayList<LaneProfile.RoadStretch>()
        for ((i, s) in samples.withIndex()) {
            val road = reads.getOrNull(i)?.road ?: continue
            val from = maxOf(0.0, s.m - step / 2)
            val last = out.lastOrNull()
            if (last != null && last.road == road && last.kmh == reads[i]?.kmh && from <= last.toM + MISSES * step + 1e-6) out[out.lastIndex] = last.copy(toM = s.m + step / 2)
            else out += LaneProfile.RoadStretch(from, s.m + step / 2, road, reads[i]?.kmh)
        }
        return out
    }

    /** At or above this limit a trunk road counts as a motorway, and a trunk or primary road as a fast one, km/h. */
    private const val MOTORWAY_KMH = 90.0
    private const val FAST_KMH = 80.0

    /** The kind of an OpenStreetMap `highway` value with its posted limit, null when that is not known. */
    fun road(highway: String?, kmh: Double?): LaneProfile.Road = when (highway) {
        "motorway", "motorway_link" -> LaneProfile.Road.MOTORWAY
        "trunk" -> if (kmh == null || kmh >= MOTORWAY_KMH) LaneProfile.Road.MOTORWAY else if (kmh >= FAST_KMH) LaneProfile.Road.FAST else LaneProfile.Road.OTHER
        "trunk_link" -> if (kmh == null || kmh >= FAST_KMH) LaneProfile.Road.FAST else LaneProfile.Road.OTHER
        "primary", "primary_link" -> if (kmh != null && kmh >= FAST_KMH) LaneProfile.Road.FAST else LaneProfile.Road.OTHER
        else -> LaneProfile.Road.OTHER
    }
}
