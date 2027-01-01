package app.vela.core.nav

import app.vela.core.model.Route

/** A faster route for the map: it saves [savingSeconds] and leaves the route driven [partAtM]
 *  meters along it. */
data class FasterAlternative(val route: Route, val savingSeconds: Double, val partAtM: Double)
