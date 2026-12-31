package app.vela.core.nav

import app.vela.core.model.Lane
import app.vela.core.model.LatLng
import app.vela.core.model.Maneuver
import app.vela.core.model.ManeuverType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaneBandTest {
    // About 3.3 km straight north out of Davis.
    private val line = (0..30).map { LatLng(38.55 + it * 0.001, -121.74) }
    private val cum = RouteProjection.cumulative(line)
    private val dials = LaneAhead.Dials()

    private fun lane(vararg ind: String, valid: Boolean = false) = Lane(ind.toList(), valid)
    private val exit = Maneuver(
        ManeuverType.RAMP_RIGHT, "x", line[25], 1000.0, 60.0,
        lanes = listOf(lane("straight"), lane("straight"), lane("straight"), lane("straight"), lane("slight right", valid = true)),
    )

    /** Meters east of the line, which runs north. */
    private fun east(p: LatLng) = (p.lng + 121.74) * 111_320.0 * Math.cos(Math.toRadians(38.55))
    private val laneM = LaneBand.LANE_M * LaneAhead.BAND_SCALE

    @Test fun theBandSitsOnTheUsableLanesThenOnTheRoadTaken() {
        val d = LaneBand.draw(line, cum, listOf(exit), 0, 1000.0, 1600.0, 30.0, null, dials)!!
        // Far out: four lanes, the right one, at three times true width.
        val far = d.sections.first()
        assertEquals(-2 * laneM, east(far.left), 0.1)
        assertEquals(2 * laneM, east(far.right), 0.1)
        assertEquals(laneM, east(far.bandLeft), 0.1)
        assertEquals(2 * laneM, east(far.bandRight), 0.1)
        // Just before the split: the exit lane has begun, five lanes, the right one.
        val near = d.sections.last { it.atM < 2600.0 }
        assertEquals(1.5 * laneM, east(near.bandLeft), 0.1)
        assertEquals(2.5 * laneM, east(near.bandRight), 0.1)
        // At the end: one lane on the line, at true width.
        assertEquals(-LaneBand.LANE_M / 2, east(d.sections.last().bandLeft), 0.1)
        assertEquals(LaneBand.LANE_M / 2, east(d.sections.last().bandRight), 0.1)
        assertEquals(3 + 4, d.laneLines.size)
    }

    @Test fun theBandSlidesOverAfterTheSplitWithoutAStep() {
        val d = LaneBand.draw(line, cum, listOf(exit), 0, 1000.0, 1600.0, 30.0, null, dials)!!
        d.sections.zipWithNext { a, b ->
            assertTrue(Math.abs(east(a.bandLeft) - east(b.bandLeft)) < laneM / 2)
            assertTrue(Math.abs(east(a.left) - east(b.left)) < laneM / 2)
        }
        // The lane lines end at the split.
        val split = 38.55 + 2600.0 / 111_320.0
        assertTrue(d.laneLines.flatten().all { it.lat < split + 0.0003 })
    }

    @Test fun aSharpCornerNeverRunsBackward() {
        val corner = (0..10).map { LatLng(38.55 + it * 0.0005, -121.74) } + (1..10).map { LatLng(38.555, -121.74 + it * 0.0005) }
        val c = RouteProjection.cumulative(corner)
        val turn = Maneuver(ManeuverType.TURN_RIGHT, "x", corner[10], 1000.0, 60.0, lanes = listOf(lane("straight"), lane("right", valid = true), lane("right", valid = true)))
        val d = LaneBand.draw(corner, c, listOf(turn), 0, c[10] - 200.0, 200.0, 10.0, null, dials)
        assertNotNull(d)
        d!!.sections.zipWithNext { a, b ->
            for ((p, q) in listOf(a.left to b.left, a.right to b.right, a.bandRight to b.bandRight)) {
                // North then east: the sum only grows, though an edge moves sideways as the road narrows.
                assertTrue((q.lat - p.lat) + (q.lng - p.lng) * Math.cos(Math.toRadians(38.55)) >= -1e-7)
            }
        }
    }

    @Test fun noAdviceNoBand() {
        val turn = Maneuver(ManeuverType.TURN_RIGHT, "x", line[10], 1000.0, 60.0)
        assertNull(LaneBand.draw(line, cum, listOf(turn), 0, 500.0, 200.0, 10.0, null, dials))
    }
}
