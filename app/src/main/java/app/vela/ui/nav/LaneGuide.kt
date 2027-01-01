package app.vela.ui.nav

import app.vela.core.data.RouteEngine
import app.vela.core.model.Route
import app.vela.core.nav.LaneProfile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue

/**
 * The lane profile of the drive's route (SPEC 10.2, Lanes ahead): read once per route from the
 * installed region files, off the main thread, and held for the turn card, the map's lane band
 * and the car. Null while it is read, and for good when no installed file covers the route; there
 * is no lane advice then.
 */
object LaneGuide {
    private val reads = LaneProfileReads()
    val profile: StateFlow<Pair<Route, LaneProfile?>?> = reads.profile

    /** The lane band for the map ([app.vela.core.nav.LaneBand]), null when there is none. */
    private val _band = MutableStateFlow<app.vela.core.nav.LaneBand.Drawing?>(null)
    val band: StateFlow<app.vela.core.nav.LaneBand.Drawing?> = _band
    internal fun setBand(d: app.vela.core.nav.LaneBand.Drawing?, zoom: Double = 0.0) {
        if (_band.value !== d) {
            _band.value = d
            if (d != null) bandTiltDeg = app.vela.core.config.CalibrationStore.latest.tune("lanesBandTilt", BAND_TILT_DEG).coerceIn(0.0, 60.0)
        }
        zoomStep = if (d == null) 0.0 else zoom
    }

    /** The faster route's line and label for the map, null when none is up. */
    private val _faster = MutableStateFlow<app.vela.ui.map.FasterRouteLayer.Look?>(null)
    internal val faster: StateFlow<app.vela.ui.map.FasterRouteLayer.Look?> = _faster
    internal fun setFaster(d: app.vela.ui.map.FasterRouteLayer.Look?) { _faster.value = d }

    /** Zoom levels the drive camera adds while the band shows: back from the car far off, closer
     *  near the junction (`LaneAhead.zoomStep`); 0 with no band. */
    @Volatile var zoomStep: Double = 0.0
        private set

    /** The drive camera's tilt while the band shows, degrees (dial `lanesBandTilt`). */
    @Volatile var bandTiltDeg: Double = BAND_TILT_DEG
        private set
    const val BAND_TILT_DEG = 60.0

    /** Travel between two workings of the lane band, meters. */
    const val BAND_EVERY_M = 200.0

    /** The profile for [route], when it has been read for that very route. */
    fun profileFor(route: Route?): LaneProfile? = profile.value?.takeIf { route != null && it.first === route }?.second

    /** The junctions [route] goes straight past ([app.vela.core.nav.LanesShown.passes]), worked out once per route. */
    fun passes(route: Route): List<app.vela.core.nav.LanesShown.Pass> {
        passed?.takeIf { it.first === route }?.let { return it.second }
        return app.vela.core.nav.LanesShown.passes(route, app.vela.core.nav.RouteProjection.cumulative(route.polyline)).also { passed = route to it }
    }
    @Volatile private var passed: Pair<Route, List<app.vela.core.nav.LanesShown.Pass>>? = null

    /** The road under a car on its route, from the profile: a lookup by place alone can take a street
     *  over a tunnel. Null off the route, or where the profile does not say. */
    fun roadUnder(s: app.vela.core.nav.NavSession.State): LaneProfile.RoadStretch? =
        if (!s.navigating || s.nav.offRoute) null else profileFor(s.route)?.roadAt(s.nav.traveledM)

    /** The speed the drive camera zooms for, m/s: [mps], but on a motorway at least
     *  `freewayZoomKmh`. In slow traffic there the map stood as close as in a street and showed a
     *  few hundred feet of road. */
    fun zoomMps(mps: Double, motorway: Boolean): Double = if (!motorway) mps else maxOf(
        mps, app.vela.ui.AppTune.value("freewayZoomKmh", FREEWAY_ZOOM_KMH).coerceIn(0.0, 130.0) / 3.6,
    )
    const val FREEWAY_ZOOM_KMH = 80.0

    /** Whether the car of [s] is on a motorway by the map's own road classes ([LaneProfile.onMotorway]). */
    fun onMotorway(s: app.vela.core.nav.NavSession.State): Boolean =
        s.navigating && !s.nav.offRoute && profileFor(s.route)?.onMotorway(s.nav.traveledM) == true

