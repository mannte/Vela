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

    /** Zoom levels the drive camera comes closer by, near the junction (dials `lanesBandZoom`,
     *  `lanesBandZoomM`); 0 with no band. */
    @Volatile var zoomStep: Double = 0.0
        private set

    /** The drive camera's tilt while the band shows, degrees (dial `lanesBandTilt`). */
    @Volatile var bandTiltDeg: Double = BAND_TILT_DEG
        private set
    const val BAND_TILT_DEG = 60.0

    /** The profile for [route], when it has been read for that very route. */
    fun profileFor(route: Route?): LaneProfile? = profile.value?.takeIf { route != null && it.first === route }?.second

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

/** The lane advice for the turn card: [advice] to draw, and [held] when the next step has a lane
 *  decision the advice owns, so the junction's own lanes and lane words stay off the card even
 *  before the advice shows. */
class LaneCard(val advice: app.vela.core.nav.LaneAhead.Advice?, val held: Boolean)

@androidx.compose.runtime.Composable
internal fun rememberLaneAdvice(state: app.vela.ui.map.MapUiState, vm: app.vela.ui.map.MapViewModel, enabled: Boolean): LaneCard {
    val route = state.activeRoute
    androidx.compose.runtime.LaunchedEffect(route) { vm.ensureLaneProfile(route) }
    val dials = androidx.compose.runtime.remember(route) { app.vela.core.nav.LaneAhead.Dials.current() }
    val prof by LaneGuide.profile.collectAsState()
    val steps = androidx.compose.runtime.remember(route) { route?.maneuvers }
    val cum = androidx.compose.runtime.remember(route) { route?.polyline?.let(app.vela.core.nav.RouteProjection::cumulative) }
    if (!enabled || steps == null || cum == null || !dials.on || state.nav.offRoute) {
        androidx.compose.runtime.SideEffect { LaneGuide.setBand(null) }
        return LaneCard(null, false)
    }
    val next = state.nav.stepIndex
    val held = steps.getOrNull(next)?.lanes?.let(app.vela.core.nav.LaneAhead::decides) == true
    val profile = prof?.takeIf { it.first === route }?.second
    val advice = app.vela.core.nav.LaneAhead.advise(
        steps, next, state.nav.distanceToNextManeuver, state.mySpeed?.toDouble(), profile, state.nav.traveledM, dials,
    )
    // The band is worked out again every BAND_EVERY_M of travel, at a new step and when the profile
    // arrives: a source update re-lays the layer, so never per fix.
    val bucket = (state.nav.traveledM / BAND_EVERY_M).toInt()
    val band = androidx.compose.runtime.remember(route, next, bucket, profile, advice != null) {
        if (advice == null) null
        else app.vela.core.nav.LaneBand.draw(
            route!!.polyline, cum, steps, next, state.nav.traveledM, state.nav.distanceToNextManeuver, state.mySpeed?.toDouble(), profile, dials,
        )
    }
    androidx.compose.runtime.SideEffect { LaneGuide.setBand(band, if (state.nav.distanceToNextManeuver <= dials.bandZoomM) dials.bandZoom else 0.0) }
    return LaneCard(advice, held)
}

/** Travel between two workings of the lane band, meters. */
private const val BAND_EVERY_M = 200.0
