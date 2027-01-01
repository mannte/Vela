package app.vela.core.nav

import app.vela.core.model.TrafficSpan

/**
 * The time a jam costs, for the route bar's "+7" (SPEC 10.2, The route bar). Google's route reply
 * lists its jams ("Slowdown on J St, 8 min delay") beside the congested stretches, each with its
 * delay and where it lies along the route. A stretch no listed jam covers has no number: what the
 * whole trip loses says nothing about it, since most of that is on roads drawn as clear.
 */
object JamDelays {
    /** One jam of the reply, in meters along the route, costing [delayS] seconds. */
    data class Jam(val startM: Double, val lengthM: Double, val delayS: Double)

    /** Stretches of one jam lie no farther apart than this. */
    const val JAM_GAP_M = 1_000.0

    /** [spans], each with the delay of the jam it shares the most road with. */
    fun mark(spans: List<TrafficSpan>, jams: List<Jam>): List<TrafficSpan> = spans.map { s ->
        fun shared(j: Jam) = minOf(s.startMeters + s.lengthMeters, j.startM + j.lengthM) - maxOf(s.startMeters, j.startM)
        val jam = jams.filter { it.delayS > 0.0 && shared(it) > 0.0 }.maxByOrNull(::shared)
        if (jam == null) s else s.copy(delaySeconds = jam.delayS)
    }

    /** The stretches of [spans] with a delay, in order, grouped by jam: stretches near each other
     *  with the same delay are one. */
    fun jams(spans: List<TrafficSpan>): List<List<TrafficSpan>> {
        val out = ArrayList<ArrayList<TrafficSpan>>()
        for (s in spans.filter { it.delaySeconds != null }.sortedBy { it.startMeters }) {
            val last = out.lastOrNull()?.last()
            if (last != null && last.delaySeconds == s.delaySeconds && s.startMeters - (last.startMeters + last.lengthMeters) <= JAM_GAP_M) out.last() += s
            else out += arrayListOf(s)
        }
        return out
    }

    /** [spans] with the delays of [read], the same road's spans from a fresher reply, where they
     *  overlap. A stretch [read] says nothing about has none: its old number may be out of date. */
    fun carry(spans: List<TrafficSpan>, read: List<TrafficSpan>): List<TrafficSpan> {
        val fresh = mark(spans.map { it.copy(delaySeconds = null) }, read.mapNotNull { r -> r.delaySeconds?.let { Jam(r.startMeters, r.lengthMeters, it) } })
        return spans.zip(fresh) { s, f -> if (s.delaySeconds == f.delaySeconds) s else f }
    }
}
