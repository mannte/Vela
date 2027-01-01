package app.vela.core.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PlaceLinesTest {
    @Test fun theStreetIsSaidOnce() {
        assertEquals("Davis, CA 95616", PlaceLines.addressUnder("12 Elm St", "12 Elm St, Davis, CA 95616"))
        assertEquals("12 Elm Street, Davis", PlaceLines.addressUnder("12 Elm St", "12 Elm Street, Davis"))
        assertEquals("12 Elm St, Davis", PlaceLines.addressUnder("Corner Bakery", "12 Elm St, Davis"))
        assertEquals("12 Elm St, Davis", PlaceLines.addressUnder("", " 12 Elm St, Davis "))
    }

    @Test fun nothingToAdd() {
        assertNull(PlaceLines.addressUnder("12 Elm St, Davis", "12 elm st, davis"))
        assertNull(PlaceLines.addressUnder("12 Elm St", "12 Elm St,"))
        assertNull(PlaceLines.addressUnder("Home", ""))
        assertNull(PlaceLines.addressUnder(null, null))
    }
}
