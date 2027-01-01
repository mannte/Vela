package app.vela.ui

import android.content.Context
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import app.vela.core.nav.RouteBar

/**
 * The road-ahead bar while navigating: [on] on the phone (pref `route_bar`, off by default),
 * [carOn] on the car screen (pref `car_route_bar_on`, off by default), each on its own. The rest
 * counts for both: [hideEmpty] hides it while nothing is ahead (pref `route_bar_hide_empty`, off
 * by default, issue #1058), and the other switches pick what it shows (SPEC 10.2).
 */
object RouteBarPref {
    val on = mutableStateOf(false)
    val carOn = mutableStateOf(false)
    val hideEmpty = mutableStateOf(false)

    /** Gas stations or chargers, whichever the car needs ([MyCar]). */
    val stops = mutableStateOf(true)

    /** Leaves out gas stations known not to sell the car's fuel. */
    val onlyMyFuel = mutableStateOf(true)

    /** Rest stops, also those with no gas station. */
    val restStops = mutableStateOf(true)
    val jams = mutableStateOf(true)
    val cameras = mutableStateOf(true)
    val limitDrops = mutableStateOf(true)
    val lights = mutableStateOf(false)
    val crossings = mutableStateOf(true)
    val humps = mutableStateOf(false)

    private val keys: List<Triple<MutableState<Boolean>, String, Boolean>> = listOf(
        Triple(on, "route_bar", false),
        Triple(carOn, "car_route_bar_on", false),
        Triple(hideEmpty, "route_bar_hide_empty", false),
        Triple(stops, "route_bar_stops", true),
        Triple(onlyMyFuel, "route_bar_my_fuel", true),
        Triple(restStops, "route_bar_rest", true),
        Triple(jams, "route_bar_jams", true),
        Triple(cameras, "route_bar_cameras", true),
        Triple(limitDrops, "route_bar_limits", true),
        Triple(lights, "route_bar_lights", false),
        Triple(crossings, "route_bar_crossings", true),
        Triple(humps, "route_bar_humps", false),
    )

    fun init(context: Context) {
        val p = prefs(context)
        for ((state, key, default) in keys) state.value = p.getBoolean(key, default)
    }

    /** Writes one of the switches above. */
    fun put(context: Context, which: MutableState<Boolean>, value: Boolean) {
        which.value = value
        prefs(context).edit().putBoolean(keys.first { it.first === which }.second, value).apply()
    }

    fun set(context: Context, value: Boolean) = put(context, on, value)
    fun setCar(context: Context, value: Boolean) = put(context, carOn, value)
    fun setHideEmpty(context: Context, value: Boolean) = put(context, hideEmpty, value)

    /** What the bar draws of the road itself. */
    fun show() = RouteBar.Show(
        jams = jams.value, cameras = cameras.value, limitDrops = limitDrops.value,
        lights = lights.value, crossings = crossings.value, humps = humps.value,
    )

    private fun prefs(c: Context) = c.getSharedPreferences("vela_settings", Context.MODE_PRIVATE)
}
