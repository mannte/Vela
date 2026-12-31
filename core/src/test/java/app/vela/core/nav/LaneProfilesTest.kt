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
}
