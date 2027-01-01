package app.vela.core.model

import app.vela.core.model.CarProfile.Fuel
import app.vela.core.model.CarProfile.Kind
import app.vela.core.model.CarProfile.Plug
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CarProfileTest {
    @Test
    fun aUserWhoNeverSaidKeepsGasStationsAndNoFilter() {
        val c = CarProfile()
        assertTrue(c.fillsUp)
        assertFalse(c.charges)
        assertNull(c.wantedFuel)
    }

    @Test
    fun aHybridShowsNoChargersUntilAsked() {
        val c = CarProfile(Kind.HYBRID, Fuel.E10)
        assertTrue(c.fillsUp)
        assertFalse(c.charges)
        assertTrue(c.copy(hybridCharges = true).charges)
    }

    @Test
    fun anElectricCarAndNoCarDropTheFuelPickedBefore() {
        val electric = CarProfile(Kind.ELECTRIC, Fuel.DIESEL)
        assertFalse(electric.fillsUp)
        assertTrue(electric.charges)
        assertNull(electric.wantedFuel)
        val none = CarProfile(Kind.NONE, Fuel.DIESEL)
        assertFalse(none.fillsUp)
        assertFalse(none.charges)
    }

    @Test
    fun everyFieldSurvivesSaving() {
        for (c in listOf(
            CarProfile(),
            CarProfile(Kind.FUEL, Fuel.LPG),
            CarProfile(Kind.ELECTRIC, null, setOf(Plug.TESLA, Plug.CHADEMO), allChargers = true),
            CarProfile(Kind.HYBRID, Fuel.E5, emptySet(), hybridCharges = true),
        )) assertEquals(c, CarProfile.decode(c.encode()))
    }

    @Test
    fun anUnknownOrBrokenLineCountsAsNotSaid() {
        assertEquals(CarProfile(), CarProfile.decode(null))
        assertEquals(CarProfile(), CarProfile.decode("x"))
        assertEquals(CarProfile(plugs = setOf(Plug.CCS)), CarProfile.decode("STEAM;COAL;CCS,NEMA;0;0"))
    }
}
