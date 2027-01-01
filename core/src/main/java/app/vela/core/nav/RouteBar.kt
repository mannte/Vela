package app.vela.core.nav

import app.vela.core.model.LatLng
import app.vela.core.model.Route

/**
 * The model behind the route bar (issue #228) - a strip showing the road AHEAD of you at a glance:
 * where the traffic is, and what is coming up on it.
 *
 * TomTom's version of this also carries live hazards. Vela's cannot: every keyless live-incident
 * source has been probed and is dead (Google serves binary vector tiles, Waze is reCAPTCHA-gated).
 * So this shows only what Vela genuinely knows - the congestion spans Google gives us for the
 * route, and the static road furniture already fetched along the corridor for the map. Showing a
 * confident bar with nothing real behind it would be worse than not having one.
 *
 * Pure and unit-tested on purpose: it decides positions, which is the part that can be wrong in
 * ways a screenshot will not reveal.
 */
object RouteBar {

    /** What a mark on the bar represents. The kinds are exactly the ones Vela already draws on the
     *  map, so the bar can never claim knowledge the map does not have. */
    /** [priority]: which member of a merged cluster is drawn (higher wins); badges beat dots. */
    enum class Mark(val priority: Int) { SIGNAL(0), STOP(1), SPEED_HUMP(2), RAIL_CROSSING(3), CAMERA(4), LIMIT_DROP(5) }

    /** A congestion band, as a fraction of the REMAINING trip: 0 = where you are, 1 = destination.
     *  [level] is Google's grade (1 moderate, 2 heavy, 3+ severe). */
    data class Band(val level: Int, val from: Double, val to: Double)

    /** One mark placed on the bar, again as a fraction of the remaining trip. [limitKmh] is the
     *  new limit a [Mark.LIMIT_DROP] shows, null for every other kind. */
    data class Pin(val kind: Mark, val at: Double, val limitKmh: Double? = null)

    /** A place to stop at, [atM] meters along the route. [id] is the place's own, so a tap on its
     *  badge finds it again; [detourS] is the driving time it adds, null when it is not known. */
    data class Stop(val id: String, val atM: Double, val detourS: Int? = null, val kind: StopKind = StopKind.FUEL)

    enum class StopKind { FUEL, CHARGER, REST }

    /** Which things ahead the user wants on the bar (Settings > Navigation > Road ahead bar). */
    data class Show(
        val jams: Boolean = true,
        val cameras: Boolean = true,
        val limitDrops: Boolean = true,
        val lights: Boolean = true,
        val crossings: Boolean = true,
        val humps: Boolean = true,
    ) {
        fun mark(m: Mark): Boolean = when (m) {
            Mark.SIGNAL, Mark.STOP -> lights
            Mark.SPEED_HUMP -> humps
            Mark.RAIL_CROSSING -> crossings
            Mark.CAMERA -> cameras
            Mark.LIMIT_DROP -> limitDrops
        }
    }

    /** One [Stop] placed on the bar, as a fraction of the window like a [Pin]. */
    data class StopPin(val id: String, val at: Double, val kind: StopKind = StopKind.FUEL)

    /** What a jam costs, in whole minutes, at [at] on the bar (the middle of what shows of it). */
    data class Delay(val at: Double, val minutes: Int)

    /** The whole minutes [s]'s jam costs, null when that is not known or under half a minute. */
    fun delayMinutes(s: app.vela.core.model.TrafficSpan): Int? =
        s.delaySeconds?.let { Math.round(it / 60.0).toInt() }?.takeIf { it >= 1 }

    /** All the bar is drawn from, for the whole route. The driver can look further ahead than the
     *  window at the car, so the strip builds its own model from this while it is scrolled. */
    data class Source(
        val route: Route,
        val marks: List<Pair<Mark, Double>> = emptyList(),
        val totalM: Double? = null,
        val limitDrops: List<LimitDrops.Drop> = emptyList(),
        val stops: List<Stop> = emptyList(),
        val show: Show = Show(),
        val windowM: Double = WINDOW_M,
    ) {
        /** How far past the car the window can start: until its top is the destination. */
        fun maxAheadM(traveledM: Double, windowM: Double = this.windowM): Double =
            ((totalM?.takeIf { it > 0.0 } ?: route.distanceMeters) - traveledM - windowM).coerceAtLeast(0.0)
    }

