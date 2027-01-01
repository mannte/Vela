package app.vela.core.nav

import app.vela.core.model.CarProfile
import app.vela.core.model.CarProfile.Fuel
import app.vela.core.model.CarProfile.Kind
import app.vela.core.model.CarProfile.Plug
import app.vela.core.model.LatLng
import app.vela.core.model.Place
import app.vela.core.model.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which gas stations, chargers and rest stops a car has a use for ([RoadStops]). */
class RoadStopsTest {
    private val here = LatLng(38.5449, -121.7405)
    private fun stop(vararg tags: Pair<String, String>) = RoadStops.of("osm:node/1", here, mapOf(*tags))
    private val fuel = "amenity" to "fuel"
    private val charger = "amenity" to "charging_station"
    private val electric = CarProfile(Kind.ELECTRIC)

    @Test fun aStationThatListsOtherFuelsLacksMineAndOneWithNoListStays() {
        val listed = stop(fuel, "fuel:octane_95" to "yes", "fuel:diesel" to "yes", "fuel:lpg" to "no")!!
        assertFalse(RoadStops.lacks(listed, Fuel.E10))
        assertFalse(RoadStops.lacks(listed, Fuel.DIESEL))
        assertTrue(RoadStops.lacks(listed, Fuel.LPG))
        assertTrue(RoadStops.lacks(listed, Fuel.E5))
        assertFalse(RoadStops.lacks(stop(fuel, "name" to "Corner Gas")!!, Fuel.LPG))
    }

    @Test fun aPackStationTakesTheListOfTheNearestMappedOneOnly() {
        val mapped = listOf(stop(fuel, "fuel:cng" to "yes")!!)
        assertTrue(RoadStops.lacks(LatLng(here.lat + 0.0005, here.lng), mapped, Fuel.DIESEL))
        assertFalse("400 m off is another station", RoadStops.lacks(LatLng(here.lat + 0.0036, here.lng), mapped, Fuel.DIESEL))
    }

    @Test fun aFastChargerNeedsMyPlugAndTheOutputOnThatPlug() {
        val fast = stop(charger, "socket:type2_combo" to "4", "socket:type2_combo:output" to "300 kW", "socket:type2" to "1", "socket:type2:output" to "22 kW")!!
        assertTrue(RoadStops.suits(fast, electric))
        assertEquals(300.0, RoadStops.outputFor(fast, electric)!!, 0.0)
        assertFalse("its type 2 is slow", RoadStops.suits(fast, electric.copy(plugs = setOf(Plug.TYPE2))))
        assertFalse(RoadStops.suits(fast, electric.copy(plugs = setOf(Plug.CHADEMO))))
        val post = stop(charger, "socket:type2" to "2", "socket:type2:output" to "11 kW")!!
        assertFalse(RoadStops.suits(post, electric))
        assertTrue(RoadStops.suits(post, electric.copy(allChargers = true)))
    }

    @Test fun aChargerWithNoOutputIsFastOnlyOnADirectCurrentPlug() {
        assertTrue(RoadStops.suits(stop(charger, "socket:type2_combo" to "2")!!, electric))
        assertFalse(RoadStops.suits(stop(charger, "socket:type2" to "2")!!, electric))
        val bare = stop(charger)!!
        assertFalse(RoadStops.suits(bare, electric))
        assertTrue(RoadStops.suits(bare, electric.copy(allChargers = true)))
    }

    @Test fun aSlowPlugsOutputIsNotGivenForTheFastOneBesideIt() {
        val s = stop(charger, "socket:type2_combo" to "1", "socket:type2" to "2", "socket:type2:output" to "22 kW")!!
        assertTrue(RoadStops.suits(s, electric))
        assertNull(RoadStops.outputFor(s, electric))
        assertEquals(50.0, RoadStops.strength(s, electric), 0.0)
        assertEquals(22.0, RoadStops.outputFor(s, electric.copy(plugs = setOf(Plug.TYPE2)))!!, 0.0)
    }

    @Test fun privateAndBikeChargersAreNoStops() {
        assertNull(stop(charger, "access" to "private", "socket:type2_combo" to "1"))
        assertNull(stop(charger, "motorcar" to "no"))
        assertNull(stop(charger, "bicycle" to "yes", "socket:schuko" to "4"))
        assertNull(stop("amenity" to "parking"))
    }

    @Test fun outputsAreReadAsPeopleWriteThem() {
        assertEquals(50.0, RoadStops.kilowatts("50 kW")!!, 0.0)
        assertEquals(22.0, RoadStops.kilowatts("11;22 kW")!!, 0.0)
        assertEquals(150.0, RoadStops.kilowatts("150000 W")!!, 0.0)
        assertEquals(43.5, RoadStops.kilowatts("43,5kW")!!, 0.0)
        assertEquals(22.0, RoadStops.kilowatts("400 V 32 A 22 kW")!!, 0.0)
        assertNull(RoadStops.kilowatts("fast"))
    }

    @Test fun aRestAreaKeepsItsOwnNameAndNotTheRoadAuthoritys() {
        assertEquals("Oak Grove", stop("highway" to "rest_area", "name" to "Oak Grove")!!.name)
        assertNull(stop("highway" to "rest_area", "operator" to "State Roads")!!.name)
    }

    @Test fun aStreetFullOfPostsIsThinnedToTheStrongestPerStretch() {
        val near = (0 until 40).map { RouteBarStops.Near(Place("p$it", "p$it", here), it * 100.0, true) }
        assertEquals(16, RoadStops.thin(near, { it.drop(1).toDouble() }, max = 30).size)
        val kept = RoadStops.thin(near, { it.drop(1).toDouble() }, max = 8)
        assertEquals("the strongest of every stretch comes before a second one", (4..39 step 5).map { "p$it" }, kept.map { it.place.id })
        assertEquals(kept.map { it.atM }.sorted(), kept.map { it.atM })
    }

    @Test fun aRestStopGivesWayToAGasStationBesideIt() {
        val route = Route(polyline = listOf(here, LatLng(here.lat, here.lng + 0.2)), distanceMeters = 17_000.0, durationSeconds = 600.0, durationInTrafficSeconds = null, legs = emptyList())
        val m = RouteBar.build(
            route, 0.0,
            stops = listOf(
                RouteBar.Stop("rest", 1_000.0, 5, RouteBar.StopKind.REST), RouteBar.Stop("gas", 1_200.0, 60),
                RouteBar.Stop("alone", 3_000.0, 20, RouteBar.StopKind.REST),
            ),
        )
        assertEquals(listOf("gas" to RouteBar.StopKind.FUEL, "alone" to RouteBar.StopKind.REST), m.stops.map { it.id to it.kind })
    }

    @Test fun whatTheUserSwitchedOffStaysOffTheBar() {
        val route = Route(polyline = listOf(here, LatLng(here.lat, here.lng + 0.2)), distanceMeters = 17_000.0, durationSeconds = 600.0, durationInTrafficSeconds = null, legs = emptyList())
        val marks = listOf(RouteBar.Mark.SIGNAL to 500.0, RouteBar.Mark.CAMERA to 1_500.0, RouteBar.Mark.SPEED_HUMP to 2_500.0)
        fun kinds(show: RouteBar.Show) = RouteBar.build(RouteBar.Source(route, marks, show = show), 0.0).pins.map { it.kind }
        assertEquals(marks.map { it.first }, kinds(RouteBar.Show()))
        assertEquals(listOf(RouteBar.Mark.CAMERA), kinds(RouteBar.Show(lights = false, humps = false)))
    }
}
