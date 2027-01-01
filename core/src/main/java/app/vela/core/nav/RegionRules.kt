package app.vela.core.nav

/**
 * The rules that follow the phone's region (its `Locale` country, read from the system's own
 * locale): the default units and the look of the speed-limit sign. The speed-limit
 * sign follows the place the car is in first ([rectangleAt]); for the rest the region stands in for
 * where the phone is driven (SPEC 4.7, the speed box).
 */
object RegionRules {
    /** Regions whose roads are signed in miles: "Use miles" is on by default there. */
    val MILES: Set<String> = setOf("US", "GB", "LR", "MM")

    /** Regions whose speed-limit sign is the white rectangle with "SPEED LIMIT" over the number:
     *  the US and its territories. The UK signs miles in a red ring, as the rest of the world
     *  signs kilometers. */
    val SPEED_LIMIT_RECTANGLE: Set<String> = setOf("US", "PR", "GU", "VI", "AS", "MP", "UM")

    fun milesByDefault(region: String?): Boolean = region?.uppercase() in MILES

    /** The phone's region, mirrored from the app's `Units.region` at launch. */
    @Volatile var phone: String? = null

    /**
     * Whether distances and guidance follow the UK: the phone's region is the UK and the switch
     * `ukEnglish` is on. A short distance in miles is in yards (spoken, on the turn card and in
     * the car), the quarter is "a quarter of a mile", and a numbered exit is said as its junction
     * ("At junction 9, take the exit"), as the UK signs them and as Google's UK steps say it
     * (SPEC 4.6, Guidance).
     */
    fun ukEnglish(): Boolean =
        phone?.uppercase() == "GB" && app.vela.core.config.CalibrationStore.latest.tune("ukEnglish", 1.0) >= 0.5

    /** Where the car is, from its latest fix; null before the first one. */
    @Volatile var here: app.vela.core.model.LatLng? = null

    /**
     * Whether the speed box draws the limit as the American rectangle, else the red ring. The
     * country the car is in decides ([rectangleAt], switch `speedSignByPlace`), so an American
     * phone in Europe shows the European sign. Near a border, and before the first fix, the phone's
     * region does ([SPEED_LIMIT_RECTANGLE]). With no region, or with the switch `speedSignByRegion`
     * off, the units decide: the rectangle with miles.
     */
    fun rectangleSpeedSign(region: String?, imperial: Boolean, at: app.vela.core.model.LatLng? = here): Boolean {
        if (at != null && app.vela.core.config.CalibrationStore.latest.tune("speedSignByPlace", 1.0) >= 0.5) rectangleAt(at)?.let { return it }
        val r = region?.uppercase()?.takeIf { it.length == 2 }
        if (r == null || app.vela.core.config.CalibrationStore.latest.tune("speedSignByRegion", 1.0) < 0.5) return imperial
        return r in SPEED_LIMIT_RECTANGLE
    }

    /** A box of latitudes and longitudes. */
    private class Area(val south: Double, val north: Double, val west: Double, val east: Double) {
        operator fun contains(p: app.vela.core.model.LatLng) = p.lat in south..north && p.lng in west..east
    }

    /** Boxes that lie wholly inside the US and its territories. */
    private val RECTANGLE_INSIDE = listOf(
        Area(33.0, 48.8, -123.0, -95.3), // the west and the plains
        Area(33.0, 47.8, -95.3, -89.6), // to Lake Superior
        Area(33.0, 45.5, -89.6, -83.3), // the Great Lakes
        Area(30.0, 41.6, -83.3, -69.0), // the east coast
        Area(41.6, 44.3, -76.0, -67.5), // New England
        Area(32.0, 33.0, -106.3, -83.3), Area(30.0, 32.0, -102.0, -83.3), Area(27.0, 30.0, -98.5, -80.0), // the south
        Area(55.5, 71.6, -168.0, -141.2), // Alaska
        Area(18.8, 22.4, -160.5, -154.7), // Hawaii
        Area(17.6, 18.6, -67.5, -65.2), // Puerto Rico
        Area(13.1, 20.6, 144.5, 146.2), // Guam and the Marianas
    )

    /** Boxes that hold all of the US and its territories, and parts of its neighbors. */
    private val RECTANGLE_AROUND = RECTANGLE_INSIDE + listOf(
        Area(24.3, 49.5, -125.0, -66.8),
        Area(51.0, 71.6, -180.0, -129.9), Area(51.0, 54.0, 172.0, 180.0),
        Area(17.5, 18.8, -68.0, -64.4),
        Area(-14.7, -11.0, -171.2, -168.1),
    )

    /** Whether the roads at [p] have the American speed-limit sign: true well inside the US, false
     *  well outside it, null near its borders, where boxes this coarse cannot tell. */
    fun rectangleAt(p: app.vela.core.model.LatLng): Boolean? = when {
        RECTANGLE_INSIDE.any { p in it } -> true
        RECTANGLE_AROUND.none { p in it } -> false
        else -> null
    }

    /**
     * Whether the roads at [p] are signed in miles: true well inside the US and in the UK, false well
     * outside both. Near a US border, in Puerto Rico (speeds in miles, distances in kilometers) and
     * around Liberia and Myanmar the boxes cannot tell: there a [region] of that part of the world
     * says it ([MILES]), and any other gives null. Null with the switch `unitsByPlace` off.
     */
    fun milesAt(p: app.vela.core.model.LatLng, region: String? = phone): Boolean? = when {
        app.vela.core.config.CalibrationStore.latest.tune("unitsByPlace", 1.0) < 0.5 -> null
        app.vela.core.data.FuelGb.inUk(p) -> true
        else -> (if (MILES_UNSURE.any { p in it }) null else rectangleAt(p)) ?: region?.uppercase()?.takeIf { it in BORDER_REGIONS }?.let(::milesByDefault)
    }

    /** Boxes around Liberia, Myanmar and Puerto Rico. */
    private val MILES_UNSURE = listOf(Area(4.2, 8.7, -11.6, -7.3), Area(9.5, 28.6, 92.1, 101.3), Area(17.5, 18.8, -68.0, -65.2))
    private val BORDER_REGIONS = setOf("US", "CA", "MX", "PR", "LR", "MM")
}
