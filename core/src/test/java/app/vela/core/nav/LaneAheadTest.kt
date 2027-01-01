package app.vela.core.nav

import app.vela.core.model.Lane
import app.vela.core.model.LatLng
import app.vela.core.model.Maneuver
import app.vela.core.model.ManeuverType
import app.vela.core.nav.LaneAhead.State.AWAY
import app.vela.core.nav.LaneAhead.State.OK
import app.vela.core.nav.LaneAhead.State.USE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LaneAheadTest {
    private val dials = LaneAhead.Dials()
    private val at = LatLng(38.55, -121.74)

    private fun lane(vararg ind: String, valid: Boolean = false) = Lane(ind.toList(), valid)
    private fun step(type: ManeuverType, lanes: List<Lane>, after: Double = 5000.0) =
        Maneuver(type, "x", at, after, 60.0, lanes = lanes)

    /** A road of [count] lanes all the way, no markings. */
    private fun road(count: Int, leftSide: Boolean = false) = LaneProfile(listOf(LaneProfile.Stretch(0.0, 100_000.0, count, null, leftSide)))
    private fun advise(s: List<Maneuver>, toM: Double, p: LaneProfile? = road(4), d: LaneAhead.Dials = dials) =
        LaneAhead.advise(s, 0, toM, p, carM = 1000.0, dials = d)

    // A freeway exit: four through lanes, an exit lane on the right.
    private val exitLanes = listOf(
        lane("straight"), lane("straight"), lane("straight"), lane("straight"),
        lane("slight right", valid = true),
    )

    @Test fun farFromAnExitTheRowIsTheRoadNowWithNoExitArrow() {
        val a = advise(listOf(step(ManeuverType.RAMP_RIGHT, exitLanes)), 1800.0)!!
        assertEquals(4, a.now.size)
        assertTrue(a.now.arrows.all { it == listOf("straight") })
        assertEquals(listOf(AWAY, AWAY, OK, USE), a.now.states)
        assertEquals(1000.0, a.okUntilM!!, 0.1)
        assertEquals(3..3, a.band)
        // The junction's own lanes come as a preview, since they differ from the road now.
        assertEquals(1, a.stages.size)
        assertEquals(5, a.stages[0].row.size)
    }

    @Test fun nearTheExitTheExitLaneShowsAndNoLaneIsFineForNow() {
        val p = LaneProfile(listOf(LaneProfile.Stretch(0.0, 9000.0, 5, exitLanes.map { it.indications })))
        val a = advise(listOf(step(ManeuverType.RAMP_RIGHT, exitLanes)), 300.0, p)!!
        assertEquals(5, a.now.size)
        assertEquals(listOf(AWAY, AWAY, AWAY, AWAY, USE), a.now.states)
        assertNull(a.okUntilM)
        assertTrue(a.stages.isEmpty())
    }

    @Test fun withNoLaneCountOnTheMapThereIsNoAdvice() {
        val s = listOf(step(ManeuverType.RAMP_RIGHT, exitLanes))
        assertNull(advise(s, 300.0, null))
        // The car is in a gap between two tagged stretches.
        val gap = LaneProfile(listOf(LaneProfile.Stretch(0.0, 900.0, 4, null), LaneProfile.Stretch(1100.0, 3000.0, 4, null)))
        assertNull(advise(s, 300.0, gap))
    }

    @Test fun theLanesShowOnlyWhereTheyAreKnownAllTheWay() {
        fun known(vararg r: ClosedFloatingPointRange<Double>) = LaneProfile(r.map { LaneProfile.Stretch(it.start, it.endInclusive, 4, null) })
        val s = listOf(step(ManeuverType.RAMP_RIGHT, exitLanes))
        fun shows(carM: Double, p: LaneProfile) = LaneAhead.advise(s, 0, 2000.0 - carM, p, carM, dials) != null
        // A gap between the car and the junction: nothing until the car is past it.
        val gap = known(0.0..900.0, 1100.0..2100.0)
        assertEquals(false, shows(800.0, gap))
        assertTrue(shows(1100.0, gap))
        // A few meters without a count, as in a crossing or on a bridge, are no gap.
        assertTrue(shows(800.0, known(0.0..900.0, 950.0..2100.0)))
        // Known for the last 80 m only: they would flash by, so they stay off.
        assertEquals(false, shows(1950.0, known(0.0..900.0, 1920.0..2100.0)))
        // The count stops well short of the junction.
        assertEquals(false, shows(800.0, known(0.0..1800.0)))
    }

    private fun side(atM: Double, joins: Boolean, right: Boolean = true, lanes: Int = 1) = LaneProfile.SideRoad(atM, joins, right, lanes, emptyList())

    @Test fun aLaneThatOnlyBringsARoadInIsNotToBeUsed() {
        // Four lanes, one more from a joining road that ends 250 m on, then the exit's own lane.
        val p = LaneProfile(
            listOf(LaneProfile.Stretch(0.0, 1500.0, 4, null), LaneProfile.Stretch(1500.0, 1750.0, 5, null), LaneProfile.Stretch(1750.0, 2200.0, 4, null), LaneProfile.Stretch(2200.0, 2600.0, 5, null)),
            sideRoads = listOf(side(1495.0, joins = true)),
        )
        fun states(carM: Double) = LaneAhead.advise(listOf(step(ManeuverType.RAMP_RIGHT, exitLanes)), 0, 2600.0 - carM, p, carM, dials)!!.now.states
        assertEquals(listOf(AWAY, AWAY, OK, USE, AWAY), states(1600.0))
        assertEquals(listOf(AWAY, AWAY, AWAY, AWAY, USE), states(2300.0))
    }

    @Test fun aLaneThatJoinsAndLeavesAgainBelongsToTheEarlierExit() {
        // No markings where it joins: the road that leaves there says it goes.
        val p = LaneProfile(
            listOf(LaneProfile.Stretch(0.0, 1500.0, 3, null), LaneProfile.Stretch(1500.0, 1900.0, 4, null), LaneProfile.Stretch(1900.0, 2600.0, 3, null)),
            sideRoads = listOf(side(1500.0, joins = true), side(1905.0, joins = false)),
        )
        val a = LaneAhead.advise(listOf(step(ManeuverType.RAMP_RIGHT, exitLanes)), 0, 1000.0, p, 1600.0, dials)!!
        assertEquals(listOf(AWAY, OK, USE, AWAY), a.now.states)
        // With nothing to say where the lane goes, none is called a lane that ends.
        val b = LaneAhead.advise(listOf(step(ManeuverType.RAMP_RIGHT, exitLanes)), 0, 1000.0, LaneProfile(p.stretches), 1600.0, dials)!!
        assertEquals(listOf(AWAY, AWAY, OK, USE), b.now.states)
    }

    // Three lanes, the two on the right go to the ramp.
    private val twoToTheRamp = listOf(lane("straight"), lane("slight right", valid = true), lane("slight right", valid = true))
    private fun arrow(vararg after: Maneuver, gap: Double, leftSide: Boolean = false) =
        advise(listOf(step(ManeuverType.RAMP_RIGHT, twoToTheRamp, after = gap)) + after, 500.0, road(3, leftSide))!!.arrow

    @Test fun theArrowGoesInTheLaneTheNextChangeWants() {
        val left = step(ManeuverType.KEEP_LEFT, emptyList())
        val right = step(ManeuverType.TURN_RIGHT, emptyList())
        val straight = step(ManeuverType.CONTINUE, emptyList(), after = 300.0)
        assertEquals(1, arrow(left, gap = 600.0))
        assertEquals(2, arrow(right, gap = 600.0))
        assertEquals(1, arrow(straight, left, gap = 300.0))
    }

    @Test fun withNoChangeComingUpTheArrowGoesInTheSlowLane() {
        val left = step(ManeuverType.KEEP_LEFT, emptyList())
        assertEquals(2, arrow(gap = 600.0))
        assertEquals(2, arrow(left, gap = 9000.0))
        assertEquals(1, arrow(gap = 600.0, leftSide = true))
    }

    @Test fun beyondTheShowDistanceNothingShows() {
        assertNull(advise(listOf(step(ManeuverType.RAMP_RIGHT, exitLanes)), 2001.0))
        assertTrue(advise(listOf(step(ManeuverType.RAMP_RIGHT, exitLanes)), 1999.0) != null)
    }

    @Test fun aCityTurnShowsFrom500m() {
        val lanes = listOf(lane("left"), lane("straight"), lane("straight"), lane("right", valid = true))
        val s = listOf(step(ManeuverType.TURN_RIGHT, lanes))
        assertNull(advise(s, 501.0))
        val a = advise(s, 250.0, LaneProfile(listOf(LaneProfile.Stretch(0.0, 9000.0, 4, lanes.map { it.indications }))))!!
        // A turn lane is its own turn, so its arrows show as they are.
        assertEquals(listOf("right"), a.now.arrows[3])
        assertEquals(listOf(AWAY, AWAY, OK, USE), a.now.states)
    }

    @Test fun bothExitLanesAreUsable() {
        val lanes = listOf(lane("straight"), lane("straight"), lane("straight"), lane("slight right", valid = true), lane("slight right", valid = true))
        val a = advise(listOf(step(ManeuverType.KEEP_RIGHT, lanes)), 1500.0, road(5))!!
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
        val far = LaneAhead.advise(s, 0, 1500.0, profile, carM = 2000.0, dials = dials)!!
        assertEquals(3, far.now.size)
        assertEquals(listOf(AWAY, OK, USE), far.now.states)
        val near = LaneAhead.advise(s, 0, 300.0, profile, carM = 3200.0, dials = dials)!!
        assertEquals(4, near.now.size)
        assertEquals(USE, near.now.states[3])
    }

    @Test fun aLeftExitLinesUpOnTheRight() {
        val lanes = listOf(lane("slight left", valid = true), lane("straight"), lane("straight"), lane("straight"))
        val a = advise(listOf(step(ManeuverType.RAMP_LEFT, lanes)), 1500.0, road(3))!!
        assertEquals(listOf(USE, OK, AWAY), a.now.states)
    }

    @Test fun closeDecisionsComeAsSteps() {
        // Ramp right, then keep left on the ramp 300 m on.
        val ramp = step(ManeuverType.RAMP_RIGHT, listOf(lane("straight"), lane("straight"), lane("straight", "right", valid = true)), after = 300.0)
        val keep = step(ManeuverType.KEEP_LEFT, listOf(lane("slight left", valid = true), lane("straight")))
        val a = advise(listOf(ramp, keep), 250.0, road(3))!!
        assertEquals(2, a.stages.size)
        assertEquals(550.0, a.stages[1].inM, 0.1)
        assertEquals(listOf(USE, AWAY), a.stages[1].row.states)
    }

    @Test fun lanesThatDecideNothingShowNothing() {
        val all = listOf(lane("straight", valid = true), lane("straight", valid = true))
        assertNull(advise(listOf(step(ManeuverType.KEEP_RIGHT, all)), 200.0))
    }

    @Test fun theDialTurnsItOff() {
        assertNull(advise(listOf(step(ManeuverType.RAMP_RIGHT, exitLanes)), 300.0, d = dials.copy(on = false)))
    }

    @Test fun profileLookup() {
        val p = LaneProfile(listOf(LaneProfile.Stretch(0.0, 10.0, 2, null), LaneProfile.Stretch(20.0, 30.0, 3, null)))
        assertEquals(2, p.at(5.0)!!.count)
        assertNull(p.at(15.0))
        assertEquals(3, p.at(20.0)!!.count)
        assertNull(p.at(30.0))
    }

    @Test fun aLaneForAnEarlierExitIsNeverToBeUsed() {
        val s = listOf("straight"); val r = listOf("slight right")
        val two = listOf(lane("none"), lane("none"), lane("none"), lane("slight right", valid = true), lane("slight right", valid = true))
        // Five lanes with an exit lane, four after that exit, then our own two exit lanes.
        val p = LaneProfile(listOf(
            LaneProfile.Stretch(0.0, 1200.0, 5, listOf(s, s, s, listOf("straight", "slight right"), r)),
            LaneProfile.Stretch(1200.0, 1600.0, 4, listOf(s, s, s, s)),
            LaneProfile.Stretch(1600.0, 2000.0, 5, listOf(s, s, s, r, r)),
        ))
        val a = LaneAhead.advise(listOf(step(ManeuverType.RAMP_RIGHT, two)), 0, 1000.0, p, carM = 1000.0, dials = dials)!!
        assertEquals(listOf(AWAY, AWAY, OK, USE, AWAY), a.now.states)
        assertEquals(3, a.arrow)
        // Our own exit lane, begun as one and widened to two, does lead there.
        val own = LaneProfile(listOf(
            LaneProfile.Stretch(0.0, 1800.0, 4, listOf(s, s, s, r)),
            LaneProfile.Stretch(1800.0, 2000.0, 5, listOf(s, s, s, r, r)),
        ))
        val b = LaneAhead.advise(listOf(step(ManeuverType.RAMP_RIGHT, two)), 0, 300.0, own, carM = 1700.0, dials = dials)!!
        assertEquals(listOf(AWAY, AWAY, AWAY, USE), b.now.states)
    }

    @Test fun theCameraStandsBackFarOffAndComesCloserAtTheJunction() {
        val d = LaneAhead.Dials(bandZoom = 0.5, bandZoomM = 300.0, bandOut = 0.45, bandOutM = 640.0)
        assertEquals(-0.45, LaneAhead.zoomStep(1800.0, d), 1e-9)
        assertEquals(-0.45, LaneAhead.zoomStep(640.0, d), 1e-9)
        assertEquals(0.025, LaneAhead.zoomStep(470.0, d), 1e-9)
        assertEquals(0.5, LaneAhead.zoomStep(300.0, d), 1e-9)
        assertEquals(0.5, LaneAhead.zoomStep(20.0, d), 1e-9)
        // Dials the wrong way around step over at one distance, with no division by zero.
        assertEquals(0.5, LaneAhead.zoomStep(300.0, d.copy(bandOutM = 300.0)), 1e-9)
    }

    // A street junction: two lanes go on, to a fork the route takes on the left, and two turn right.
    private val onAndRight = listOf(lane("straight", valid = true), lane("straight", valid = true), lane("right"), lane("right"))

    @Test fun turnLanesAreTheOnesAJunctionAddsWhicheverWayTheRouteGoes() {
        val a = advise(listOf(step(ManeuverType.KEEP_LEFT, onAndRight)), 250.0, road(2))!!
        assertEquals(listOf(USE, USE), a.now.states)
        assertEquals(0..1, a.band)
        // Turn lanes on both sides, one each: the road's two lanes are the ones between them.
        val both = listOf(lane("left"), lane("straight", valid = true), lane("straight", valid = true), lane("right"))
        assertEquals(0..1, advise(listOf(step(ManeuverType.KEEP_LEFT, both)), 250.0, road(2))!!.band)
    }

    @Test fun turnLanesOfACrossingOnTheWayAreNotForTheFork() {
        fun t(s: String) = LaneProfiles.turns(s)
        val p = LaneProfile(listOf(
            LaneProfile.Stretch(0.0, 1100.0, 4, t("left|through|through|right")),
            LaneProfile.Stretch(1100.0, 1200.0, 2, null),
            LaneProfile.Stretch(1200.0, 1300.0, 4, t("through|through|right|right")),
        ))
        val a = advise(listOf(step(ManeuverType.KEEP_LEFT, onAndRight)), 290.0, p)!!
        assertEquals(listOf(AWAY, USE, USE, AWAY), a.now.states)
    }

    @Test fun aForkInAStreetIsACityJunction() {
        val s = listOf(step(ManeuverType.KEEP_LEFT, onAndRight))
        fun p(road: LaneProfile.Road?) = LaneProfile(road(2).stretches, roads = listOfNotNull(road?.let { LaneProfile.RoadStretch(0.0, 9000.0, it) }))
        assertNull(advise(s, 1200.0, p(LaneProfile.Road.OTHER)))
        assertTrue(advise(s, 290.0, p(LaneProfile.Road.OTHER)) != null)
        assertTrue(advise(s, 1200.0, p(LaneProfile.Road.MOTORWAY)) != null)
        // Not known: the kind of step decides.
        assertTrue(advise(s, 1200.0, p(null)) != null)
    }

    @Test fun theEndOfARampIsNoMotorwayForTheCamera() {
        val p = LaneProfile(listOf(LaneProfile.Stretch(0.0, 5_000.0, 3, null)), roads = listOf(
            LaneProfile.RoadStretch(0.0, 3_000.0, LaneProfile.Road.MOTORWAY), LaneProfile.RoadStretch(3_000.0, 5_000.0, LaneProfile.Road.OTHER),
        ))
        assertTrue(p.onMotorway(1_000.0))
        assertTrue("its light is near", !p.onMotorway(2_850.0))
        assertTrue(!p.onMotorway(3_500.0))
        assertTrue("not known", !LaneProfile(emptyList()).onMotorway(1_000.0))
    }

    @Test fun aRoadsKindComesFromItsClassAndItsLimit() {
        assertEquals(LaneProfile.Road.MOTORWAY, LaneProfiles.road("motorway_link", null))
        assertEquals(LaneProfile.Road.MOTORWAY, LaneProfiles.road("trunk", 100.0))
        assertEquals(LaneProfile.Road.FAST, LaneProfiles.road("primary", 80.0))
        assertEquals(LaneProfile.Road.OTHER, LaneProfiles.road("trunk", 50.0))
        assertEquals(LaneProfile.Road.OTHER, LaneProfiles.road("primary", null))
    }

    @Test fun aStreetOverATunnelIsNeverTheRouteHoweverNearItLies() {
        // Ten samples. Road 0 is the tunnel's, 5 m off the line as it is drawn; road 1 is the street
        // above, on the line from the third to the eighth, and connects to nothing.
        val off = (0 until 10).map { if (it in 2..7) listOf(5.0, 0.5) else listOf(5.0) }
        assertEquals(List(10) { 0 }, LaneProfiles.match(off) { _, a, b -> a == b })
        // A street that does connect is taken where it is the nearer one.
        assertEquals(listOf(0, 0, 1, 1, 1, 1, 1, 1, 0, 0), LaneProfiles.match(off) { _, _, _ -> true })
    }

    @Test fun aGapInTheMapDoesNotStopTheMatch() {
        val off = listOf(listOf(1.0), emptyList(), listOf(8.0, 1.0))
        assertEquals(listOf(0, -1, 1), LaneProfiles.match(off) { _, a, b -> a == b })
        assertEquals(emptyList<Int>(), LaneProfiles.match(emptyList()) { _, _, _ -> true })
    }

    @Test fun aRoadsLimitComesWithItsStretch() {
        val smp = (0 until 4).map { LaneProfiles.Sample(it * 30.0, at, 0.0) }
        fun r(kmh: Double?) = LaneProfiles.Read(2, null, road = LaneProfile.Road.MOTORWAY, kmh = kmh)
        val p = LaneProfiles.build(smp, listOf(r(100.0), r(100.0), r(80.0), r(null)))!!
        assertEquals(100.0, p.roadAt(30.0)!!.kmh!!, 0.1)
        assertEquals(80.0, p.roadAt(60.0)!!.kmh!!, 0.1)
        assertNull(p.roadAt(90.0)!!.kmh)
        assertNull(p.roadAt(5000.0))
    }
}