    data class Model(
        val bands: List<Band>,
        val pins: List<Pin>,
        /** Meters of road the bar's full height represents (the window, not the whole trip). */
        val spanM: Double,
        /** True when the window reaches the end of the route, so the top of the bar is the
         *  destination and can be capped as such rather than implying more road. */
        val reachesDestination: Boolean,
        val stops: List<StopPin> = emptyList(),
        /** Meters from the car to the bottom of the bar: 0 unless the driver scrolled ahead. */
        val fromM: Double = 0.0,
        /** What the model was built from, for a strip that scrolls; null where nothing does. */
        val source: Source? = null,
        val delays: List<Delay> = emptyList(),
    ) {
        val isEmpty: Boolean get() = bands.isEmpty() && pins.isEmpty() && stops.isEmpty()

        /** Whether the strip draws: always, unless [hideEmpty] (Settings > Navigation, "Hide when
         *  nothing is ahead") and the window holds no congestion and no mark. */
        fun shown(hideEmpty: Boolean): Boolean = !hideEmpty || !isEmpty

        /** Meters from the car to the first place to stop on the bar, null with none on it. The
         *  next one when the driver scrolls the first off the bottom. */
        val nextStopM: Double? get() = stops.firstOrNull()?.let { fromM + it.at * spanM }
    }

    /** Marks closer together than this along the route collapse into one, so a junction with a
     *  light and a stop line does not stack two glyphs on the same pixel. */
    private const val PIN_MERGE_M = 60.0

    /** On a bar longer than [WINDOW_M], badges of one kind closer together than this, per 5 km of
     *  bar, show as the first of them: about the height of a badge. */
    private const val BADGE_MERGE_M = 350.0

    /** Places to stop at closer together than this show as one badge, the one that costs the least
     *  time, and a rest stop only where there is nothing to fill up or charge at: at 5 km to the bar two badges nearer than this cover each other. */
    const val STOP_MERGE_M = 500.0

    /** Below this the bar would be a sliver of noise; the banner already covers the last stretch. */
    private const val MIN_REMAINING_M = 400.0

    /**
     * How much road the bar shows: the next 5 km, not the whole trip.
     *
     * Scaling the strip to the entire remaining route was the first cut and it is useless on any
     * long drive - on a 700 mile trip everything within the next few miles lands inside one pixel
     * at the bottom and the bar reads as a plain gray stick (device-checked, that is exactly what
     * it looked like). TomTom's bar has the same property and solves it the same way: show the
     * near road at a scale you can actually read. When less than this is left, the bar covers the
     * rest of the trip and its top IS the destination.
     */
    const val WINDOW_M = 5_000.0

    /** And on a highway, where 5 km is two and a half minutes (dial `barHighwayKm`). */
    const val HIGHWAY_WINDOW_M = 30_000.0

    /** The road looked at to tell a highway: this far past the car, more than half of it. So an
     *  interchange does not flip the bar, and it turns before the exit does. */
    private const val HIGHWAY_LOOK_M = 2_000.0

    /** With no region on the phone that says what road it is, a posted limit from here up is a highway. */
    private const val HIGHWAY_KMH = 90.0

    /** How much road the bar shows for a car [carM] along the route: [highwayM] on a highway, by
     *  the map's own road classes ([profile]) or else by the posted [limits]. */
    fun windowM(profile: LaneProfile?, limits: List<app.vela.core.model.LimitSpan>, carM: Double, highwayM: Double = HIGHWAY_WINDOW_M): Double {
        val to = carM + HIGHWAY_LOOK_M
        val share = profile?.motorwayShare(carM, to) ?: (limits.filter { it.kmh >= HIGHWAY_KMH }
            .sumOf { (minOf(it.startMeters + it.lengthMeters, to) - maxOf(it.startMeters, carM)).coerceAtLeast(0.0) } / HIGHWAY_LOOK_M)
        return if (share > 0.5) highwayM else WINDOW_M
    }

    /** Cumulative distance to each vertex; see [RouteProjection.cumulative]. Kept as a name so the
     *  bar's callers read as one unit, but the maths lives in one place. */
    fun cumulative(poly: List<LatLng>): DoubleArray = RouteProjection.cumulative(poly)

    /** How far along the route [p] sits, or null when it is off it; see [RouteProjection.alongMeters]. */
    fun alongMeters(
        poly: List<LatLng>,
        cum: DoubleArray,
        p: LatLng,
        maxOffRouteM: Double = 40.0,
    ): Double? = RouteProjection.alongMeters(poly, cum, p, maxOffRouteM)

