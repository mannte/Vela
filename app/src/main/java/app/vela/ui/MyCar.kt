package app.vela.ui

import android.content.Context
import androidx.compose.runtime.mutableStateOf
import app.vela.core.model.CarProfile

/** The user's car and its fuel or plug (pref `car_profile`, SPEC 10.2). Asked in the welcome flow,
 *  changed in Settings > My car, and never sent anywhere. */
object MyCar {
    val profile = mutableStateOf(CarProfile())

    fun init(context: Context) {
        profile.value = CarProfile.decode(prefs(context).getString(KEY, null))
    }

    fun set(context: Context, value: CarProfile) {
        profile.value = value
        prefs(context).edit().putString(KEY, value.encode()).apply()
    }

    private fun prefs(c: Context) = c.getSharedPreferences("vela_settings", Context.MODE_PRIVATE)
    private const val KEY = "car_profile"
}
