package app.vela.core.nav

import app.vela.core.model.LatLng
import app.vela.core.model.Place
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which fuel stations get on the route bar ([RouteBarStops]). */
class RouteBarStopsTest {
    // A straight run of about 25 km east from the Davis fixture, a vertex about every kilometer.
    private val poly = (0..25).map { LatLng(38.5449, -121.7405 + it * 0.0115) }
    private val cum = RouteProjection.cumulative(poly)

    /** A station [alongM] on, [northM] north of the line. */
    private fun station(id: String, alongM: Double, northM: Double): Place {
        val p = RouteProjection.pointAt(poly, cum, alongM)
        return Place(id = id, name = id, location = LatLng(p.lat + northM / 111_320.0, p.lng))
    }

    @Test fun `the stretches cover the road asked for and stop at the end`() {
        assertEquals(0..0, RouteBarStops.chunks(0.0, 5_000.0, 25_000.0))
        assertEquals(0..1, RouteBarStops.chunks(8_000.0, 13_000.0, 25_000.0))
        assertEquals(2..2, RouteBarStops.chunks(21_000.0, 90_000.0, 25_000.0))
        assertTrue("no road left", RouteBarStops.chunks(25_000.0, 30_000.0, 25_000.0).isEmpty())
        assertEquals("a trip of exactly one stretch has one", 0..0, RouteBarStops.chunks(0.0, 10_000.0, 10_000.0))
    }

    @Test fun `a station counts in its own stretch and near the line only`() {
        val all = listOf(station("later", 9_000.0, 40.0), station("first", 2_000.0, 300.0), station("next stretch", 12_000.0, 40.0), station("town", 4_000.0, 1_500.0))
        val near = RouteBarStops.near(all, poly, cum, chunk = 0)
        assertEquals(listOf("first", "later"), near.map { it.place.id })
        assertEquals(listOf(false, true), near.map { it.beside })
        assertEquals(2_000.0, near[0].atM, 30.0)
    }

    @Test fun `a station on the far carriageway is dropped for what it costs`() {
        val near = RouteBarStops.near(listOf(station("this side", 2_000.0, -40.0), station("far side", 2_100.0, 40.0)), poly, cum, 0)
        val priced = near.map { it.place.copy(detourSeconds = if (it.place.id == "far side") 780 else 45) }
        val kept = RouteBarStops.keep(near, priced)
        assertEquals(listOf("this side"), kept.map { it.first.id })
        assertEquals(45, kept[0].second.detourS)
        assertEquals("a wider limit lets it in", 2, RouteBarStops.keep(near, priced, maxDetourMin = 15.0).size)
    }

    @Test fun `with no answer from the router only stations beside the road show`() {
        val near = RouteBarStops.near(listOf(station("beside", 2_000.0, 40.0), station("off", 3_000.0, 400.0)), poly, cum, 0)
        val kept = RouteBarStops.keep(near, priced = null)
        assertEquals(listOf("beside"), kept.map { it.first.id })
        assertEquals(null, kept[0].second.detourS)
        assertTrue("one the router could not reach does not", RouteBarStops.keep(near, near.map { it.place }).isEmpty())
    }
}
