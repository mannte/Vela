package app.vela.core.nav

import app.vela.core.model.LatLng
import app.vela.core.model.Place

/**
 * Which fuel stations, chargers and rest stops stand on the route bar (SPEC 10.2).
 *
 * The route is read a [CHUNK_M] stretch at a time, as the car or the driver's finger gets near it,
 * so a long trip costs nothing for the road nobody looks at. A station counts when it is close to
 * the line and the router says it costs little: a station on the far carriageway of a motorway
 * sits 50 m from the line and is a long way round.
 */
object RouteBarStops {
    /** The length of route read at once. */
    const val CHUNK_M = 10_000.0

    /** Farthest a station may sit from the line. */
    const val MAX_OFF_M = 1_000.0

    /** Most driving time a station may add. */
    const val MAX_DETOUR_MIN = 4.0

    /** With no answer from the router a station has to be this close to the line. */
    const val UNPRICED_OFF_M = 60.0

    /** The stretches that hold the route from [fromM] to [toM]. */
    fun chunks(fromM: Double, toM: Double, totalM: Double): IntRange {
        if (totalM <= 0.0 || fromM >= totalM) return IntRange.EMPTY
        val last = ((totalM - 1.0) / CHUNK_M).toInt()
        return (fromM.coerceAtLeast(0.0) / CHUNK_M).toInt()..minOf(last, (toM.coerceAtLeast(fromM) / CHUNK_M).toInt())
    }

    /** The line of stretch [chunk], for a search along it. */
    fun line(poly: List<LatLng>, cum: DoubleArray, chunk: Int): List<LatLng> {
        val from = chunk * CHUNK_M
        val to = minOf(from + CHUNK_M, cum.last())
        val n = ((to - from) / LINE_STEP_M).toInt().coerceAtLeast(1)
        return (0..n).map { RouteProjection.pointAt(poly, cum, from + (to - from) * it / n) }
    }

    private const val LINE_STEP_M = 200.0

    /** The middle of stretch [chunk], where its stations are looked for. */
    fun center(poly: List<LatLng>, cum: DoubleArray, chunk: Int): LatLng =
        RouteProjection.pointAt(poly, cum, minOf((chunk + 0.5) * CHUNK_M, cum.last()))

    /** A station near the line: where along it, and whether it is right beside it. */
    data class Near(val place: Place, val atM: Double, val beside: Boolean)

    /** The [places] within [maxOffM] of the route whose nearest point is in stretch [chunk], in
     *  travel order. */
    fun near(places: List<Place>, poly: List<LatLng>, cum: DoubleArray, chunk: Int, maxOffM: Double = MAX_OFF_M): List<Near> =
        places.mapNotNull { p ->
            val at = RouteProjection.alongMeters(poly, cum, p.location, maxOffM) ?: return@mapNotNull null
            if ((at / CHUNK_M).toInt() != chunk) return@mapNotNull null
            Near(p, at, RouteProjection.alongMeters(poly, cum, p.location, UNPRICED_OFF_M) != null)
        }.sortedBy { it.atM }

    /** The stations of [near] that go on the bar. [priced] is the router's answer, null when there
     *  was none: then only the ones beside the road stay, with no detour to show. */
    fun keep(near: List<Near>, priced: List<Place>?, maxDetourMin: Double = MAX_DETOUR_MIN, kind: (Place) -> RouteBar.StopKind = { RouteBar.StopKind.FUEL }): List<Pair<Place, RouteBar.Stop>> {
        val byId = priced?.associateBy { it.id }
        return near.mapNotNull { n ->
            val p = byId?.get(n.place.id) ?: n.place
            val detour = p.detourSeconds
            val ok = if (detour != null) detour <= maxDetourMin * 60.0 else byId == null && n.beside
            if (ok) p to RouteBar.Stop(p.id, n.atM, detour, kind(p)) else null
        }
    }
}
