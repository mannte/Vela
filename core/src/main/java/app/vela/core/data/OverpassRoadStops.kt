package app.vela.core.data

import app.vela.core.model.LatLng
import app.vela.core.nav.RoadStop
import app.vela.core.nav.RoadStops
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import okhttp3.OkHttpClient
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * Chargers, rest stops and the fuels a gas station sells, along one stretch of the route, for the
 * route bar (SPEC 10.2). The downloaded place packs hold none of the three: they skip places with
 * no name, which most chargers and many rest areas are, and keep no fuel list.
 */
object OverpassRoadStops {
    private val json = Json { ignoreUnknownKeys = true }

    @Serializable
    private data class Resp(val elements: List<Element> = emptyList(), val remark: String? = null)

    @Serializable
    private data class Center(val lat: Double, val lon: Double)

    @Serializable
    private data class Element(
        val type: String = "", val id: Long = 0, val lat: Double? = null, val lon: Double? = null,
        val center: Center? = null, val tags: Map<String, String> = emptyMap(),
    )

    @Volatile private var slowHttp: OkHttpClient? = null
    private fun slow(base: OkHttpClient): OkHttpClient =
        slowHttp ?: base.newBuilder()
            .callTimeout(15, TimeUnit.SECONDS).connectTimeout(8, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
            .build().also { slowHttp = it }

    /** The request for [kinds] within [radiusM] of [line]. */
    internal fun query(line: List<LatLng>, kinds: Set<RoadStop.Kind>, radiusM: Int): String {
        val pts = if (line.size <= MAX_PTS) line else {
            val stride = (line.size - 1).toDouble() / (MAX_PTS - 1)
            (0 until MAX_PTS).map { line[Math.round(it * stride).toInt().coerceAtMost(line.size - 1)] }
        }
        val around = "(around:$radiusM," + pts.joinToString(",") { String.format(java.util.Locale.US, "%.5f,%.5f", it.lat, it.lng) } + ")"
        val asks = kinds.sorted().joinToString("") {
            when (it) {
                // Only the stations that list a fuel: the rest say nothing the packs do not.
                RoadStop.Kind.FUEL -> "nwr[\"amenity\"=\"fuel\"][~\"^fuel:\"~\".\"]$around;"
                RoadStop.Kind.CHARGER -> "nwr[\"amenity\"=\"charging_station\"]$around;"
                RoadStop.Kind.REST -> "nwr[\"highway\"~\"^(services|rest_area)$\"]$around;"
            }
        }
        return "[out:json][timeout:12];($asks);out center $LIMIT;"
    }

    @OptIn(ExperimentalSerializationApi::class)
    internal fun parse(body: InputStream): List<RoadStop> {
        val resp = json.decodeFromStream<Resp>(body)
        // Overpass answers 200 with a remark when it ran out of time: that is no "nothing here".
        check(resp.remark?.contains("error", ignoreCase = true) != true) { "overpass gave up" }
        return resp.elements.mapNotNull { e ->
            val lat = e.lat ?: e.center?.lat ?: return@mapNotNull null
            val lng = e.lon ?: e.center?.lon ?: return@mapNotNull null
            RoadStops.of("osm:${e.type}/${e.id}", LatLng(lat, lng), e.tags)
        }
    }

    /** The stops of [kinds] along [line], or null when no server answered. */
    fun fetch(http: OkHttpClient, line: List<LatLng>, kinds: Set<RoadStop.Kind>, radiusM: Int): List<RoadStop>? {
        if (line.size < 2 || kinds.isEmpty()) return emptyList()
        return OverpassEndpoints.run(slow(http), query(line, kinds, radiusM)) { parse(it.byteStream()) }
    }

    private const val MAX_PTS = 60
    private const val LIMIT = 600
}
