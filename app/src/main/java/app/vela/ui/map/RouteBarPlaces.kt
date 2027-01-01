package app.vela.ui.map

import app.vela.core.data.MapDataSource
import app.vela.core.model.LatLng
import app.vela.core.model.Place
import app.vela.core.model.Route
import app.vela.core.model.distanceTo
import app.vela.core.nav.RouteBar
import app.vela.core.nav.RouteBarStops
import app.vela.ui.AppTune
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The fuel stations on the phone's route bar (SPEC 10.2). Reads them from the downloaded place
 * packs, or with one Google search for a stretch no pack covers, and keeps the ones the open router
 * says are a short detour ([RouteBarStops]). One stretch at a time, as it comes near.
 */
internal class RouteBarPlaces(
    private val scope: CoroutineScope,
    private val dataSource: MapDataSource,
    private val packs: suspend (LatLng) -> List<Place>,
    private val onChange: () -> Unit,
) {
    private var key: String? = null
    private val asked = HashSet<Int>()
    private var job: Job? = null
    private val found = LinkedHashMap<String, Place>()

    /** The stations known for the current route, a new list whenever it grows. */
    var stops: List<RouteBar.Stop> = emptyList()
        private set

    fun place(id: String): Place? = found[id]

    fun clear() {
        job?.cancel()
        job = null
        key = null
        asked.clear()
        found.clear()
        stops = emptyList()
    }

    /** Make sure the stations from the car to [aheadM] past it are on their way. Called on every
     *  tick of the drive; does nothing while they are. */
    fun want(route: Route, traveledM: Double, aheadM: Double) {
        if (!AppTune.on("barFuel", true)) { if (key != null) clear(); return }
        val poly = route.polyline
        val k = "${poly.first()}|${poly.last()}|${poly.size}|${route.distanceMeters.toInt()}"
        if (k != key) { clear(); key = k }
        if (job?.isActive == true) return
        val total = route.distanceMeters
        val next = RouteBarStops.chunks(traveledM, traveledM + aheadM + RouteBar.WINDOW_M, total).firstOrNull { it !in asked } ?: return
        asked += next
        job = scope.launch {
            val kept = try { withContext(Dispatchers.IO) { load(poly, next) } } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
            if (key != k) return@launch
            if (kept.isNotEmpty()) {
                for ((p, _) in kept) found[p.id] = p
                stops = (stops + kept.map { it.second }).distinctBy { it.id }.sortedBy { it.atM }
            }
            job = null
            onChange()
        }
    }

    private suspend fun load(poly: List<LatLng>, chunk: Int): List<Pair<Place, RouteBar.Stop>> {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val cum = RouteBar.cumulative(poly)
        val at = RouteBarStops.center(poly, cum, chunk)
        fun fuel(l: List<Place>) = l.filter { UkFuelPrices.isFuelByCategory(it) && !it.permanentlyClosed && !it.temporarilyClosed }
        val local = fuel(packs(at)).filter { it.location.distanceTo(at) < PACK_REACH_M }
        val all = local.ifEmpty {
            fuel(withTimeoutOrNull(SEARCH_MS) { dataSource.searchOnce(app.vela.ui.CategoryQuery.fuel(), at) }.orEmpty())
        }
        val near = RouteBarStops.near(all, poly, cum, chunk, AppTune.value("barFuelOffM", RouteBarStops.MAX_OFF_M).coerceIn(50.0, 3_000.0))
        val priced = if (near.isEmpty()) null else dataSource.detourAlongRoute(poly, near.map { it.place })
        val kept = RouteBarStops.keep(near, priced, AppTune.value("barFuelDetourMin", RouteBarStops.MAX_DETOUR_MIN).coerceIn(1.0, 30.0))
        // Counts only: no name and no coordinate.
        android.util.Log.d(
            "VelaRouteBar",
            "stretch $chunk: ${local.size} in packs, ${all.size} found, ${near.size} near, priced=${priced != null}, ${kept.size} kept in ${android.os.SystemClock.elapsedRealtime() - t0} ms",
        )
        return kept
    }

    /** [p] with what Google lists for it: its fuel price, and its hours. The same place when
     *  nothing is found. */
    suspend fun priced(p: Place): Place {
        val hits = runCatching {
            withTimeoutOrNull(SEARCH_MS) { dataSource.searchOnce(app.vela.ui.CategoryQuery.fuel(), p.location) }
        }.getOrNull().orEmpty()
        val g = hits.filter { UkFuelPrices.isFuelByCategory(it) && it.location.distanceTo(p.location) < SAME_STATION_M }
            .minByOrNull { it.location.distanceTo(p.location) } ?: return p
        return p.copy(
            fuelPrice = p.fuelPrice ?: g.fuelPrice, fuelPriceAt = p.fuelPriceAt ?: g.fuelPriceAt,
            placeType = p.placeType ?: g.placeType, countryCode = p.countryCode ?: g.countryCode,
        )
    }

    private companion object {
        /** A pack whose nearest stations are farther than this from the stretch does not cover it. */
        const val PACK_REACH_M = 15_000.0
        const val SEARCH_MS = 8_000L
        const val SAME_STATION_M = 120.0
    }
}
