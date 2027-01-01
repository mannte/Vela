package app.vela.core.nav

import app.vela.core.model.LatLng
import app.vela.core.model.Route
import app.vela.core.model.RouteLeg
import app.vela.core.model.TrafficSpan
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A congested stretch gets a delay only from a jam the reply names ([JamDelays]), and the bar shows it. */
class JamDelaysTest {
    private fun jam(at: Double, len: Double, s: Double) = JamDelays.Jam(at, len, s)

    @Test fun aStretchTakesTheDelayOfTheJamItLiesIn() {
        val out = JamDelays.mark(
            listOf(TrafficSpan(1, 1_000.0, 500.0), TrafficSpan(2, 1_500.0, 700.0), TrafficSpan(1, 9_000.0, 300.0)),
            listOf(jam(1_200.0, 1_000.0, 420.0)),
        )
        assertEquals(listOf(420.0, 420.0, null), out.map { it.delaySeconds })
    }

    @Test fun twoJamsCloseTogetherKeepTheirOwnNumbers() {
        val out = JamDelays.mark(listOf(TrafficSpan(2, 1_000.0, 500.0), TrafficSpan(2, 1_700.0, 500.0)), listOf(jam(1_000.0, 500.0, 480.0), jam(1_700.0, 500.0, 600.0)))
        assertEquals(listOf(480.0, 600.0), JamDelays.jams(out).map { it.first().delaySeconds })
    }

    @Test fun aFresherReplyReplacesTheNumberAndAStretchItLeavesOutLosesIt() {
        val shown = listOf(TrafficSpan(2, 1_000.0, 500.0, 420.0), TrafficSpan(1, 9_000.0, 500.0, 60.0))
        val out = JamDelays.carry(shown, listOf(TrafficSpan(2, 1_200.0, 500.0, 300.0)))
        assertEquals(300.0, out[0].delaySeconds!!, 0.0)
        assertNull(out[1].delaySeconds)
    }

    @Test fun theBarPutsOneNumberBesideTheJam() {
        val route = Route(
            polyline = listOf(LatLng(38.5, -121.7), LatLng(38.5, -121.5)),
            legs = listOf(RouteLeg(20_000.0, 900.0, null, emptyList())),
            distanceMeters = 20_000.0, durationSeconds = 900.0, durationInTrafficSeconds = null,
            trafficSpans = listOf(TrafficSpan(1, 1_000.0, 500.0, 420.0), TrafficSpan(2, 1_500.0, 500.0, 420.0), TrafficSpan(1, 4_000.0, 500.0, 20.0)),
        )
        val d = RouteBar.build(route, traveledM = 0.0).delays
        assertEquals(1, d.size)
        assertEquals(7, d[0].minutes)
        assertEquals(0.3, d[0].at, 0.001)
        // Half driven through, the number stays by the part that is left.
        assertEquals(0.05, RouteBar.build(route, traveledM = 1_500.0).delays[0].at, 0.001)
    }
}
