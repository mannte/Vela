package app.vela.core.nav

import app.vela.core.model.Lane
import app.vela.core.model.LatLng
import app.vela.core.model.Maneuver
import app.vela.core.model.ManeuverType
import app.vela.core.model.Route
import app.vela.core.model.RouteLeg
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

    // Four lanes, the exit lane beginning 400 m before the junction at 2,600 m.
    private val road = LaneProfile(listOf(LaneProfile.Stretch(0.0, 2200.0, 4, null), LaneProfile.Stretch(2200.0, 2600.0, 5, null)))
    private fun draw(p: LaneProfile? = road) = LaneBand.draw(line, cum, listOf(exit), 0, 1000.0, 1600.0, 30.0, p, dials)

    /** Meters east of the line, which runs north. */
    private fun east(p: LatLng) = (p.lng + 121.74) * 111_320.0 * Math.cos(Math.toRadians(38.55))
    private val laneM = LaneBand.LANE_M * LaneAhead.BAND_SCALE

    @Test fun theLineRunsDownTheLaneToUse() {
        val d = draw()!!
        // Far out: four lanes, the right one on the line, at three times true width.
        val far = d.sections.first()
        assertEquals(-3.5 * laneM, east(far.left), 0.1)
        assertEquals(0.5 * laneM, east(far.right), 0.1)
        assertEquals(-0.5 * laneM, east(far.bandLeft), 0.1)
        assertEquals(0.5 * laneM, east(far.bandRight), 0.1)
        // Just before the split the exit lane has begun: five lanes, the right one on the line.
        val near = d.sections.last { it.atM < 2600.0 }
        assertEquals(-4.5 * laneM, east(near.left), 0.1)
        assertEquals(-0.5 * laneM, east(near.bandLeft), 0.1)
        // At the end: one lane on the line, at true width.
        assertEquals(-LaneBand.LANE_M / 2, east(d.sections.last().bandLeft), 0.1)
        assertEquals(LaneBand.LANE_M / 2, east(d.sections.last().bandRight), 0.1)
    }

    @Test fun theBandStaysPutAtTheSplitWhileTheOtherLanesFallAway() {
        val d = draw()!!
        // From where the line has moved over to the exit lane until the other lanes are gone.
        d.sections.filter { it.atM in 2210.0 + LaneBand.SHIFT_FREEWAY_M..2600.0 + LaneBand.SLIDE_FREEWAY_M }.forEach {
            assertEquals(-0.5 * laneM, east(it.bandLeft), 0.1)
            assertEquals(0.5 * laneM, east(it.bandRight), 0.1)
        }
        d.sections.zipWithNext { a, b -> assertTrue(Math.abs(east(a.left) - east(b.left)) < laneM) }
    }

    /** The edges of the drawing at [p]'s latitude, and the band's. */
    private fun at(d: LaneBand.Drawing, p: LatLng) = d.sections.minByOrNull { Math.abs(it.left.lat - p.lat) }!!

    @Test fun aLaneLineKeepsItsPlaceAndNeverCrossesTheBand() {
        val d = draw()!!
        // While the exit lane opens, every lane line stays a whole number of lanes off the left edge.
        val before = (d.laneLines + d.blocks).flatMap { it.pts }.filter { (it.lat - 38.55) * 111_194.9 in 1000.0..2590.0 }
        assertTrue(before.size > 100)
        for (q in before) {
            val s = at(d, q)
            val lanes = (east(q) - east(s.left)) / laneM
            assertEquals(Math.round(lanes).toDouble(), lanes, 0.05)
            // One lane is blue: no line runs inside it.
            if (s.atM !in 2180.0..2300.0) assertTrue(east(q) <= east(s.bandLeft) + 0.1 || east(q) >= east(s.bandRight) - 0.1)
        }
    }

    /** A road off [fromM] along the line, [aside] meters further east every 10 m. */
    private fun off(fromM: Double, aside: Double, back: Boolean = false) = (0..25).map { i ->
        val p = RouteProjection.pointAt(line, cum, fromM + i * 10.0 * (if (back) -1 else 1))
        LatLng(p.lat, p.lng + i * aside / (111_320.0 * Math.cos(Math.toRadians(38.55))))
    }

    @Test fun anEarlierExitOpensBesideTheBandAndBendsAway() {
        val own = listOf("none")
        fun lanes(n: Int, exit: Int) = List(n) { own } + List(exit) { listOf("slight right") }
        val p = LaneProfile(
            listOf(
                LaneProfile.Stretch(0.0, 1500.0, 4, null),
                LaneProfile.Stretch(1500.0, 1800.0, 5, lanes(4, 1)),
                LaneProfile.Stretch(1800.0, 2200.0, 4, null), LaneProfile.Stretch(2200.0, 2600.0, 5, null),
            ),
            listOf(LaneProfile.SideRoad(1807.0, joins = false, right = true, lanes = 1, line = off(1807.0, 3.0))),
        )
        val d = draw(p)!!
        // The blue lane and the line keep to their lane past the whole exit.
        d.sections.filter { it.atM < 2190 }.forEach {
            assertEquals(-0.5 * laneM, east(it.bandLeft), 0.1); assertEquals(0.5 * laneM, east(it.bandRight), 0.1)
            assertEquals(-3.5 * laneM, east(it.left), 0.1)
        }
        // The exit lane is full just before the exit and gone at once at it: the side road has it.
        assertEquals(1.5 * laneM, east(d.sections.last { it.atM < 1807 }.right), 0.1)
        assertEquals(0.5 * laneM, east(d.sections.first { it.atM > 1807 }.right), 0.1)
        val side = d.sides.single()
        assertEquals(0.5 * laneM, east(side.left.first()), 0.5); assertEquals(1.5 * laneM, east(side.right.first()), 0.5)
        assertTrue(east(side.left.last()) > 2 * laneM)
        side.left.forEach { assertTrue(east(it) >= 0.5 * laneM - 0.5) } // never over the blue lane
        assertEquals(1.0, side.opacity.first(), 0.0); assertTrue(side.opacity.last() < 0.2)
        // The line between the two is a block marking before the exit.
        assertTrue(d.blocks.any { b -> b.pts.all { Math.abs(east(it) - 0.5 * laneM) < 0.1 } })
        // No edge line runs across the exit lane.
        val split = RouteProjection.pointAt(line, cum, 2590.0).lat
        d.edges.forEach { e -> e.pts.filter { it.lat < split }.zipWithNext { a, b -> assertTrue(Math.abs(east(a) - east(b)) < laneM / 2) } }
    }

    @Test fun aSecondExitLaneOpensInsideTheFirst() {
        fun marks(vararg m: String) = m.map { it.split(";") }
        val p = LaneProfile(
            listOf(
                LaneProfile.Stretch(0.0, 1500.0, 4, null),
                LaneProfile.Stretch(1500.0, 1800.0, 5, marks("straight", "straight", "straight", "straight;slight right", "slight right")),
                LaneProfile.Stretch(1800.0, 1890.0, 6, marks("straight", "straight", "straight", "straight", "slight right", "slight right")),
                LaneProfile.Stretch(1890.0, 2200.0, 4, null), LaneProfile.Stretch(2200.0, 2600.0, 5, null),
            ),
            listOf(LaneProfile.SideRoad(1890.0, joins = false, right = true, lanes = 2, line = off(1890.0, 3.0))),
        )
        val d = draw(p)!!
        fun m(q: LatLng) = cum.last() * (q.lat - 38.55) / (line.last().lat - 38.55)
        // The line between the two exit lanes sets off from the through lane's line and ends a lane
        // further out, as the outer edge does: the first exit lane keeps to the outside.
        val between = d.laneLines.single { l -> l.pts.all { m(it) in 1795.0..1895.0 } && east(l.pts.last()) > 1.3 * laneM }
        assertEquals(0.5 * laneM, east(between.pts.first()), 0.1)
        assertEquals(1.5 * laneM, east(between.pts.last()), 0.1)
        for (q in between.pts) assertEquals(laneM, east(at(d, q).right) - east(q), 0.5)
        // The blue lane beside it does not move.
        d.sections.filter { it.atM < 2190 }.forEach { assertEquals(0.5 * laneM, east(it.bandRight), 0.1) }
    }

    @Test fun whoseLaneANewLaneIs() {
        fun road(vararg n: Int, exit: Int) = LaneProfile(
            n.mapIndexed { i, c -> LaneProfile.Stretch(i * 300.0, (i + 1) * 300.0, c, null) },
            listOf(LaneProfile.SideRoad(n.size * 300.0, joins = false, right = true, lanes = exit, line = line)),
        )
        // No markings: three lanes, a fourth, then a fifth, for an exit of two.
        assertEquals(1, road(3, 4, 5, exit = 2).exitLanesAt(600.0, true, 2))
        // An exit of one: the fourth was a lane of the road itself, so the fifth is the exit's first.
        assertEquals(0, road(3, 4, 5, exit = 1).exitLanesAt(600.0, true, 1))
        // The first lane more has none before it.
        assertEquals(0, road(3, 4, 5, exit = 2).exitLanesAt(300.0, true, 2))
    }

    @Test fun aRoadThatJoinsBringsItsLane() {
        val p = LaneProfile(
            listOf(LaneProfile.Stretch(0.0, 2200.0, 4, null), LaneProfile.Stretch(2200.0, 2600.0, 5, null)),
            listOf(LaneProfile.SideRoad(2205.0, joins = true, right = true, lanes = 1, line = off(2205.0, 3.0, back = true))),
        )
        val d = draw(p)!!
        assertEquals(0.5 * laneM, east(d.sections.last { it.atM < 2205 }.right), 0.1)
        assertEquals(1.5 * laneM, east(d.sections.first { it.atM > 2205 }.right), 0.1)
        // It comes from behind, outside the road.
        val side = d.sides.single()
        assertTrue(side.left.all { it.lat <= RouteProjection.pointAt(line, cum, 2215.0).lat })
        assertTrue((side.left + side.right).all { east(it) >= 0.5 * laneM - 0.5 })
    }

    @Test fun theAlternativesLanesAreGreenBesideTheBlue() {
        val on = exit.copy(type = ManeuverType.KEEP_LEFT, lanes = exit.lanes.map { it.copy(valid = !it.valid) })
        val alt = LaneBand.Alternative(on, off(2600.0, -3.0))
        val d = LaneBand.draw(line, cum, listOf(exit), 0, 1000.0, 1600.0, 30.0, road, dials, alt)!!
        // Before the exit lane opens the blue lane is the fourth, and three are green.
        val g = d.green.first()
        assertEquals(-3.5 * laneM, east(g.left.first()), 0.1); assertEquals(-0.5 * laneM, east(g.right.first()), 0.1)
        // Past the split they go on along the alternative's own line.
        assertTrue(d.green.any { r -> r.left.last().lat > RouteProjection.pointAt(line, cum, 2750.0).lat && east(r.left.last()) < -4.5 * laneM })
        assertTrue(draw()!!.green.isEmpty())
    }

    @Test fun whereThisRouteGoesOnTheAlternativeStillHasItsLanes() {
        val go = LaneBand.goingOn(exit.copy(lanes = exit.lanes.dropLast(2) + listOf(Lane(listOf("straight", "slight right"), true), exit.lanes.last())))
        assertEquals(listOf(true, true, true, true, false), go.lanes.map { it.valid })
        fun route(l: List<LatLng>, m: List<Maneuver>) = Route(l, listOf(RouteLeg(3000.0, 100.0, null, m)), 3000.0, 100.0, null)
        val arrive = Maneuver(ManeuverType.ARRIVE, "x", line.last(), 0.0, 0.0)
        val away = line.take(26) + off(2780.0, 8.0)
        val at = exit.copy(location = line[25])
        val plan = LaneAlternative.plan(route(line, listOf(arrive)), cum, route(away, listOf(at, arrive)), 2850.0)!!
        assertNull(plan.currentStep)
        assertEquals(cum[25], plan.junctionM, 2.0)
        val d = LaneAlternative.draw(plan, line, cum, listOf(arrive), 0, 1300.0, 2000.0, 30.0, road.let { LaneProfile(listOf(LaneProfile.Stretch(0.0, 2400.0, 4, null), LaneProfile.Stretch(2400.0, 2900.0, 5, null))) }, dials)!!
        val s = d.sections.last { it.atM < cum[25] - 1 }
        assertTrue(east(s.bandRight) - east(s.bandLeft) > 3.9 * laneM) // four blue
        assertTrue(d.green.isNotEmpty())
    }

    @Test fun theDrawingStopsWhereTheMapHasNoLaneCount() {
        assertNull(draw(null))
        val d = draw(LaneProfile(listOf(LaneProfile.Stretch(0.0, 1500.0, 4, null))))!!
        assertTrue(d.sections.last().atM in 1450.0..1530.0)
        // It runs out onto the line, at one lane's true width.
        assertEquals(-LaneBand.LANE_M / 2, east(d.sections.last().left), 0.1)
        assertEquals(LaneBand.LANE_M / 2, east(d.sections.last().right), 0.1)
    }

    @Test fun aSharpCornerNeverRunsBackward() {
        val corner = (0..10).map { LatLng(38.55 + it * 0.0005, -121.74) } + (1..10).map { LatLng(38.555, -121.74 + it * 0.0005) }
        val c = RouteProjection.cumulative(corner)
        val turn = Maneuver(ManeuverType.TURN_RIGHT, "x", corner[10], 1000.0, 60.0, lanes = listOf(lane("straight"), lane("right", valid = true), lane("right", valid = true)))
        val d = LaneBand.draw(corner, c, listOf(turn), 0, c[10] - 200.0, 200.0, 10.0, LaneProfile(listOf(LaneProfile.Stretch(0.0, 5000.0, 3, null))), dials.copy(atTurns = true))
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
        assertNull(LaneBand.draw(line, cum, listOf(turn), 0, 500.0, 200.0, 10.0, road, dials))
    }

    @Test fun aCrossingsTurnLanesOpenAndCloseBesideLanesThatStayPut() {
        fun t(v: String) = LaneProfiles.turns(v)
        val fork = Maneuver(
            ManeuverType.KEEP_LEFT, "x", line[25], 1000.0, 60.0,
            lanes = listOf(lane("straight", valid = true), lane("straight", valid = true), lane("right"), lane("right")),
        )
        val p = LaneProfile(listOf(
            LaneProfile.Stretch(0.0, 2380.0, 2, null),
            LaneProfile.Stretch(2380.0, 2440.0, 4, t("left|through|through|right")),
            LaneProfile.Stretch(2440.0, 2500.0, 2, null),
            LaneProfile.Stretch(2500.0, 2600.0, 4, t("through|through|right|right")),
        ), roads = listOf(LaneProfile.RoadStretch(0.0, 2600.0, LaneProfile.Road.OTHER)))
        val d = LaneBand.draw(line, cum, listOf(fork), 0, 2320.0, 280.0, 12.0, p, dials)!!
        val w = LaneBand.LANE_M * LaneAhead.BAND_SCALE_CITY
        // Both lanes that go on are blue all the way, and neither moves sideways.
        d.sections.filter { it.atM < 2590.0 }.forEach {
            assertEquals(-1.5 * w, east(it.bandLeft), 0.2)
            assertEquals(0.5 * w, east(it.bandRight), 0.2)
        }
        // The crossing has a lane more on each side; the fork's two are both on the right.
        val crossing = d.sections.last { it.atM < 2440.0 }
        assertEquals(-2.5 * w, east(crossing.left), 0.3)
        assertEquals(1.5 * w, east(crossing.right), 0.3)
        val near = d.sections.last { it.atM < 2590.0 }
        assertEquals(-1.5 * w, east(near.left), 0.2)
        assertEquals(2.5 * w, east(near.right), 0.3)
    }

    // An exit of two lanes off a road of five at 1,000 m, then a fork on the ramp 300 m on.
    private val own = listOf("straight")
    private val off = listOf("slight right")
    private val two = listOf(
        Maneuver(ManeuverType.RAMP_RIGHT, "x", line[9], 300.0, 20.0, lanes = List(3) { lane("straight") } + List(2) { lane("slight right", valid = true) }),
        Maneuver(ManeuverType.FORK_LEFT, "x", line[12], 9000.0, 60.0, lanes = List(2) { lane("straight", valid = true) } + lane("slight right")),
        Maneuver(ManeuverType.RAMP_RIGHT, "x", line[30], 100.0, 60.0, lanes = exit.lanes),
    )
    private val ramp = LaneProfile(
        listOf(
            LaneProfile.Stretch(0.0, 1000.0, 5, List(3) { own } + List(2) { off }),
            LaneProfile.Stretch(1000.0, 1100.0, 2, null), LaneProfile.Stretch(1100.0, 1300.0, 3, List(2) { own } + listOf(off)),
            LaneProfile.Stretch(1300.0, 3000.0, 2, null),
        ),
        listOf(LaneProfile.SideRoad(1000.0, joins = false, right = false, lanes = 3, line = off(1000.0, -3.0)),
            LaneProfile.SideRoad(1300.0, joins = false, right = true, lanes = 1, line = off(1300.0, 3.0))),
    )
    private fun drive(next: Int, carM: Double, toM: Double) = LaneBand.draw(line, cum, two, next, carM, toM, 22.0, ramp, dials)

    @Test fun theRoadBehindASplitKeepsThatSplitsLanes() {
        val before = drive(0, 990.0, 10.0)!!
        val after = drive(1, 1005.0, 295.0)!!
        for (d in listOf(before, after)) {
            // Two blue lanes at the outside of five, and the same two on the ramp, without a gap or a jump.
            d.sections.filter { it.atM < 1290 }.forEach { assertEquals(2 * laneM, east(it.bandRight) - east(it.bandLeft), 0.2) }
            d.sections.filter { it.atM < 995 }.forEach { assertEquals(east(it.right), east(it.bandRight), 0.1); assertEquals(5 * laneM, east(it.right) - east(it.left), 0.1) }
            d.sections.zipWithNext { a, b -> assertTrue(Math.abs(east(a.bandLeft) - east(b.bandLeft)) < laneM / 3) }
            // The old road runs off to the left from the blue lanes' edge, never over them.
            val old = d.sides.first { it.left.last().lng < -121.74 }
            old.right.forEach { q -> assertTrue(east(q) <= east(at(d, q).bandLeft) + 0.5) }
        }
        // The same place on the road is drawn in the same place whichever step is next.
        assertEquals(before.sections.last { it.atM < 1250 }.let { east(it.right) - east(it.bandLeft) }, after.sections.last { it.atM < 1250 }.let { east(it.right) - east(it.bandLeft) }, 0.5)
        assertTrue(before.sections.last().atM > 1400)
    }

    @Test fun theDrawingRunsOnToTheNextExitOnceTheFirstIsNear() {
        // The exit at 2,600 m shows as soon as the fork at 1,300 m is passed, so it is drawn on to it.
        val far = listOf(two[0], two[1].copy(distanceMeters = 1300.0), two[2])
        fun end(next: Int, carM: Double, toM: Double) = LaneBand.draw(line, cum, far, next, carM, toM, 22.0, ramp, dials)!!.sections.last().atM
        assertEquals(2600.0 + LaneBand.PAST_M, end(1, 1100.0, 200.0), 1.0)
        // Not while the first one is still farther off than the screen shows.
        assertEquals(1300.0 + LaneBand.PAST_M, end(1, 250.0, 1050.0), 1.0)
    }

    @Test fun theLanesStayUntilTheRoadsHaveParted() {
        // Past the fork, with the next exit far ahead.
        assertTrue(LaneBand.passing(two, 2, 1350.0, 8950.0, ramp, dials))
        val d = drive(2, 1350.0, 8950.0)!!
        assertEquals(1300.0 + LaneBand.PAST_M, d.sections.last().atM, 1.0)
        assertTrue(!LaneBand.passing(two, 2, 1460.0, 8840.0, ramp, dials))
        assertNull(drive(2, 1460.0, 8840.0))
    }

    @Test fun aRealTurnHasNoLanesOnTheMap() {
        val turn = exit.copy(type = ManeuverType.TURN_RIGHT)
        assertNotNull(LaneAhead.advise(listOf(turn), 0, 200.0, 12.0, road, 2400.0, dials)) // the card has its arrows
        assertNull(LaneBand.draw(line, cum, listOf(turn), 0, 2400.0, 200.0, 12.0, road, dials))
        assertNull(LaneBand.draw(line, cum, listOf(turn.copy(distanceMeters = 500.0), exit), 1, 2650.0, 450.0, 12.0, null, dials))
        assertTrue(!LaneBand.passing(listOf(turn.copy(distanceMeters = 500.0), exit), 1, 2650.0, 450.0, road, dials))
    }

    @Test fun aLaneThatDoesNotTurnEndsAtTheCorner() {
        val corner = (0..10).map { LatLng(38.55 + it * 0.0005, -121.74) } + (1..10).map { LatLng(38.555, -121.74 - it * 0.0005) }
        val c = RouteProjection.cumulative(corner)
        val turn = Maneuver(ManeuverType.TURN_LEFT, "x", corner[10], 1000.0, 60.0, lanes = listOf(lane("left", valid = true), lane("straight")))
        val d = LaneBand.draw(corner, c, listOf(turn), 0, c[10] - 200.0, 200.0, 10.0, LaneProfile(listOf(LaneProfile.Stretch(0.0, 5000.0, 2, null))), dials.copy(atTurns = true))!!
        d.sections.filter { it.atM > c[10] + 1 }.forEach { assertEquals(it.bandRight, it.right); assertEquals(it.bandLeft, it.left) }
        assertTrue(d.sections.filter { it.atM < c[10] - 1 }.all { it.right != it.bandRight })
    }

    // A ramp of three lanes that a road of three joins on the left 1,810 m along, where the map has
    // all six for a moment, and an exit of two lanes 1.7 km on.
    private val merge = LaneProfile(
        listOf(LaneProfile.Stretch(0.0, 1800.0, 3, null), LaneProfile.Stretch(1800.0, 1830.0, 6, null), LaneProfile.Stretch(1830.0, 3200.0, 5, null)),
        listOf(LaneProfile.SideRoad(1810.0, joins = true, right = false, lanes = 3, line = off(1810.0, -3.0, back = true))),
    )
    private val exitOfTwo = Maneuver(
        ManeuverType.RAMP_RIGHT, "x", line[28], 100.0, 5.0,
        lanes = listOf(lane("straight"), lane("straight"), lane("straight"), lane("slight right", valid = true), lane("slight right", valid = true)),
    )
    private fun ramp(carM: Double, dials: LaneAhead.Dials = this.dials) = LaneBand.draw(line, cum, listOf(exitOfTwo), 0, carM, 3200.0 - carM, 30.0, merge, dials)

    @Test fun theLanesOfARampRunOnIntoTheRoadItJoinsWithoutABend() {
        val d = ramp(1700.0)!!
        // The two right lanes of the ramp are the two exit lanes of the road.
        d.sections.filter { it.atM in 1700.0..3100.0 }.forEach {
            assertEquals(-1.5 * laneM, east(it.bandLeft), 0.1)
            assertEquals(0.5 * laneM, east(it.bandRight), 0.1)
            assertEquals(0.5 * laneM, east(it.right), 0.1)
        }
        assertEquals(-2.5 * laneM, east(d.sections.last { it.atM < 1790 }.left), 0.1)
        assertEquals(-4.5 * laneM, east(d.sections.first { it.atM > 1830 }.left), 0.1)
        // The road that joins is there beside it.
        assertTrue(d.sides.isNotEmpty())
    }

    @Test fun aRampShowsNoLanesUntilTheRoadItJoinsIsAlongside() {
        assertNull(ramp(1500.0))
        assertNotNull(ramp(1600.0))
        assertNotNull(ramp(1500.0, dials.copy(merges = false)))
        assertNotNull(ramp(1500.0, dials.copy(mergeM = 400.0)))
    }

    @Test fun aLightOverAMotorwayIsAnotherRoadsUnlessTheMapHasItOnTheRoute() {
        val own = line[5]
        val p = LaneProfile(
            listOf(LaneProfile.Stretch(0.0, 3000.0, 2, null)),
            roads = listOf(LaneProfile.RoadStretch(0.0, 2000.0, LaneProfile.Road.MOTORWAY), LaneProfile.RoadStretch(2000.0, 3000.0, LaneProfile.Road.OTHER)),
            lights = listOf(own),
        )
        assertTrue(p.lightOfAnotherRoad(1000.0, line[9]))
        // A ramp meter, the end of a ramp, and a street.
        assertEquals(false, p.lightOfAnotherRoad(556.0, own))
        assertEquals(false, p.lightOfAnotherRoad(1980.0, line[18]))
        assertEquals(false, p.lightOfAnotherRoad(2500.0, line[22]))
    }
}