    /** [onMotorway] for the phone's drive camera, which reads it every frame. */
    @Volatile var motorway: Boolean = false
        internal set

    /** How much road the road ahead bar shows for a car [carM] along [route]
     *  ([app.vela.core.nav.RouteBar.windowM]; dial `barHighwayKm`). */
    fun barWindowM(route: Route, limits: List<app.vela.core.model.LimitSpan>, carM: Double): Double =
        app.vela.core.nav.RouteBar.windowM(
            profileFor(route), limits, carM,
            app.vela.ui.AppTune.value("barHighwayKm", app.vela.core.nav.RouteBar.HIGHWAY_WINDOW_M / 1000.0).coerceIn(5.0, 100.0) * 1000.0,
        )

    /** Read [route]'s profile with [engine] unless its road is already read or being read.
     *  Null drops it. Called on the main thread. */
    fun ensure(route: Route?, scope: CoroutineScope, engine: RouteEngine) {
        val wanted = route?.takeIf { app.vela.core.nav.LaneAhead.Dials.current().on }
        reads.ensure(wanted, scope) { line ->
            val t0 = System.currentTimeMillis()
            val p = runCatching { engine.laneProfile(line) }.getOrNull()
            android.util.Log.i("VelaLanes", "profile: ${p?.stretches?.size ?: 0} stretches in ${System.currentTimeMillis() - t0} ms")
            p
        }
    }
}

/**
 * The reads behind [LaneGuide]. A drive replaces its route object often (traffic, names, signs) and
 * a read takes seconds, so a route on the line already read, or being read, takes that read's
 * profile, and a read that was replaced never writes over the one that replaced it.
 */
internal class LaneProfileReads {
    private val _profile = MutableStateFlow<Pair<Route, LaneProfile?>?>(null)
    val profile: StateFlow<Pair<Route, LaneProfile?>?> = _profile
    private var asked: Route? = null
    private var job: Job? = null
    private var turn = 0

    @Synchronized
    fun ensure(route: Route?, scope: CoroutineScope, read: (List<app.vela.core.model.LatLng>) -> LaneProfile?) {
        // A read whose screen closed under it is no read: the next one to ask starts it again.
        if (job?.isCancelled == true && _profile.value?.first !== asked) asked = null
        val before = asked
        if (route === before) return
        asked = route
        if (route != null && before != null && route.polyline == before.polyline) {
            // Read already: hand it on. Still being read: [finish] pairs it with the route asked last.
            _profile.value?.takeIf { it.first === before }?.let { _profile.value = route to it.second }
            return
        }
        job?.cancel()
        val mine = ++turn
        if (route == null) {
            _profile.value = null
            return
        }
        job = scope.launch(Dispatchers.IO) { finish(mine, read(route.polyline)) }
    }

    @Synchronized
    private fun finish(mine: Int, p: LaneProfile?) {
        if (mine == turn) asked?.let { _profile.value = it to p }
    }
}

/** The turn card's lanes: [row] to draw ([app.vela.core.nav.LanesShown]), and [held] when that row is
 *  the one to say, so the step's own lanes and lane words stay off the card even before it shows. */
class LaneCard(val row: app.vela.core.nav.LaneAhead.Row?, val held: Boolean) {
    companion object {
        val NONE = LaneCard(null, false)

        /** For a drive on [route], [toNextM] before step [next]: the phone's card and the car's. */
        fun of(route: Route, next: Int, toNextM: Double, traveledM: Double, dials: app.vela.core.nav.LaneAhead.Dials = app.vela.core.nav.LaneAhead.Dials.current()): LaneCard {
            if (!dials.on) return NONE
            val row = app.vela.core.nav.LanesShown.row(route.maneuvers, next, toNextM, traveledM, LaneGuide.passes(route), LaneGuide.profileFor(route), dials)
            return LaneCard(row, row != null || route.maneuvers.getOrNull(next)?.lanes?.let(app.vela.core.nav.LaneAhead::decides) == true)
        }
    }
}

