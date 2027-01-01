package app.vela.core.nav

import app.vela.core.model.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LaneProfilesTest {
    // A straight line north out of Davis, about 1 km.
    private val line = listOf(LatLng(38.55, -121.74), LatLng(38.559, -121.74))

    @Test fun samplesEveryStepWithTheHeading() {
        val s = LaneProfiles.samples(line)
        assertEquals(15.0, s.first().m, 1e-6)
        assertEquals(30.0, s[1].m - s[0].m, 1e-6)
        assertEquals(0.0, s.first().bearingDeg, 0.5)
        assertEquals(33, s.size) // 1000.8 m of line
    }

    @Test fun turnLanesInTheRoutersWords() {
        assertEquals(
            listOf(listOf("straight"), listOf("straight", "slight right"), listOf("none"), listOf("uturn")),
            LaneProfiles.turns("through|through;slight_right||reverse"),
        )
    }

    @Test fun runsJoinAndGapsSplit() {
        val s = LaneProfiles.samples(line).take(6)
        val r = listOf(
            LaneProfiles.Read(3, null), LaneProfiles.Read(3, null), null,
            LaneProfiles.Read(0, "through|through|through|slight_right"), LaneProfiles.Read(4, "through|through|through|slight_right"),
            LaneProfiles.Read(0, null),
        )
        val p = LaneProfiles.build(s, r)!!
        assertEquals(2, p.stretches.size)
        assertEquals(3, p.stretches[0].count)
        assertEquals(0.0, p.stretches[0].fromM, 1e-6)
        assertEquals(60.0, p.stretches[0].toM, 1e-6)
        assertEquals(4, p.stretches[1].count)
        assertEquals(listOf("slight right"), p.stretches[1].turns!![3])
        assertNull(p.at(75.0))
        assertEquals(4, p.at(100.0)!!.count)
    }

    @Test fun aCountThatDisagreesWithTheMarkingsKeepsTheCount() {
        val s = LaneProfiles.samples(line).take(1)
        val p = LaneProfiles.build(s, listOf(LaneProfiles.Read(3, "through|right")))!!
        assertEquals(3, p.stretches[0].count)
        assertNull(p.stretches[0].turns)
    }

    @Test fun nothingReadIsNoProfile() {
        assertNull(LaneProfiles.build(LaneProfiles.samples(line), emptyList()))
    }

    @Test fun aMissedLookupIsBridgedAndAnUntaggedRoadIsNot() {
        val line = listOf(app.vela.core.model.LatLng(38.55, -121.74), app.vela.core.model.LatLng(38.56, -121.74))
        val smp = LaneProfiles.samples(line).take(6)
        val three = LaneProfiles.Read(3, null)
        assertEquals(1, LaneProfiles.build(smp, listOf(three, null, null, three, three, three))!!.stretches.size)
        assertEquals(2, LaneProfiles.build(smp, listOf(three, null, null, null, three, three))!!.stretches.size)
        assertEquals(2, LaneProfiles.build(smp, listOf(three, LaneProfiles.Read(0, null), three, three, three, three))!!.stretches.size)
        // Not bridged between two different roads.
        val two = LaneProfiles.build(smp, listOf(three, null, LaneProfiles.Read(2, null), three, three, three))!!.stretches
        assertEquals(listOf(3, 2, 3), two.map { it.count })
        assertEquals(30.0, two[0].toM, 1e-6)
    }

    @Test fun aTwoWayRoadHasTheLanesMappedForItsWay() {
        val road = mapOf("lanes" to "4", "lanes:forward" to "3", "lanes:backward" to "1", "turn:lanes:forward" to "through|through|right")
        assertEquals(3 to "through|through|right", LaneProfiles.laneTags(twoWay = true, back = false) { road[it] })
        assertEquals(1 to null, LaneProfiles.laneTags(twoWay = true, back = true) { road[it] })
        // Four lanes for both ways together: how many are the car's is not known.
        assertEquals(0 to null, LaneProfiles.laneTags(twoWay = true, back = false) { mapOf("lanes" to "4")[it] })
        assertEquals(4 to "left|through|through|right", LaneProfiles.laneTags(twoWay = false, back = false) { mapOf("lanes" to "4", "turn:lanes" to "left|through|through|right")[it] })
    }

    @Test fun theDrivingSideComesFromTheRegion() {
        for (id in listOf("great-britain", "great-britain-scotland", "japan-kanto", "india", "malta")) org.junit.Assert.assertTrue(id, LaneProfiles.leftSide(id))
        for (id in listOf("netherlands", "netherlands-utrecht", "indiana", "france", "american-oceania")) org.junit.Assert.assertFalse(id, LaneProfiles.leftSide(id))
    }

    @Test fun theRoadNearestTheLineIsTheRoutesOwn() {
        // A straight route with a point only every kilometer, and a ramp off to the right at 1,000 m.
        val line = listOf(LatLng(38.55, -121.74), LatLng(38.57, -121.74))
        val cum = RouteProjection.cumulative(line)
        val node = RouteProjection.pointAt(line, cum, 1000.0)
        fun way(east: Double, north: Double, lanes: Int) = LaneProfiles.Way(lanes, listOf(node, LatLng(node.lat + north, node.lng + east)))
        val out = LaneProfiles.sideRoads(listOf(way(0.0005, 0.002, 1), way(0.0, 0.002, 3)), line, cum, 1000.0, 0.0, joins = false).single()
        assertEquals(1, out.lanes); assertEquals(true, out.right); assertEquals(false, out.joins)
        // One that joins from the left comes from behind.
        val joined = LaneProfiles.sideRoads(listOf(way(0.0, -0.002, 3), way(-0.0005, -0.002, 1)), line, cum, 1000.0, 0.0, joins = true).single()
        assertEquals(false, joined.right); assertEquals(true, joined.joins)
        // A sharp turn is no side road, and a road alone has none.
        assertEquals(0, LaneProfiles.sideRoads(listOf(way(0.0, 0.002, 3), way(0.002, 0.0002, 1)), line, cum, 1000.0, 0.0, joins = false).size)
        assertEquals(0, LaneProfiles.sideRoads(listOf(way(0.0, 0.002, 3)), line, cum, 1000.0, 0.0, joins = false).size)
    }
}
