package app.vela.core.nav

import app.vela.core.model.Lane
import app.vela.core.model.LatLng
import app.vela.core.model.Maneuver
import app.vela.core.model.ManeuverType
import app.vela.core.nav.LaneAhead.State.AWAY
import app.vela.core.nav.LaneAhead.State.OK
import app.vela.core.nav.LaneAhead.State.USE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaneAheadTest {
    private val dials = LaneAhead.Dials()
    private val at = LatLng(38.55, -121.74)

    private fun lane(vararg ind: String, valid: Boolean = false) = Lane(ind.toList(), valid)
    private fun step(type: ManeuverType, lanes: List<Lane>, after: Double = 5000.0) =
        Maneuver(type, "x", at, after, 60.0, lanes = lanes)

    // A freeway exit: four through lanes, an exit lane on the right.
    private val exitLanes = listOf(
        lane("straight"), lane("straight"), lane("straight"), lane("straight"),
        lane("slight right", valid = true),
    )

    @Test fun farFromAnExitTheRowIsTheRoadNowWithNoExitArrow() {
        val a = LaneAhead.advise(listOf(step(ManeuverType.RAMP_RIGHT, exitLanes)), 0, 1800.0, 30.0, dials = dials)!!
        assertEquals(4, a.now.size)
        assertTrue(a.now.arrows.all { it == listOf("straight") })
        assertEquals(listOf(AWAY, AWAY, OK, USE), a.now.states)
        assertEquals(1000.0, a.okUntilM!!, 0.1)
        assertEquals(3..3, a.band)
        assertTrue(a.estimated)
        // The junction's own lanes come as a preview, since they differ from the road now.
        assertEquals(1, a.stages.size)
        assertEquals(5, a.stages[0].row.size)
    }

    @Test fun nearTheExitTheExitLaneShowsAndNoLaneIsFineForNow() {
        val a = LaneAhead.advise(listOf(step(ManeuverType.RAMP_RIGHT, exitLanes)), 0, 300.0, 30.0, dials = dials)!!
        assertEquals(5, a.now.size)
        assertEquals(listOf(AWAY, AWAY, AWAY, AWAY, USE), a.now.states)
        assertNull(a.okUntilM)
        assertTrue(a.stages.isEmpty())
    }

    @Test fun beyondTheShowDistanceNothingShows() {
        assertNull(LaneAhead.advise(listOf(step(ManeuverType.RAMP_RIGHT, exitLanes)), 0, 2500.0, 25.0, dials = dials))
        // At 40 m/s, 60 s is 2.4 km.
        assertTrue(LaneAhead.advise(listOf(step(ManeuverType.RAMP_RIGHT, exitLanes)), 0, 2300.0, 40.0, dials = dials) != null)
    }

    @Test fun aCityTurnShowsFrom300m() {
        val lanes = listOf(lane("left"), lane("straight"), lane("straight"), lane("right", valid = true))
        val s = listOf(step(ManeuverType.TURN_RIGHT, lanes))
        assertNull(LaneAhead.advise(s, 0, 400.0, 12.0, dials = dials))
        val a = LaneAhead.advise(s, 0, 250.0, 12.0, dials = dials)!!
        // A turn lane is its own turn, so its arrows show as they are.
        assertEquals(listOf("right"), a.now.arrows[3])
        assertEquals(listOf(AWAY, AWAY, OK, USE), a.now.states)
    }

    @Test fun twoExitLanesAreKeptInTheEstimate() {
        val lanes = listOf(lane("straight"), lane("straight"), lane("straight"), lane("slight right", valid = true), lane("slight right", valid = true))
        val a = LaneAhead.advise(listOf(step(ManeuverType.KEEP_RIGHT, lanes)), 0, 1500.0, 28.0, dials = dials)!!
        assertEquals(5, a.now.size)
        assertEquals(listOf(AWAY, AWAY, OK, USE, USE), a.now.states)
        assertEquals(3..4, a.band)
    }

    @Test fun theProfileGivesTheRoadUnderTheCar() {
        val profile = LaneProfile(listOf(
            LaneProfile.Stretch(0.0, 3000.0, 3, null),
            LaneProfile.Stretch(3000.0, 3500.0, 4, listOf(listOf("through"), listOf("through"), listOf("through"), listOf("slight_right"))),
        ))
        val s = listOf(step(ManeuverType.RAMP_RIGHT, listOf(lane("straight"), lane("straight"), lane("straight"), lane("slight right", valid = true))))
        val far = LaneAhead.advise(s, 0, 1500.0, 30.0, profile, carM = 2000.0, dials = dials)!!
        assertFalse(far.estimated)
        assertEquals(3, far.now.size)
        assertEquals(listOf(AWAY, OK, USE), far.now.states)
        val near = LaneAhead.advise(s, 0, 300.0, 30.0, profile, carM = 3200.0, dials = dials)!!
        assertEquals(4, near.now.size)
        assertEquals(USE, near.now.states[3])
    }

    @Test fun aLeftExitLinesUpOnTheRight() {
        val lanes = listOf(lane("slight left", valid = true), lane("straight"), lane("straight"), lane("straight"))
        val a = LaneAhead.advise(listOf(step(ManeuverType.RAMP_LEFT, lanes)), 0, 1500.0, 30.0, dials = dials)!!
        assertEquals(listOf(USE, OK, AWAY), a.now.states)
    }

    @Test fun closeDecisionsComeAsSteps() {
        // Ramp right, then keep left on the ramp 300 m on.
        val ramp = step(ManeuverType.RAMP_RIGHT, listOf(lane("straight"), lane("straight"), lane("straight", "right", valid = true)), after = 300.0)
        val keep = step(ManeuverType.KEEP_LEFT, listOf(lane("slight left", valid = true), lane("straight")))
        val a = LaneAhead.advise(listOf(ramp, keep), 0, 250.0, 14.0, dials = dials)!!
        assertEquals(2, a.stages.size)
        assertEquals(550.0, a.stages[1].inM, 0.1)
        assertEquals(listOf(USE, AWAY), a.stages[1].row.states)
    }

    @Test fun lanesThatDecideNothingShowNothing() {
        val all = listOf(lane("straight", valid = true), lane("straight", valid = true))
        assertNull(LaneAhead.advise(listOf(step(ManeuverType.KEEP_RIGHT, all)), 0, 200.0, 30.0, dials = dials))
    }

    @Test fun theDialTurnsItOff() {
        assertNull(LaneAhead.advise(listOf(step(ManeuverType.RAMP_RIGHT, exitLanes)), 0, 300.0, 30.0, dials = dials.copy(on = false)))
    }

    @Test fun profileLookup() {
        val p = LaneProfile(listOf(LaneProfile.Stretch(0.0, 10.0, 2, null), LaneProfile.Stretch(20.0, 30.0, 3, null)))
        assertEquals(2, p.at(5.0)!!.count)
        assertNull(p.at(15.0))
        assertEquals(3, p.at(20.0)!!.count)
        assertNull(p.at(30.0))
    }
}
