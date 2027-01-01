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
import kotlin.math.abs
import kotlin.math.cos

class CrossingsTest {
    private val o = LatLng(38.55, -121.74)
    private val mLng = 111_320.0 * cos(Math.toRadians(o.lat))
    private fun p(x: Double, y: Double) = LatLng(o.lat + y / 111_320.0, o.lng + x / mLng)
    private fun x(q: LatLng) = (q.lng - o.lng) * mLng
    private fun y(q: LatLng) = (q.lat - o.lat) * 111_320.0
    private fun arm(dx: Double, dy: Double, at: Pair<Double, Double> = 0.0 to 0.0) = (0..11).map { p(at.first + dx * it * 10, at.second + dy * it * 10) }

    // North for 400 m, left at the crossing in the origin, west for 200 m, then right.
    private val line = (0..40).map { p(0.0, -400.0 + it * 10) } + (1..20).map { p(-it * 10.0, 0.0) } + (1..20).map { p(-200.0, it * 10.0) }
    private val cum = RouteProjection.cumulative(line)
    private val corner = cum[40]
    private val second = cum[60]
    private fun ways(west: Crossing.Way = Crossing.Way(arm(-1.0, 0.0), 1, 2)) = listOf(
        Crossing.Way(arm(0.0, -1.0), 3, 1), west, Crossing.Way(arm(0.0, 1.0), 1, 1), Crossing.Way(arm(1.0, 0.0), 2, 2),
    )
    private fun crossing(w: List<Crossing.Way> = ways(), left: Boolean = false) = Crossings.of(w, o, line, cum, corner, left)
    private fun lane(d: String, ok: Boolean) = Lane(listOf(d), ok)
    private val turn = Maneuver(ManeuverType.TURN_LEFT, "x", line[40], second - corner, 20.0, lanes = listOf(lane("left", true), lane("straight", false), lane("right", false)))
    private val next = Maneuver(ManeuverType.TURN_RIGHT, "x", line[60], 200.0, 20.0, lanes = listOf(lane("straight", false), lane("right", true)))
    private val stretches = listOf(LaneProfile.Stretch(0.0, corner, 3, null), LaneProfile.Stretch(corner, second, 2, null), LaneProfile.Stretch(second, second + 200, 1, null))
    private val dials = LaneAhead.Dials()
    private fun draw(crossings: List<Crossing>, steps: List<Maneuver> = listOf(turn), dials: LaneAhead.Dials = this.dials) =
        LaneBand.draw(line, cum, steps, 0, corner - 150, 150.0, 10.0, LaneProfile(stretches, crossings = crossings), dials)
    private val w = LaneBand.LANE_M * LaneAhead.BAND_SCALE_CITY

    @Test fun theLanesOfAStreetComeFromItsTags() {
        fun of(twoWay: Boolean, vararg t: Pair<String, String>) = Crossings.lanes(twoWay) { k -> t.toMap()[k] }
        assertEquals(3 to 0, of(false, "lanes" to "3"))
        assertEquals(2 to 1, of(true, "lanes" to "3", "lanes:forward" to "2", "lanes:backward" to "1"))
        assertEquals(1 to 1, of(true, "lanes" to "2"))
        assertEquals(2 to 1, of(true, "lanes" to "3", "lanes:forward" to "2"))
        assertEquals(1 to 3, of(true, "lanes" to "4", "lanes:backward" to "3"))
        assertNull(of(true, "lanes" to "3"))
        assertNull(of(false))
    }

    @Test fun theTurnsOfALineAreItsCorners() {
        val t = Crossings.turns(line, cum, LaneProfiles.samples(line))
        assertEquals(2, t.size)
        assertEquals(corner, t[0], 6.0)
        assertEquals(second, t[1], 6.0)
    }

    @Test fun aCrossingIsItsStreetsAndTheTwoTheRouteTakes() {
        val c = crossing()!!
        assertEquals(4, c.arms.size)
        assertEquals(3, c.arms[c.from].lanesIn)
        assertEquals(2, c.arms[c.onto].lanesOut)
        // The two carriageways of a divided street are one street.
        val divided = ways().dropLast(1) + Crossing.Way(arm(1.0, 0.0, 0.0 to 10.0), 2, 0) + Crossing.Way(arm(1.0, 0.0, 0.0 to -10.0), 0, 2)
        assertEquals(4, crossing(divided)!!.arms.size)
        // A bend, a street that cannot be driven into, and three roads side by side are not drawn.
        assertNull(crossing(ways().take(2)))
        assertNull(crossing(ways(west = Crossing.Way(arm(-1.0, 0.0), 2, 0))))
        assertNull(crossing(divided + Crossing.Way(arm(1.0, 0.0, 0.0 to 20.0), 1, 0)))
    }

    @Test fun aTurnIsDrawnOnlyWhereEveryStreetsLanesAreKnown() {
        assertNull(draw(emptyList()))
        assertNotNull(draw(listOf(crossing()!!)))
        assertNull(draw(listOf(crossing()!!), dials = dials.copy(crossings = false)))
    }