@androidx.compose.runtime.Composable
internal fun rememberLaneAdvice(state: app.vela.ui.map.MapUiState, vm: app.vela.ui.map.MapViewModel, enabled: Boolean): LaneCard {
    val route = state.activeRoute
    androidx.compose.runtime.LaunchedEffect(route) { vm.ensureLaneProfile(route) }
    val dials = androidx.compose.runtime.remember(route) { app.vela.core.nav.LaneAhead.Dials.current() }
    val prof by LaneGuide.profile.collectAsState()
    val motorway = state.navigating && !state.nav.offRoute &&
        prof?.takeIf { route != null && it.first === route }?.second?.onMotorway(state.nav.traveledM) == true
    androidx.compose.runtime.SideEffect { LaneGuide.motorway = motorway }
    val steps = androidx.compose.runtime.remember(route) { route?.maneuvers }
    val cum = androidx.compose.runtime.remember(route) { route?.polyline?.let(app.vela.core.nav.RouteProjection::cumulative) }
    // A faster route in green, until the car has passed its turn.
    val alt = state.alternative
    val plan = androidx.compose.runtime.remember(route, alt) {
        if (route == null || cum == null || alt == null || !app.vela.core.config.CalibrationStore.latest.let { it.tune("fasterOnMap", 1.0) >= 0.5 }) null
        else app.vela.core.nav.LaneAlternative.plan(route, cum, alt.route, alt.partAtM)
    }?.takeIf { enabled && !state.nav.offRoute && state.nav.traveledM < it.junctionM + FASTER_PAST_M }
    val saves = androidx.compose.runtime.remember(alt) { alt?.let { "\u2212 " + app.vela.ui.formatDuration(it.savingSeconds) } }
    val look = androidx.compose.runtime.remember(plan, saves) {
        if (plan == null || saves == null) null
        else app.vela.ui.map.FasterRouteLayer.Look(
            plan.line,
            plan.line.let { l -> val c = app.vela.core.nav.RouteProjection.cumulative(l); app.vela.core.nav.RouteProjection.pointAt(l, c, minOf(FASTER_LABEL_M, c.last() / 2)) },
            saves,
        )
    }
    androidx.compose.runtime.SideEffect { LaneGuide.setFaster(look) }
    if (!enabled || steps == null || cum == null || !dials.on || state.nav.offRoute) {
        androidx.compose.runtime.SideEffect { LaneGuide.setBand(null) }
        return LaneCard.NONE
    }
    val next = state.nav.stepIndex
    val profile = prof?.takeIf { it.first === route }?.second
    val advice = app.vela.core.nav.LaneAhead.advise(
        steps, next, state.nav.distanceToNextManeuver, profile, state.nav.traveledM, dials,
    )
    // The band is worked out again every BAND_EVERY_M of travel, at a new step and when the profile
    // arrives: a source update re-lays the layer, so never per fix.
    val bucket = (state.nav.traveledM / LaneGuide.BAND_EVERY_M).toInt()
    // Just past a junction its lanes stay until they have parted on the ground too.
    val passing = advice == null && profile != null &&
        app.vela.core.nav.LaneBand.passing(steps, next, state.nav.traveledM, state.nav.distanceToNextManeuver, profile, dials)
    val band = androidx.compose.runtime.remember(route, next, bucket, profile, advice != null, passing, plan) {
        plan?.let {
            app.vela.core.nav.LaneAlternative.draw(
                it, route!!.polyline, cum, steps, next, state.nav.traveledM, state.nav.distanceToNextManeuver, profile, dials,
            )
        } ?: if (advice == null && !passing) null
        else app.vela.core.nav.LaneBand.draw(
            route!!.polyline, cum, steps, next, state.nav.traveledM, state.nav.distanceToNextManeuver, profile, dials,
        )
    }
    androidx.compose.runtime.SideEffect { LaneGuide.setBand(band, if (passing) 0.0 else app.vela.core.nav.LaneAhead.zoomStep(state.nav.distanceToNextManeuver, dials)) }
    return LaneCard.of(route!!, next, state.nav.distanceToNextManeuver, state.nav.traveledM, dials)
}

/** The faster route stays on the map this far past its turn, and its label sits this far along it, meters. */
private const val FASTER_PAST_M = 100.0
private const val FASTER_LABEL_M = 120.0
