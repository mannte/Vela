package app.vela.car.screen

import android.text.SpannableString
import android.text.Spanned
import androidx.car.app.AppManager
import androidx.car.app.CarContext
import androidx.car.app.CarToast
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.DistanceSpan
import androidx.car.app.model.ItemList
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.PlaceListNavigationTemplate
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import app.vela.R
import app.vela.car.CarMapRenderer
import app.vela.car.ManeuverMapper
import app.vela.car.appString
import app.vela.core.model.Place
import app.vela.core.nav.NavSession
import app.vela.core.nav.RouteBar
import kotlinx.coroutines.launch

/**
 * The places to stop on the road ahead bar (SPEC 10.6), over the drive's map: the one tapped on
 * the bar ([id]), or with none the next ones as a list, for a car whose screen takes no touch.
 * Each shows how far it is, what it adds to the drive and a gas station's price, and can be added
 * as the next stop. The screen leaves by itself when the drive ends.
 */
class RouteStopsCarScreen(
    carContext: CarContext,
    private val deps: CarDeps,
    private val id: String? = null,
) : Screen(carContext), DefaultLifecycleObserver {
    private val renderer get() = deps.mapRenderer(carContext)
    private val shown = if (id == null) renderer.stopsAhead(MAX_ROWS) else listOfNotNull(renderer.stopAhead(id))
    private var place: Place? = shown.singleOrNull()?.place
    private var priceAsked = false

    init {
        lifecycle.addObserver(this)
        lifecycleScope.launch {
            deps.navSession.state.collect { if (!it.navigating) runCatching { screenManager.remove(this@RouteStopsCarScreen) } }
        }
        val one = shown.singleOrNull()
        if (id != null && one != null && one.stop.kind == RouteBar.StopKind.FUEL && one.place.fuelPrice == null) lifecycleScope.launch {
            place = runCatching { renderer.withFuelPrice(one.place) }.getOrDefault(one.place)
            priceAsked = true
            invalidate()
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        carContext.getCarService(AppManager::class.java).setSurfaceCallback(renderer)
        renderer.start()
    }

    override fun onGetTemplate(): Template {
        val list = ItemList.Builder()
        val one = shown.singleOrNull().takeIf { id != null }
        if (one != null) {
            list.addItem(about(one, place ?: one.place).build())
            list.addItem(Row.Builder().setTitle(carContext.appString(R.string.nav_stop_offer_add)).setBrowsable(true).setOnClickListener { add(one) }.build())
        } else {
            if (shown.isEmpty()) list.setNoItemsMessage(carContext.appString(R.string.car_stops_none))
            for (s in shown) list.addItem(
                about(s, s.place).setBrowsable(true).setOnClickListener { screenManager.push(RouteStopsCarScreen(carContext, deps, s.stop.id)) }.build(),
            )
        }
        return PlaceListNavigationTemplate.Builder()
            .setTitle(one?.place?.name ?: carContext.appString(R.string.car_stops_ahead))
            .setHeaderAction(Action.BACK)
            .setItemList(list.build())
            .build()
    }

    /** Name, distance along the road, what the stop adds, and a charger's plugs or a station's price. */
    private fun about(s: CarMapRenderer.StopAhead, p: Place): Row.Builder {
        val adds = s.stop.detourS?.let {
            if (it < 30) carContext.appString(R.string.place_on_the_way)
            else carContext.appString(R.string.nav_stop_offer_detour, app.vela.ui.formatDuration(it.toDouble()))
        }
        val line = SpannableString(if (adds != null) "  ·  $adds" else " ")
        line.setSpan(DistanceSpan.create(ManeuverMapper.carDistance(s.aheadM, app.vela.ui.Units.imperial.value)), 0, 1, Spanned.SPAN_INCLUSIVE_INCLUSIVE)
        val more = when (s.stop.kind) {
            RouteBar.StopKind.CHARGER -> p.category
            RouteBar.StopKind.FUEL -> p.fuelPrice ?: if (priceAsked) carContext.appString(R.string.nav_stop_offer_no_price) else null
            RouteBar.StopKind.REST -> null
        }
        return Row.Builder().setTitle(p.name).addText(line).apply { more?.let { addText(it) } }
    }

    private fun add(s: CarMapRenderer.StopAhead) {
        val here = renderer.lastFix() ?: deps.locationProvider.lastKnown() ?: return
        deps.navSession.addStop(NavSession.NavStop(s.place.location, s.place.name), here, atEnd = false)
        CarToast.makeText(carContext, carContext.appString(R.string.car_stop_added, s.place.name), CarToast.LENGTH_LONG).show()
        // Back to the drive, past the list this may have come from.
        screenManager.popTo(ActiveNavCarScreen.MARKER)
    }

    private companion object {
        /** As many as a place list takes. */
        const val MAX_ROWS = 6
    }
}
