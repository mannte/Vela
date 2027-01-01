package app.vela.car

import app.vela.core.model.Route
import app.vela.core.model.TravelMode
import app.vela.core.nav.LaneAhead
import app.vela.core.nav.LaneBand
import app.vela.core.nav.LaneProfile
import app.vela.core.nav.NavSession
import app.vela.core.nav.RouteProjection
import app.vela.ui.nav.LaneGuide

/**
 * The lane band of the car's map (SPEC 10.2, Lanes ahead), worked out by the same rules as the
 * phone's. The phone's screen can be closed or show something else during a drive from the car, so
 * the car works out its own. Main thread only.
 */
internal class CarLaneBand {
    var drawing: LaneBand.Drawing? = null
        private set

    /** Zoom levels the car's camera adds while the band shows ([LaneAhead.zoomStep]). */
    var zoomStep = 0.0
        private set

    /** The camera's tilt while the band shows, degrees (dial `lanesBandTilt`). */
    var tiltDeg = LaneGuide.BAND_TILT_DEG
        private set

    private var route: Route? = null
    private var cum: DoubleArray? = null
    private var step = -1
    private var passing = false
    private var bucket = -1
    private var profile: LaneProfile? = null

    /** Brings the band up to the drive [s] at [speedMps]. It is worked out again every
     *  [LaneGuide.BAND_EVERY_M] of travel, at a new step, on a new route and when the profile arrives. */
    fun update(s: NavSession.State, speedMps: Double, mode: TravelMode, on: Boolean) {
        val r = s.route
        if (!on || !s.navigating || s.nav.offRoute || r == null || r.polyline.size < 2 || mode != TravelMode.DRIVE) { clear(); return }
        val dials = LaneAhead.Dials.current()
        val p = LaneGuide.profileFor(r)
        val toM = s.nav.distanceToNextManeuver
        val advice = LaneAhead.advise(r.maneuvers, s.nav.stepIndex, toM, speedMps, p, s.nav.traveledM, dials)
        val past = advice == null && LaneBand.passing(r.maneuvers, s.nav.stepIndex, s.nav.traveledM, toM, p, dials)
        if (advice == null && !past) { clear(); return }
        zoomStep = if (past) 0.0 else LaneAhead.zoomStep(toM, dials)
        val b = (s.nav.traveledM / LaneGuide.BAND_EVERY_M).toInt()
        if (drawing != null && r === route && s.nav.stepIndex == step && past == passing && b == bucket && p === profile) return
        if (r !== route || cum == null) cum = RouteProjection.cumulative(r.polyline)
        route = r; step = s.nav.stepIndex; passing = past; bucket = b; profile = p
        tiltDeg = app.vela.ui.AppTune.value("lanesBandTilt", LaneGuide.BAND_TILT_DEG).coerceIn(0.0, 60.0)
        drawing = LaneBand.draw(r.polyline, cum!!, r.maneuvers, step, s.nav.traveledM, toM, speedMps, p, dials)
        if (drawing == null) zoomStep = 0.0
    }

    fun clear() {
        drawing = null
        zoomStep = 0.0
        route = null
        cum = null
        profile = null
    }
}