    @Test fun theBlueRunsFromTheTurnLaneIntoTheNearestLaneOfTheNextStreet() {
        val d = draw(listOf(crossing()!!))!!
        // Before: the left of three lanes. After: the left of the two that go west.
        val before = d.sections.last { it.atM < corner - 60 }
        assertEquals(x(before.left), x(before.bandLeft), 0.2)
        assertEquals(3 * w, x(before.right) - x(before.left), 0.3)
        val after = d.sections.first { it.atM > corner + 45 }
        assertEquals(w, y(after.bandRight) - y(after.bandLeft), 0.3)
        assertEquals(y(after.left), y(after.bandLeft), 0.2)
        assertEquals(2 * w, y(after.right) - y(after.left), 0.3)
        // One band, as wide all the way round, and only it on the crossing.
        d.sections.filter { abs(it.atM - corner) < 12 }.forEach { assertEquals(it.left, it.bandLeft); assertEquals(it.right, it.bandRight) }
        // The streets not taken are there: something north and something east of the crossing.
        val all = d.sides.flatMap { it.left + it.right }
        assertTrue(all.any { y(it) > 60 && abs(x(it)) < 25 })
        assertTrue(all.any { x(it) > 60 && abs(y(it)) < 25 })
    }

    @Test fun theBlueMovesOverForATurnThatFollows() {
        val atNext = Crossings.of(
            listOf(Crossing.Way(arm(1.0, 0.0, -200.0 to 0.0), 2, 1), Crossing.Way(arm(0.0, 1.0, -200.0 to 0.0), 1, 1), Crossing.Way(arm(-1.0, 0.0, -200.0 to 0.0), 1, 1)),
            p(-200.0, 0.0), line, cum, second, false,
        )!!
        val d = draw(listOf(crossing()!!, atNext), listOf(turn, next))!!
        val first = d.sections.first { it.atM > corner + 25 }
        val last = d.sections.last { it.atM < second - 25 }
        assertEquals(y(first.left), y(first.bandLeft), 2.0)
        assertEquals(y(last.right), y(last.bandRight), 0.3)
        assertEquals(2 * w, y(last.right) - y(last.left), 0.3)
    }

    @Test fun pastACrossingTheLanesEndBeforeTheNextCorner() {
        val d = draw(listOf(crossing()!!), listOf(turn.copy(distanceMeters = 80.0), next.copy(lanes = emptyList())))!!
        assertEquals(corner + 80 - LaneBand.TURN_CLEAR_M, d.sections.last().atM, 1.0)
    }

    @Test fun whereTrafficDrivesOnTheLeftTheOncomingLanesAreOnTheRight() {
        fun beside(left: Boolean) = draw(listOf(crossing(left = left)!!))!!.sides.flatMap { it.left + it.right }.filter { y(it) in -80.0..-50.0 }
        val line = x(draw(listOf(crossing()!!))!!.sections.last { it.atM < corner - 60 }.left)
        assertTrue(beside(false).all { x(it) <= line + 0.3 })
        assertTrue(beside(true).all { x(it) >= line + 3 * w - 0.3 })
    }

    @Test fun aLaneThatEndsBeforeTheStopLineEndsOnItsOwnSide() {
        // Three lanes, the left one without an arrow; the last 30 m and the card have the other two.
        val card = Maneuver(ManeuverType.TURN_RIGHT, "x", line[60], 200.0, 20.0, lanes = listOf(lane("straight", false), Lane(listOf("straight", "right"), true)))
        val both = listOf(listOf("straight"), listOf("straight", "right"))
        val at = cum[60]
        val x = Crossings.of(
            listOf(Crossing.Way(arm(1.0, 0.0), 2, 1), Crossing.Way(arm(0.0, 1.0), 1, 2), Crossing.Way(arm(-1.0, 0.0), 1, 1)).map { w -> w.copy(line = w.line.map { p(x(it) - 200, y(it)) }) },
            p(-200.0, 0.0), line, cum, at, false,
        )!!
        val road = LaneProfile(listOf(LaneProfile.Stretch(at - 200, at - 30, 3, listOf(listOf("none")) + both), LaneProfile.Stretch(at - 30, at, 2, both), LaneProfile.Stretch(at, at + 200, 2, null)), crossings = listOf(x))
        val a = LaneAhead.advise(listOf(card), 0, 100.0, 10.0, road, at - 100, dials)!!
        assertEquals(2..2, a.band)
        val d = LaneBand.draw(line, cum, listOf(card), 0, at - 100, 100.0, 10.0, road, dials)!!
        // West along y = 0: right is north. The blue is the right lane all the way.
        for (q in d.sections.filter { it.atM in at - 100..at - 21 }) {
            assertEquals(0.5 * w, y(q.right), 0.1)
            assertEquals(0.5 * w, y(q.bandRight), 0.1)
            assertEquals(-0.5 * w, y(q.bandLeft), 0.1)
        }
        assertEquals(-2.5 * w, y(d.sections.last { it.atM < at - 60 }.left), 0.1)
        assertEquals(-1.5 * w, y(d.sections.last { it.atM < at - 21 }.left), 0.1)
    }
}
