package app.vela.ui.settings.sections

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape as DpadShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.vela.R
import app.vela.ui.MyCar
import app.vela.ui.RouteBarPref
import app.vela.ui.dpadClickable
import app.vela.ui.dpadHighlight
import app.vela.ui.fuelLabel
import app.vela.ui.icons.Sym
import app.vela.ui.map.MapViewModel
import app.vela.ui.settings.GroupDivider
import app.vela.ui.settings.SettingsGroup
import app.vela.ui.settings.SettingsScaffold
import app.vela.ui.settings.ToggleRow
import app.vela.ui.settings.settingsAnchor

/** The row on the Navigation page that opens [RouteBarSettingsScreen], with whether the bar is on. */
@Composable
internal fun RouteBarRow(onOpen: () -> Unit) {
    val label = stringResource(R.string.settings_route_bar)
    Row(
        Modifier.fillMaxWidth().settingsAnchor(label).dpadHighlight(DpadShape(10.dp)).dpadClickable(onClick = onOpen)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(label, style = MaterialTheme.typography.bodyLarge)
            Text(
                stringResource(if (RouteBarPref.on.value) R.string.settings_route_bar_sub_on else R.string.settings_route_bar_sub_off),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        Icon(Sym.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Settings > Navigation > Road ahead bar: whether it shows, and what is on it. What is on it
 *  counts for the car screen too, whose own on and off is on the Android Auto page. */
@Composable
internal fun RouteBarSettingsScreen(vm: MapViewModel, onBack: () -> Unit) {
    val context = LocalContext.current
    val car = MyCar.profile.value
    @Composable
    fun Switch(label: Int, which: MutableState<Boolean>, hint: String? = null) = ToggleRow(
        label = stringResource(label), checked = which.value, onCheckedChange = { RouteBarPref.put(context, which, it) }, hint = hint,
    )
    SettingsScaffold(stringResource(R.string.settings_route_bar), onBack) { topRow ->
        Spacer(Modifier.height(4.dp))
        SettingsGroup {
            ToggleRow(
                label = stringResource(R.string.settings_route_bar_show),
                checked = RouteBarPref.on.value,
                onCheckedChange = { vm.setRouteBar(it) },
                hint = stringResource(R.string.settings_route_bar_hint),
                switchModifier = topRow,
            )
            // Off by default: a bar the driver turned on stays visible (issue #1058).
            GroupDivider()
            ToggleRow(
                label = stringResource(R.string.settings_route_bar_hide_empty),
                checked = RouteBarPref.hideEmpty.value,
                onCheckedChange = { vm.setRouteBarHideEmpty(it) },
                hint = stringResource(R.string.settings_route_bar_hide_empty_hint),
            )
        }
        SettingsGroup(stringResource(R.string.settings_route_bar_places)) {
            Switch(
                R.string.settings_route_bar_stops, RouteBarPref.stops,
                stringResource(
                    when {
                        car.fillsUp && car.charges -> R.string.settings_route_bar_stops_both
                        car.charges -> R.string.settings_route_bar_stops_chargers
                        car.fillsUp -> R.string.settings_route_bar_stops_gas
                        else -> R.string.settings_route_bar_stops_none
                    },
                ),
            )
            // An electric car has no fuel to filter on.
            if (car.fillsUp) {
                GroupDivider()
                Switch(
                    R.string.settings_route_bar_my_fuel, RouteBarPref.onlyMyFuel,
                    car.wantedFuel?.let { stringResource(R.string.settings_route_bar_my_fuel_hint, stringResource(fuelLabel(it))) }
                        ?: stringResource(R.string.settings_route_bar_my_fuel_none),
                )
            }
            GroupDivider()
            Switch(R.string.settings_route_bar_rest, RouteBarPref.restStops, stringResource(R.string.settings_route_bar_rest_hint))
        }
        SettingsGroup(stringResource(R.string.settings_route_bar_road)) {
            Switch(R.string.settings_route_bar_jams, RouteBarPref.jams)
            GroupDivider()
            Switch(R.string.settings_route_bar_cameras, RouteBarPref.cameras, stringResource(R.string.settings_route_bar_cameras_hint))
            GroupDivider()
            Switch(R.string.settings_route_bar_limits, RouteBarPref.limitDrops)
            GroupDivider()
            Switch(R.string.settings_route_bar_lights, RouteBarPref.lights)
            GroupDivider()
            Switch(R.string.settings_route_bar_crossings, RouteBarPref.crossings)
            GroupDivider()
            Switch(R.string.settings_route_bar_humps, RouteBarPref.humps)
        }
        Spacer(Modifier.height(24.dp))
    }
}
