package app.vela.core.nav

import app.vela.core.model.CarProfile
import app.vela.core.model.CarProfile.Fuel
import app.vela.core.model.CarProfile.Plug
import app.vela.core.model.LatLng
import app.vela.core.model.distanceTo

/** A gas station, a charging station or a rest stop as OpenStreetMap has it, reduced to what the
 *  route bar needs (SPEC 10.2). */
data class RoadStop(
    val id: String,
    val kind: Kind,
    val loc: LatLng,
    val name: String? = null,
    /** The fuels listed as sold. Empty with [listsFuel] false: nobody wrote them down. */
    val fuels: Set<Fuel> = emptySet(),
    /** Some fuel is listed, also one Vela has no name for. */
    val listsFuel: Boolean = false,
    /** The plugs listed, empty when none is. */
    val plugs: Set<Plug> = emptySet(),
    /** Some plug is listed, also one no car in [Plug] takes. */
    val listsPlugs: Boolean = false,
    /** The most one of the plugs gives in kW, per plug, where that is listed. */
    val kw: Map<Plug, Double> = emptyMap(),
) {
    enum class Kind { FUEL, CHARGER, REST }
}

/** Reads map tags into [RoadStop]s and decides which ones a car has a use for. */
object RoadStops {
    /** A station on the map and one from a place pack are the same within this. */
    const val SAME_M = 120.0

    /** One map object, or null when it is none of the three or not open to a passing car. */
    fun of(id: String, loc: LatLng, tags: Map<String, String>): RoadStop? {
        if (tags["access"] in CLOSED || tags["motorcar"] == "no") return null
        val name = listOf("name", "brand", "operator", "network").firstNotNullOfOrNull { tags[it]?.takeIf(String::isNotBlank) }
        return when {
            tags["amenity"] == "fuel" -> {
                val sold = tags.filter { it.key.startsWith("fuel:") && it.value != "no" }.keys.map { it.removePrefix("fuel:") }
                RoadStop(id, RoadStop.Kind.FUEL, loc, name, sold.mapNotNull(::fuelOf).toSet(), listsFuel = tags.keys.any { it.startsWith("fuel:") })
            }
            tags["amenity"] == "charging_station" -> charger(id, loc, name, tags)
            // A rest area's operator is the road authority, so only its own name counts.
            tags["highway"] == "rest_area" || tags["highway"] == "services" ->
                RoadStop(id, RoadStop.Kind.REST, loc, tags["name"]?.takeIf(String::isNotBlank))
            else -> null
        }
    }

    private fun charger(id: String, loc: LatLng, name: String?, tags: Map<String, String>): RoadStop? {
        val sockets = tags.filter { (k, v) -> k.startsWith("socket:") && k.count { it == ':' } == 1 && v != "no" && v != "0" }
            .keys.map { it.removePrefix("socket:") }
        val plugs = sockets.flatMap(::plugsOf).toSet()
        // A bike charger: for bicycles, with no plug a car takes.
        if (tags["bicycle"] in setOf("yes", "designated") && tags["motorcar"] == null && plugs.isEmpty()) return null
        val kw = HashMap<Plug, Double>()
        for (s in sockets) {
            val out = kilowatts(tags["socket:$s:output"]) ?: continue
            for (p in plugsOf(s)) kw[p] = maxOf(kw[p] ?: 0.0, out)
        }
        if (kw.isEmpty()) kilowatts(tags["charging_station:output"])?.let { out -> for (p in plugs) kw[p] = out }
        return RoadStop(id, RoadStop.Kind.CHARGER, loc, name, plugs = plugs, listsPlugs = sockets.isNotEmpty(), kw = kw)
    }

    private fun fuelOf(tag: String): Fuel? = when (tag) {
        "e10", "octane_95", "octane_92", "octane_91", "octane_90", "octane_89", "octane_88", "octane_87", "octane_86", "octane_85" -> Fuel.E10
        "e5", "octane_97", "octane_98", "octane_99", "octane_100", "octane_102", "octane_93", "octane_94" -> Fuel.E5
        "diesel", "GTL_diesel", "HGV_diesel", "taxfree_diesel", "biodiesel", "diesel:class2" -> Fuel.DIESEL
        "lpg" -> Fuel.LPG
        "cng" -> Fuel.CNG
        else -> null
    }