    /**
     * Build the bar for [route] given how far along it you are.
     *
     * [markMeters] is each mark's own distance along the route (from [alongMeters]); anything
     * already behind you, or past the destination, is dropped rather than clamped to an end - a
     * pin pinned at your own position reads as "right here" and would be a lie.
     * [limitDrops] are the speed limit drops ahead ([LimitDrops.find]), already in route meters.
     * [aheadM] starts the window that far past the car, held so it never runs over the destination.
     */
    fun build(
        route: Route,
        traveledM: Double,
        markMeters: List<Pair<Mark, Double>> = emptyList(),
        windowM: Double = WINDOW_M,
        totalM: Double? = null,
        limitDrops: List<LimitDrops.Drop> = emptyList(),
        stops: List<Stop> = emptyList(),
        aheadM: Double = 0.0,
        show: Show = Show(),
    ): Model {
        // The polyline's own length when the caller has it: traveledM and the marks are both
        // measured along the polyline, while Route.distanceMeters is the router's figure, and a
        // few percent between them shifted bands against pins and stood the bar down early.
        val total = totalM?.takeIf { it > 0.0 } ?: route.distanceMeters
        val car = traveledM.coerceIn(0.0, total)
        val remaining = total - car
        if (remaining < MIN_REMAINING_M) return Model(emptyList(), emptyList(), remaining, true)

        // The bar covers the next [windowM] of road, or the rest of the trip when that is nearer.
        val from = aheadM.coerceIn(0.0, (remaining - windowM).coerceAtLeast(0.0))
        val done = car + from
        val end = minOf(total, done + windowM)
        val span = end - done
        // Two marks cover each other on the screen, so further apart on the road on a longer bar.
        val merge = maxOf(1.0, span / WINDOW_M)
        val reaches = end >= total - 1.0

        fun frac(m: Double) = ((m - done) / span).coerceIn(0.0, 1.0)

        val spans = if (show.jams) route.trafficSpans else emptyList()
        val bands = spans
            .mapNotNull { s ->
                val sEnd = s.startMeters + s.lengthMeters
                // Keep a span overlapping the WINDOW, trimmed to it.
                if (sEnd <= done || s.startMeters >= end) null
                else Band(s.level, frac(maxOf(s.startMeters, done)), frac(minOf(sEnd, end)))
            }
            .filter { it.to > it.from }

        // One number per jam, beside the part of it on the bar.
        val delays = JamDelays.jams(spans).mapNotNull { jam ->
            val minutes = jam.firstNotNullOfOrNull { delayMinutes(it) } ?: return@mapNotNull null
            val a = maxOf(jam.first().startMeters, done)
            val b = minOf(jam.maxOf { it.startMeters + it.lengthMeters }, end)
            if (b <= a) null else Delay(frac((a + b) / 2), minutes)
        }

        val pins = (markMeters.map { (kind, m) -> Triple<Mark, Double, Double?>(kind, m, null) } +
            limitDrops.map { Triple<Mark, Double, Double?>(Mark.LIMIT_DROP, it.atM, it.toKmh) })
            .filter { (kind, m, _) -> show.mark(kind) && m > done && m <= end }
            .sortedBy { it.second }
            .fold(mutableListOf<Triple<Mark, Double, Double?>>()) { acc, item ->
                // Collapse a cluster to ONE member: the point is "something is coming up here",
                // and two glyphs a pixel apart carry no more information than one. The kept
                // member is the one that says the most: a camera or a crossing (a badge) over a
                // light or a stop sign (a dot). ALPR cameras are mounted at signaled junctions,
                // so keeping the first member by distance hid the camera behind the light's dot.
                if (acc.isEmpty() || item.second - acc.last().second >= PIN_MERGE_M * merge) acc += item
                else if (item.first.priority > acc.last().first.priority) acc[acc.lastIndex] = item
                acc
            }
            .let { kept -> if (merge > 1.0) spread(kept, BADGE_MERGE_M * merge) else kept }
            .map { (kind, m, kmh) -> Pin(kind, frac(m), kmh) }

        val places = stops
            .filter { it.atM > done && it.atM <= end }
            .sortedBy { it.atM }
            .fold(mutableListOf<Stop>()) { acc, s ->
                val last = acc.lastOrNull()
                if (last == null || s.atM - last.atM >= STOP_MERGE_M * merge) acc += s
                else if (compareValuesBy(s, last, { it.kind == StopKind.REST }, { it.detourS ?: Int.MAX_VALUE }) < 0) acc[acc.lastIndex] = s
                acc
            }
            .map { StopPin(it.id, frac(it.atM), it.kind) }

        return Model(bands, pins, span, reaches, places, from, delays = delays)
    }

    /** Of badges of one kind closer together than [minM], the first: on a long bar a row of cameras
     *  would be one pile. Lights and stop signs are small and stay. */
    private fun spread(pins: List<Triple<Mark, Double, Double?>>, minM: Double): List<Triple<Mark, Double, Double?>> {
        val last = HashMap<Mark, Double>()
        return pins.filter { (kind, m, _) ->
            if (kind == Mark.SIGNAL || kind == Mark.STOP) return@filter true
            (last[kind]?.let { m - it >= minM } ?: true).also { if (it) last[kind] = m }
        }
    }

    /** [build] from a [Source]. */
    fun build(source: Source, traveledM: Double, aheadM: Double = 0.0): Model =
        build(source.route, traveledM, source.marks, windowM = source.windowM, totalM = source.totalM, limitDrops = source.limitDrops, stops = source.stops, aheadM = aheadM, show = source.show)
            .copy(source = source)
}
