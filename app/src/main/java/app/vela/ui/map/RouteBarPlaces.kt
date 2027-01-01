package app.vela.ui.map

import app.vela.core.data.AlongRouteDetour
import app.vela.core.data.MapDataSource
import app.vela.core.data.OverpassRoadStops
import app.vela.core.model.CarProfile
import app.vela.core.model.LatLng
import app.vela.core.model.Place
import app.vela.core.model.Route
import app.vela.core.model.distanceTo
import app.vela.core.nav.RoadStop
import app.vela.core.nav.RoadStops
import app.vela.core.nav.RouteBar
import app.vela.core.nav.RouteBarStops
import app.vela.ui.AppTune
import app.vela.ui.MyCar
import app.vela.ui.RouteBarPref
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The places to stop on the phone's route bar (SPEC 10.2): gas stations or chargers, whichever the
 * car needs, and rest stops. Gas stations come from the downloaded place packs, or with one Google
 * search for a stretch no pack covers. Chargers, rest stops and the fuels a station sells come from
 * OpenStreetMap. The ones the open router says are a short detour stay ([RouteBarStops]). One
 * stretch at a time, as it comes near.
 */
internal class RouteBarPlaces(
    private val scope: CoroutineScope,
    private val dataSource: MapDataSource,
    private val http: okhttp3.OkHttpClient,
    private val packs: suspend (LatLng) -> List<Place>,
    /** The name for a charger or a rest stop the map has none for. */
    private val unnamed: (RoadStop.Kind) -> String,
    private val onChange: () -> Unit,
) {
    /** What to look for. A change starts the route over. */
    private data class Want(val gas: Boolean, val chargers: Boolean, val rest: Boolean, val fuel: CarProfile.Fuel?, val car: CarProfile)

    private var key: String? = null
    private val asked = HashSet<Int>()

    /** Stretches the map server did not answer for: when to ask again, and how often it was. */
    private val again = HashMap<Int, Pair<Long, Int>>()
    private var job: Job? = null
    private val found = LinkedHashMap<String, Place>()

    /** The stops known for the current route, a new list whenever it grows. */
    var stops: List<RouteBar.Stop> = emptyList()
        private set

    fun place(id: String): Place? = found[id]

    fun clear() {
        job?.cancel()
        job = null
        key = null
        asked.clear()
        again.clear()
        found.clear()
        stops = emptyList()
    }

    private fun wanted(): Want {
        val car = MyCar.profile.value
        val stops = RouteBarPref.stops.value
        val online = AppTune.on("barRoadStops", true)
        return Want(
            gas = stops && car.fillsUp && AppTune.on("barFuel", true),
            chargers = stops && car.charges && online,
            rest = RouteBarPref.restStops.value && online,
            fuel = car.wantedFuel.takeIf { RouteBarPref.onlyMyFuel.value && online },
            car = car,
        )
    }

    /** Make sure the stops from the car to [aheadM] past it are on their way. Called on every
     *  tick of the drive; does nothing while they are. */
    fun want(route: Route, traveledM: Double, aheadM: Double, windowM: Double = RouteBar.WINDOW_M) {
        val w = wanted()
        if (!w.gas && !w.chargers && !w.rest) { if (key != null) clear(); return }
        val poly = route.polyline
        val k = "${poly.first()}|${poly.last()}|${poly.size}|${route.distanceMeters.toInt()}|$w"
        if (k != key) { clear(); key = k }
        if (job?.isActive == true) return
        val now = android.os.SystemClock.elapsedRealtime()
        val next = RouteBarStops.chunks(traveledM, traveledM + aheadM + windowM, route.distanceMeters)
            .firstOrNull { it !in asked || (again[it]?.first ?: Long.MAX_VALUE) <= now } ?: return
        asked += next
        val tries = (again.remove(next)?.second ?: 0) + 1
        job = scope.launch {
            val got = try { withContext(Dispatchers.IO) { load(poly, next, w) } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (key != k) return@launch
            if (got?.answered == false && tries < MAX_TRIES) again[next] = android.os.SystemClock.elapsedRealtime() + AGAIN_MS to tries
            val kept = got?.kept.orEmpty()
            if (kept.isNotEmpty()) {
                for ((p, _) in kept) found[p.id] = p
                stops = (stops + kept.map { it.second }).distinctBy { it.id }.sortedBy { it.atM }
            }
            job = null
            onChange()
        }
    }

    /** [answered] false: the map server gave no answer, so chargers and rest stops are missing. */
    private class Loaded(val kept: List<Pair<Place, RouteBar.Stop>>, val answered: Boolean)

    private suspend fun load(poly: List<LatLng>, chunk: Int, w: Want): Loaded {
        val t0 = android.os.SystemClock.elapsedRealtime()
        val cum = RouteBar.cumulative(poly)
        val offM = AppTune.value("barFuelOffM", RouteBarStops.MAX_OFF_M).coerceIn(50.0, 3_000.0)
        val kinds = buildSet {
            if (w.gas && w.fuel != null) add(RoadStop.Kind.FUEL)
            if (w.chargers) add(RoadStop.Kind.CHARGER)
            if (w.rest) add(RoadStop.Kind.REST)
        }
        val mapped = if (kinds.isEmpty()) emptyList()
        else OverpassRoadStops.fetch(http, RouteBarStops.line(poly, cum, chunk), kinds, offM.toInt())
        val road = mapped.orEmpty()
        val gas = if (w.gas) gas(RouteBarStops.center(poly, cum, chunk)) else emptyList()
        val mine = if (w.fuel == null) gas else gas.filterNot { RoadStops.lacks(it.location, road, w.fuel) }
        val fastKw = AppTune.value("barFastKw", CarProfile.FAST_KW).coerceIn(3.0, 400.0)
        val byId = road.associateBy { it.id }
        val chargers = road.filter { it.kind == RoadStop.Kind.CHARGER && RoadStops.suits(it, w.car, fastKw) }.map { it.toPlace(w.car) }
        val rests = road.filter { it.kind == RoadStop.Kind.REST }.map { it.toPlace(w.car) }
        fun near(l: List<Place>) = RouteBarStops.near(l, poly, cum, chunk, offM)
        // One question to the router holds MAX_PLACES: gas stations and rest stops first, chargers
        // in the room that is left.
        val fixed = near(mine + rests)
        val near = fixed + RoadStops.thin(
            near(chargers), { id -> byId[id]?.let { RoadStops.strength(it, w.car) } ?: 0.0 }, max = AlongRouteDetour.MAX_PLACES - fixed.size,
        )
        val priced = if (near.isEmpty()) null else dataSource.detourAlongRoute(poly, near.map { it.place })
        val kept = RouteBarStops.keep(near, priced, AppTune.value("barFuelDetourMin", RouteBarStops.MAX_DETOUR_MIN).coerceIn(1.0, 30.0)) {
            when (byId[it.id]?.kind) {
                RoadStop.Kind.CHARGER -> RouteBar.StopKind.CHARGER
                RoadStop.Kind.REST -> RouteBar.StopKind.REST
                else -> RouteBar.StopKind.FUEL
            }
        }
        // Counts only: no name and no coordinate.
        android.util.Log.d(
            "VelaRouteBar",
            "stretch $chunk: ${gas.size} gas, ${gas.size - mine.size} without my fuel, map ${if (mapped == null) "no answer" else "${road.size}"}, " +
                "${chargers.size} chargers, ${rests.size} rest stops, ${near.size} near, priced=${priced != null}, kept ${kept.groupingBy { it.second.kind }.eachCount()} " +
                "in ${android.os.SystemClock.elapsedRealtime() - t0} ms",
        )
        return Loaded(kept, answered = mapped != null)
    }

    private suspend fun gas(at: LatLng): List<Place> {
        fun fuel(l: List<Place>) = l.filter { UkFuelPrices.isFuelByCategory(it) && !it.permanentlyClosed && !it.temporarilyClosed }
        val local = fuel(packs(at)).filter { it.location.distanceTo(at) < PACK_REACH_M }
        return local.ifEmpty {
            fuel(withTimeoutOrNull(SEARCH_MS) { dataSource.searchOnce(app.vela.ui.CategoryQuery.fuel(), at) }.orEmpty())
        }
    }

    /** As the stop card shows it: a charger's plugs and output stand where a place has its category. */
    private fun RoadStop.toPlace(car: CarProfile): Place {
        val detail = if (kind != RoadStop.Kind.CHARGER) null else {
            val kw = RoadStops.outputFor(this, car)?.let { "${Math.round(it)} kW" }
            (RoadStops.plugsFor(this, car).map { PLUG_NAMES.getValue(it) } + listOfNotNull(kw)).joinToString(" · ").ifEmpty { null }
        }
        return Place(id = id, name = name ?: unnamed(kind), location = loc, category = detail)
    }

    fun kindOf(id: String): RouteBar.StopKind? = stops.firstOrNull { it.id == id }?.kind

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
        /** A stretch the map server did not answer for is asked again after this, MAX_TRIES in all. */
        const val AGAIN_MS = 90_000L
        const val MAX_TRIES = 3

        /** Names of standards, the same in every language. */
        val PLUG_NAMES = mapOf(
            CarProfile.Plug.CCS to "CCS", CarProfile.Plug.TYPE2 to "Type 2",
            CarProfile.Plug.CHADEMO to "CHAdeMO", CarProfile.Plug.TESLA to "Tesla",
        )

        /** A pack whose nearest stations are farther than this from the stretch does not cover it. */
        const val PACK_REACH_M = 15_000.0
        const val SEARCH_MS = 8_000L
        const val SAME_STATION_M = 120.0
    }
}
