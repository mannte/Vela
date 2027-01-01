package app.vela.ui.nav

import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.vela.core.nav.RouteBar
import app.vela.ui.map.MapUiState
import app.vela.ui.map.MapViewModel

/**
 * The route bar in its place during a drive (SPEC 10.2): down the right edge in portrait, from
 * under the turn card to over the trip bar. The round buttons and the compass move in beside it by
 * [insetDp]. The driver drags it to look further along the route; it goes back to the car by itself
 * [BACK_MS] after the last touch.
 */
object NavRouteBar {
    /** How far the bar pushes the right-edge buttons in, in dp; 0 while it is not shown. */
    val insetDp = mutableFloatStateOf(0f)

    /** The distance from the screen's edge. */
    val EDGE = 6.dp

    /** The room the bar takes from the screen's edge, a gap included. */
    val CLEAR = ROUTE_BAR_W.dp + EDGE + 8.dp

    const val BACK_MS = 10_000L

    @Composable
    fun Host(state: MapUiState, vm: MapViewModel, landscape: Boolean, bannerBottomPx: Int, barClearance: Dp, modifier: Modifier) {
        val bar = state.routeBar
        val visible = bar != null && state.navigating && !landscape && bar.shown(state.routeBarHideEmpty) &&
            state.results.isEmpty() && !state.showSteps && !state.editingStops
        DisposableEffect(visible) {
            insetDp.floatValue = if (visible) INSET else 0f
            onDispose { insetDp.floatValue = 0f }
        }
        if (!visible || bar == null) return
        var aheadM by remember { mutableDoubleStateOf(0.0) }
        val source = bar.source
        val maxAhead = source?.maxAheadM(state.nav.traveledM) ?: 0.0
        val at = aheadM.coerceIn(0.0, maxAhead)
        // Scrolled, the strip builds its own view; the state keeps the one at the car.
        val shown = if (at > 0.0 && source != null) RouteBar.build(source, state.nav.traveledM, at) else bar
        LaunchedEffect((at / LOOK_STEP_M).toInt()) { vm.routeBarLookAhead(at) }
        // The card of a tapped station holds the bar where it is.
        val held = state.navTapCandidate != null
        LaunchedEffect(aheadM, held) {
            if (aheadM > 0.0 && !held) {
                kotlinx.coroutines.delay(BACK_MS)
                aheadM = 0.0
            }
        }
        val top = with(LocalDensity.current) { bannerBottomPx.toDp() } + 10.dp
        RouteBarStrip(
            model = shown,
            onScroll = { meters ->
                val was = aheadM.coerceIn(0.0, maxAhead)
                aheadM = (was + meters).coerceIn(0.0, maxAhead)
                aheadM - was
            },
            onBack = { aheadM = 0.0 },
            onStop = vm::offerRouteBarStop,
            modifier = modifier
                .navigationBarsPadding()
                .padding(top = top, end = EDGE, bottom = barClearance)
                .fillMaxHeight(),
        )
    }

    /** The bar's width and its edge, less what the buttons already keep from the screen's edge. */
    private val INSET = ROUTE_BAR_W + EDGE.value + 8f - 16f
    private const val LOOK_STEP_M = 2_000.0
}
