package app.vela.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.vela.R
import app.vela.core.model.CarProfile
import app.vela.ui.icons.Sym

/** The one set of car questions, on the welcome page and on Settings > My car: the kind of car as
 *  four tiles, then the fuel, the plugs or both, as far as they matter for that kind. */
@Composable
internal fun CarPicker(car: CarProfile, onChange: (CarProfile) -> Unit, modifier: Modifier = Modifier, firstTile: Modifier = Modifier) {
    Column(modifier) {
        for ((i, pair) in CarProfile.Kind.entries.chunked(2).withIndex()) {
            if (i > 0) Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (kind in pair) {
                    val tile = Modifier.weight(1f)
                    KindTile(kind, car.kind == kind, if (kind == CarProfile.Kind.FUEL) tile.then(firstTile) else tile) {
                        // A tap on the picked one takes it back, to "not said".
                        onChange(car.copy(kind = if (car.kind == kind) null else kind))
                    }
                }
            }
        }
        if (car.kind == CarProfile.Kind.FUEL || car.kind == CarProfile.Kind.HYBRID) {
            Chips(stringResource(R.string.car_fuel)) {
                // A tap on the picked fuel takes it back: no fuel means every station shows.
                for (f in CarProfile.Fuel.entries) Chip(stringResource(fuelLabel(f)), car.fuel == f) {
                    onChange(car.copy(fuel = if (car.fuel == f) null else f))
                }
            }
        }
        if (car.kind == CarProfile.Kind.HYBRID) {
            Chips(stringResource(R.string.car_hybrid_chargers)) {
                Chip(stringResource(R.string.car_hybrid_chargers_no), !car.hybridCharges) { onChange(car.copy(hybridCharges = false)) }
                Chip(stringResource(R.string.car_hybrid_chargers_yes), car.hybridCharges) { onChange(car.copy(hybridCharges = true)) }
            }
        }
        if (car.charges) {
            Chips(stringResource(R.string.car_plug)) {
                for (p in CarProfile.Plug.entries) Chip(stringResource(plugLabel(p)), p in car.plugs) {
                    onChange(car.copy(plugs = if (p in car.plugs) car.plugs - p else car.plugs + p))
                }
            }
            Chips(stringResource(R.string.car_chargers)) {
                Chip(stringResource(R.string.car_chargers_fast), !car.allChargers) { onChange(car.copy(allChargers = false)) }
                Chip(stringResource(R.string.car_chargers_all), car.allChargers) { onChange(car.copy(allChargers = true)) }
            }
        }
    }
}

internal fun fuelLabel(f: CarProfile.Fuel): Int = when (f) {
    CarProfile.Fuel.E10 -> R.string.car_fuel_e10
    CarProfile.Fuel.E5 -> R.string.car_fuel_e5
    CarProfile.Fuel.DIESEL -> R.string.car_fuel_diesel
    CarProfile.Fuel.LPG -> R.string.car_fuel_lpg
    CarProfile.Fuel.CNG -> R.string.car_fuel_cng
}

internal fun plugLabel(p: CarProfile.Plug): Int = when (p) {
    CarProfile.Plug.CCS -> R.string.car_plug_ccs
    CarProfile.Plug.TYPE2 -> R.string.car_plug_type2
    CarProfile.Plug.CHADEMO -> R.string.car_plug_chademo
    CarProfile.Plug.TESLA -> R.string.car_plug_tesla
}

@Composable
private fun KindTile(kind: CarProfile.Kind, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val (label, icons) = when (kind) {
        CarProfile.Kind.FUEL -> R.string.car_kind_fuel to listOf(Sym.LocalGasStation)
        CarProfile.Kind.HYBRID -> R.string.car_kind_hybrid to listOf(Sym.LocalGasStation, Sym.EvStation)
        CarProfile.Kind.ELECTRIC -> R.string.car_kind_electric to listOf(Sym.EvStation)
        CarProfile.Kind.NONE -> R.string.car_kind_none to listOf<ImageVector>(Sym.DirectionsWalk)
    }
    val shape = RoundedCornerShape(18.dp)
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = shape,
        color = if (selected) colors.primaryContainer else colors.surfaceContainerHigh,
        contentColor = if (selected) colors.onPrimaryContainer else colors.onSurface,
        border = if (selected) BorderStroke(2.dp, colors.primary) else null,
        modifier = modifier
            .dpadHighlight(shape)
            .clip(shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick),
    ) {
        Column(
            Modifier.fillMaxWidth().heightIn(min = 92.dp).padding(horizontal = 8.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Row { for (icon in icons) Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp)) }
            Spacer(Modifier.height(6.dp))
            Text(stringResource(label), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Chips(title: String, chips: @Composable () -> Unit) {
    Spacer(Modifier.height(20.dp))
    Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
    Spacer(Modifier.height(4.dp))
    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) { chips() }
}

@Composable
private fun Chip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label) },
        shape = CircleShape,
        modifier = Modifier.dpadHighlight(CircleShape),
    )
}
