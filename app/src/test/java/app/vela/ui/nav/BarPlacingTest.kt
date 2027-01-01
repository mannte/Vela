package app.vela.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Test

class BarPlacingTest {
    @Test fun aStopStepsUpPastABadgeInItsWay() {
        assertEquals(300f, BarPlacing.stopY(300f, listOf(400f), 28f))
        assertEquals(282f, BarPlacing.stopY(300f, listOf(310f), 28f))
        // Past two in a row it would stand too far on: it keeps its own place.
        assertEquals(300f, BarPlacing.stopY(300f, listOf(310f, 280f, 250f), 28f))
    }

    @Test fun aJamsMinutesStandBesideItOrJustPastTheBadge() {
        assertEquals(200f, BarPlacing.delayY(200f, 8f, listOf(300f to 13f)))
        assertEquals(184f, BarPlacing.delayY(200f, 8f, listOf(205f to 13f)))
    }
}
