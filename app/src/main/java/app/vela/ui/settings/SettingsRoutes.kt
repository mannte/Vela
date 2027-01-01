package app.vela.ui.settings

import java.util.Locale

/** Navigation matches routes case-insensitively: the map and its settings need separate paths. */
internal const val MAP_ROUTE = "main/map"

/** HUB is the category list; each other destination is one Settings page. QUICK_CHIPS is the
 *  page under Search and ROUTE_BAR the one under Navigation: no hub row, and Back returns there. */
internal enum class SettingsSection {
    HUB, APPEARANCE, MAP, PLACES, NAVIGATION, MY_CAR, VOICE, ANDROID_AUTO, SEARCH, OFFLINE, SAVED_PLACES,
    PRIVACY, PERFORMANCE, DIAGNOSTICS, BACKUP, ABOUT, QUICK_CHIPS, ROUTE_BAR;

    val route: String get() = "settings/${name.lowercase(Locale.ROOT)}"
}
