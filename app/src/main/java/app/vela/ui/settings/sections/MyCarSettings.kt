package app.vela.ui.settings.sections

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.vela.R
import app.vela.ui.CarPicker
import app.vela.ui.MyCar
import app.vela.ui.settings.PageIntro
import app.vela.ui.settings.SettingsScaffold

/** Settings > My car: the welcome flow's question again. Every tap is saved at once. */
@Composable
internal fun MyCarSettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    SettingsScaffold(stringResource(R.string.settings_my_car), onBack) { topRow ->
        Spacer(Modifier.height(4.dp))
        PageIntro(stringResource(R.string.car_intro))
        Spacer(Modifier.height(8.dp))
        CarPicker(MyCar.profile.value, { MyCar.set(context, it) }, Modifier.padding(horizontal = 16.dp), firstTile = topRow)
        Spacer(Modifier.height(24.dp))
    }
}
