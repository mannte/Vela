package app.vela.core.nav

import app.vela.core.model.Lane
import app.vela.core.model.LatLng
import app.vela.core.model.Maneuver
import app.vela.core.model.ManeuverType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LaneBandTest {
    // About 3.3 km straight north out of Davis.
    private val line = (0..30).map { LatLng(38.55 + it * 0.001, -121.74) }
    private val cum = RouteProjection.cumulative(line)
    private val dials = LaneAhead.Dials()

    private fun lane(vararg ind: String, valid: Boolean = false) = Lane(ind.toList(), valid)

    @Test fun theBandSitsOnTheUsableLanesThenOnTheRoadTaken() {
        val exit = Maneuver(
            ManeuverType.RAMP_RIGHT, "x", line[25], 1000.0, 60.0,
            lanes = listOf(lane("straight"), lane("straight"), lane("straight"), lane("straight"), lane("slight right", valid = true)),
        )
        val car = 1000.0
        val toNext = 1600.0
        val p = LaneBand.pieces(line, cum, listOf(exit), 0, car, toNext, 30.0, null, dials)
        assertTrue(p.size >= 3)
        // Far out: four lanes, the right one, 1.5 lanes right of the middle.
        assertEquals(1.5 * LaneBand.LANE_M, p[0].offsetM, 1e-6)
        assertEquals(LaneBand.LANE_M, p[0].widthM, 1e-6)
        assertEquals(3, p[0].lineOffsetsM.size)
        // The last 400 m: the exit lane has begun, five lanes, the right one, two lanes right.
        val near = p[p.size - 2]
        assertEquals(2.0 * LaneBand.LANE_M, near.offsetM, 1e-6)
        assertEquals(4, near.lineOffsetsM.size)
        // Past the junction: one lane, on the line.
        assertEquals(0.0, p.last().offsetM, 1e-6)
        assertEquals(LaneBand.LANE_M, p.last().widthM, 1e-6)
    }

    @Test fun noAdviceNoBand() {
        val turn = Maneuver(ManeuverType.TURN_RIGHT, "x", line[10], 1000.0, 60.0)
        assertTrue(LaneBand.pieces(line, cum, listOf(turn), 0, 500.0, 200.0, 10.0, null, dials).isEmpty())
    }

    @Test fun sliceKeepsTheVerticesBetween() {
        val s = LaneBand.slice(line, cum, 50.0, 350.0)
        assertEquals(5, s.size) // start, three vertices, end
        assertTrue(LaneBand.slice(line, cum, 400.0, 300.0).isEmpty())
    }
}