    private fun plugsOf(socket: String): List<Plug> = when (socket) {
        "type2_combo", "type1_combo" -> listOf(Plug.CCS)
        "type2", "type2_cable" -> listOf(Plug.TYPE2)
        "chademo" -> listOf(Plug.CHADEMO)
        "tesla_supercharger_ccs" -> listOf(Plug.TESLA, Plug.CCS)
        "tesla_supercharger", "tesla_standard", "tesla_destination", "nacs" -> listOf(Plug.TESLA)
        else -> emptyList()
    }

    /** "50 kW", "22kW", "11;22 kW", "150000 W" and a bare "50": the most of them in kW. */
    internal fun kilowatts(text: String?): Double? = text?.let { t ->
        OUTPUT.findAll(t).mapNotNull { m ->
            val n = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return@mapNotNull null
            // A voltage or a current in the same field is not an output.
            when (m.groupValues[2].lowercase()) {
                "v", "a" -> null
                "w" -> n / 1000
                "", "kw", "kva" -> if (n > 1000) n / 1000 else n
                else -> null
            }
        }.maxOrNull()
    }

    /** True when [s] lists its fuels and [fuel] is not one of them. A station with no list stays. */
    fun lacks(s: RoadStop, fuel: Fuel): Boolean = s.listsFuel && fuel !in s.fuels

    /** True when the station at [loc] is on the map within [SAME_M] and known not to sell [fuel]. */
    fun lacks(loc: LatLng, mapped: List<RoadStop>, fuel: Fuel): Boolean =
        mapped.filter { it.kind == RoadStop.Kind.FUEL }
            .minByOrNull { it.loc.distanceTo(loc) }
            ?.takeIf { it.loc.distanceTo(loc) <= SAME_M }
            ?.let { lacks(it, fuel) } ?: false

    /**
     * Whether charger [s] is for [car]. One that lists its plugs needs one the car takes. Unless
     * the user wants all of them it also has to be fast: [fastKw] on such a plug, or a plug that
     * only direct current comes from when no output is listed. One that says neither is left out
     * then, since most of those are street posts.
     */
    fun suits(s: RoadStop, car: CarProfile, fastKw: Double = CarProfile.FAST_KW): Boolean {
        val usable = if (car.plugs.isEmpty()) s.plugs else s.plugs intersect car.plugs
        if (s.listsPlugs && usable.isEmpty()) return false
        if (car.allChargers) return true
        return usable.any { p -> s.kw[p]?.let { it >= fastKw } ?: (p in DIRECT) }
    }

    /** The most output [s] has on a plug of [car], null when it is not listed. Also null when only
     *  a slower plug's is: 22 kW on type 2 says nothing about the CCS plug beside it. */
    fun outputFor(s: RoadStop, car: CarProfile): Double? {
        val mine = plugsFor(s, car)
        val top = mine.mapNotNull { s.kw[it] }.maxOrNull() ?: return null
        return top.takeUnless { it < CarProfile.FAST_KW && mine.any { p -> p in DIRECT && s.kw[p] == null } }
    }

    /** [outputFor] for putting chargers in order: a direct current plug of unknown output counts
     *  as just fast. */
    fun strength(s: RoadStop, car: CarProfile): Double =
        outputFor(s, car) ?: if (plugsFor(s, car).any { it in DIRECT }) CarProfile.FAST_KW else 0.0

    /** The plugs of [s] the car takes, or all it lists when the user picked none. */
    fun plugsFor(s: RoadStop, car: CarProfile): List<Plug> =
        s.plugs.filter { car.plugs.isEmpty() || it in car.plugs }.sorted()

    /**
     * At most [perStretch] of [near] in each [stretchM] of road and [max] in all, the strongest
     * first: a city street has a post every few doors, and each one kept costs a question to the
     * router. Two per stretch, since the strongest may be on the far carriageway.
     */
    fun thin(
        near: List<RouteBarStops.Near>, outputKw: (String) -> Double, max: Int,
        perStretch: Int = 2, stretchM: Double = RouteBar.STOP_MERGE_M,
    ): List<RouteBarStops.Near> =
        near.groupBy { (it.atM / stretchM).toInt() }
            .flatMap { (_, l) -> l.sortedByDescending { outputKw(it.place.id) }.take(perStretch).withIndex() }
            .sortedBy { it.index }.take(max.coerceAtLeast(0)).map { it.value }.sortedBy { it.atM }

    /** Plugs that only direct current comes from, 50 kW and up bar a few. */
    private val DIRECT = setOf(Plug.CCS, Plug.CHADEMO)
    private val CLOSED = setOf("private", "no", "employees", "permit")
    private val OUTPUT = Regex("""(\d+(?:[.,]\d+)?)\s*([A-Za-z]*)""")
}
