package app.vela.core.nav

import app.vela.core.model.Lane
import app.vela.core.model.LatLng
import app.vela.core.model.Maneuver
import app.vela.core.model.ManeuverType
import app.vela.core.model.PassLanes
import app.vela.core.model.Route
import app.vela.core.model.RouteLeg
import app.vela.core.nav.LaneAhead.State.AWAY
import app.vela.core.nav.LaneAhead.State.USE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LanesShownTest {
    private val dials = LaneAhead.Dials()
    /** "s+|r": lanes left to right, "+" on the ones to use. */
    private fun lanes(s: String) = s.split('|').map { l ->
        Lane(l.trimEnd('+').map { mapOf('s' to "straight", 'l' to "left", 'r' to "right", 'x' to "slight right")[it]!! }, l.endsWith('+'))
    }
    private fun step(type: ManeuverType, lanes: String, after: Double = 5000.0) = Maneuver(type, "x", at(0.0), after, 60.0, lanes = if (lanes.isEmpty()) emptyList() else lanes(lanes))
    private fun at(m: Double) = LatLng(38.55 + m / 111_195.0, -121.74)
    private val freeway = LaneProfile(listOf(LaneProfile.Stretch(0.0, 9000.0, 4, null)), roads = listOf(LaneProfile.RoadStretch(0.0, 9000.0, LaneProfile.Road.MOTORWAY)))
    private fun row(s: Maneuver, carM: Double, stepM: Double, passes: List<LanesShown.Pass>, p: LaneProfile? = freeway) =
        LanesShown.row(listOf(s), 0, stepM - carM, carM, passes, p, dials)?.states

    private val exit = step(ManeuverType.RAMP_RIGHT, "s|s|s|x+|x+")
    private val earlier = LanesShown.Pass(3000.0, lanes("s+|s+|s+|s+|x|x"))

    @Test fun anEarlierExitsLanesComeFirst() {
        // Our exit is at 4,300 m, and two lanes leave at 3,000 m.
        assertEquals(listOf(USE, USE, USE, USE, AWAY, AWAY), row(exit, 2500.0, 4300.0, listOf(earlier)))
        assertEquals(listOf(AWAY, AWAY, AWAY, USE, USE), row(exit, 3001.0, 4300.0, listOf(earlier)))
    }

    @Test fun aPassedExitShowsWithNoDecisionOfOursNear() {
        assertEquals(listOf(USE, USE, USE, USE, AWAY, AWAY), row(exit, 1100.0, 8000.0, listOf(earlier)))
        assertNull(row(exit, 900.0, 8000.0, listOf(earlier)))
        assertNull(row(exit, 3100.0, 8000.0, listOf(earlier)))
    }

    @Test fun inAStreetTheyShowFrom500m() {
        val pass = LanesShown.Pass(3000.0, lanes("l|s+|s+"))
        val turn = step(ManeuverType.TURN_LEFT, "l+|s|s")
        assertNull(row(turn, 2450.0, 4000.0, listOf(pass), null))
        assertEquals(listOf(AWAY, USE, USE), row(turn, 2550.0, 4000.0, listOf(pass), null))
        assertNull(row(turn, 3100.0, 4000.0, listOf(pass), null))
        assertEquals(listOf(USE, AWAY, AWAY), row(turn, 3510.0, 4000.0, listOf(pass), null))
    }

    @Test fun withNoRoomLeftToMoveOverOnlyTheLanesForBothAreLit() {
        // Our exit is 400 m past the one passed, and its lane is the right one of the four that go on.
        val p = LaneProfile(
            listOf(LaneProfile.Stretch(0.0, 2700.0, 4, null), LaneProfile.Stretch(2700.0, 3000.0, 6, LaneProfiles.turns("through|through|through|through|slight_right|slight_right")), LaneProfile.Stretch(3000.0, 9000.0, 4, null)),
            roads = freeway.roads,
        )
        assertEquals(listOf(AWAY, AWAY, AWAY, USE, AWAY, AWAY), row(step(ManeuverType.RAMP_RIGHT, "s|s|s|s|x+"), 2500.0, 3400.0, listOf(earlier), p))
    }

    @Test fun theTwoSidesOfADividedCrossingAreOne() {
        // A left lane goes past the first side and turns at the second.
        assertEquals(lanes("l|s+|s+|r"), LanesShown.across(lanes("l+|s+|s+|r"), lanes("l|s+|s+")))
        // Sides that do not line up: the first one's.
        assertEquals(lanes("s+|s+|r"), LanesShown.across(lanes("s+|s+|r"), lanes("l|s+|s+|s+")))
    }

    @Test fun passesAreInOrderAndNotPartOfAStep() {
        val line = (0..40).map { at(it * 100.0) }
        val steps = listOf(
            Maneuver(ManeuverType.DEPART, "x", at(0.0), 1000.0, 60.0), Maneuver(ManeuverType.TURN_LEFT, "x", at(1000.0), 2000.0, 60.0, lanes = lanes("l+|s")),
            Maneuver(ManeuverType.ARRIVE, "x", at(3000.0), 0.0, 0.0),
        )
        fun pass(m: Double) = PassLanes(at(m), lanes("l|s+"))
        val r = Route(polyline = line, legs = listOf(RouteLeg(4000.0, 240.0, null, steps)), distanceMeters = 4000.0, durationSeconds = 240.0, durationInTrafficSeconds = null, summary = null,
            passLanes = listOf(pass(2500.0), pass(980.0), pass(1020.0), pass(500.0), pass(2530.0)))
        assertEquals(listOf(500, 2500), LanesShown.passes(r, RouteProjection.cumulative(line)).map { Math.round(it.atM / 10.0).toInt() * 10 })
    }
}
