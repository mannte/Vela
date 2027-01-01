package app.vela.ui.nav

/**
 * Where things stand beside the track of the road ahead bar, in pixels down from its top: the same
 * on the phone ([RouteBarStrip]) and the car (`CarRouteBar`).
 */
internal object BarPlacing {
    /** A place to stop meant for [y] steps up past a badge it would cover ([badges], the lowest
     *  first; they cover each other closer than [clear]). Where badges stand in a row it keeps its
     *  own place: past them all it would read as much farther on. */
    fun stopY(y: Float, badges: List<Float>, clear: Float): Float {
        var at = y
        for (b in badges) if (kotlin.math.abs(at - b) < clear) at = b - clear
        return if (y - at > 2 * clear) y else at
    }

    /** A jam's minutes, [half] tall each way, beside the jam at [y], or just past what is in the
     *  way ([taken]: each badge's place and half height, the lowest first). */
    fun delayY(y: Float, half: Float, taken: List<Pair<Float, Float>>): Float {
        var at = y
        for ((b, r) in taken) if (kotlin.math.abs(at - b) < r + half) at = b - r - half
        return at
    }
}
