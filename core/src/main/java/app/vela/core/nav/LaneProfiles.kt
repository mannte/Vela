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
    data class Read(val count: Int, val turnLanes: String?, val leftSide: Boolean = false)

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

    /** Stretches from [samples] and their [reads] (null where no road was found). A sample
     *  stands for the [STEP_M] around it. A read with neither a count nor markings is a gap. */
    fun build(samples: List<Sample>, reads: List<Read?>, step: Double = STEP_M): LaneProfile? {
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
        return if (out.isEmpty()) null else LaneProfile(out)
    }
}
