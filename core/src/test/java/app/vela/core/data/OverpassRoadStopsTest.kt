package app.vela.core.data

import app.vela.core.model.LatLng
import app.vela.core.nav.RoadStop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverpassRoadStopsTest {
    private val line = (0..100).map { LatLng(38.5449, -121.7405 + it * 0.001) }

    @Test fun onlyWhatIsWantedIsAskedFor() {
        val q = OverpassRoadStops.query(line, setOf(RoadStop.Kind.CHARGER), 1000)
        assertTrue(q.contains("charging_station") && q.contains("around:1000,38.54490,-121.74050"))
        assertFalse(q.contains("rest_area") || q.contains("\"fuel\""))
        assertEquals("the line is cut to what a URL carries", 60, Regex("38\\.54490").findAll(q).count())
    }

    @Test fun pointsAndAreasAreBothRead() {
        val body = """{"elements":[
            {"type":"node","id":7,"lat":38.5,"lon":-121.7,"tags":{"amenity":"charging_station","socket:chademo":"1"}},
            {"type":"way","id":8,"center":{"lat":38.6,"lon":-121.8},"nodes":[1,2],"tags":{"highway":"rest_area"}},
            {"type":"way","id":9,"tags":{"highway":"rest_area"}}]}"""
        val got = OverpassRoadStops.parse(body.byteInputStream())
        assertEquals(listOf("osm:node/7", "osm:way/8"), got.map { it.id })
        assertEquals(LatLng(38.6, -121.8), got[1].loc)
    }

    @Test(expected = IllegalStateException::class) fun anAnswerThatRanOutOfTimeIsAFailure() {
        OverpassRoadStops.parse("""{"elements":[],"remark":"runtime error: Query timed out"}""".byteInputStream())
    }
}
