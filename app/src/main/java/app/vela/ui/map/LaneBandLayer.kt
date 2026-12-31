package app.vela.ui.map

import app.vela.core.nav.LaneBand
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * The lane band (SPEC 10.2, Lanes ahead): near a lane decision the road's edges and lane lines are
 * drawn over the route, and a blue band over the lanes to use, at real scale ([LaneBand] pieces,
 * offsets in meters across the line). From z15, faded in. The data changes when the band does,
 * every couple of hundred meters, never per frame.
 */
internal object LaneBandLayer {
    private const val SRC = "vela-lane-src"
    /** Meters per dp at z0 on the equator; times cos(latitude) elsewhere. */
    private const val M_PER_DP_Z0_EQ = 78271.5
    const val MIN_ZOOM = 15f

    private var last: List<LaneBand.Piece>? = null

    fun clear(style: Style) {
        MapLayerOrder.LANE_BAND.forEach { runCatching { style.removeLayer(it) } }
        runCatching { style.removeSource(SRC) }
        last = null
    }

    fun apply(style: Style, pieces: List<LaneBand.Piece>, dark: Boolean) {
        if (pieces === last && style.getSource(SRC) != null) return
        if (pieces.isEmpty()) { clear(style); return }
        val lat = pieces.first().points.first().lat
        val fc = FeatureCollection.fromFeatures(pieces.flatMap { p ->
            val line = LineString.fromLngLats(p.points.map { Point.fromLngLat(it.lng, it.lat) })
            listOf(Feature.fromGeometry(line).apply { addStringProperty("k", "band"); addNumberProperty("off", p.offsetM); addNumberProperty("w", p.widthM) }) +
                p.lineOffsetsM.map { o -> Feature.fromGeometry(line).apply { addStringProperty("k", "line"); addNumberProperty("off", o) } } +
                p.edgeOffsetsM.map { o -> Feature.fromGeometry(line).apply { addStringProperty("k", "edge"); addNumberProperty("off", o) } }
        })
        val src = style.getSourceAs<GeoJsonSource>(SRC)
        if (src == null) {
            style.addSource(GeoJsonSource(SRC, fc, GeoJsonOptions().withMaxZoom(18)))
            addLayers(style, lat, dark)
        } else src.setGeoJson(fc)
        last = pieces
    }

    private fun addLayers(style: Style, lat: Double, dark: Boolean) {
        val mPerDp = M_PER_DP_Z0_EQ * kotlin.math.cos(Math.toRadians(lat))
        fun meters(prop: Expression) = Expression.interpolate(
            Expression.exponential(2f), Expression.zoom(),
            Expression.stop(12, Expression.product(prop, Expression.literal(Math.pow(2.0, 12.0) / mPerDp))),
            Expression.stop(22, Expression.product(prop, Expression.literal(Math.pow(2.0, 22.0) / mPerDp))),
        )
        val off = PropertyFactory.lineOffset(meters(Expression.coalesce(Expression.get("off"), Expression.literal(0))))
        val fade = Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(MIN_ZOOM, 0f), Expression.stop(MIN_ZOOM + 0.7f, 1f))
        val thin = Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(15, 0.8f), Expression.stop(18, 1.6f), Expression.stop(20, 2.6f))
        val paint = if (dark) "#D5DEE8" else "#FFFFFF"
        fun kind(k: String) = Expression.eq(Expression.get("k"), Expression.literal(k))
        val layers = listOf(
            LineLayer("vela-lane-edges", SRC).apply {
                setFilter(kind("edge"))
                setProperties(PropertyFactory.lineColor(paint), PropertyFactory.lineWidth(thin), off, PropertyFactory.lineOpacity(fade))
            },
            LineLayer("vela-lane-lines", SRC).apply {
                setFilter(kind("line"))
                setProperties(
                    PropertyFactory.lineColor(paint), PropertyFactory.lineWidth(thin), off,
                    PropertyFactory.lineDasharray(arrayOf(4f, 6f)), PropertyFactory.lineOpacity(Expression.product(fade, Expression.literal(0.85f))),
                )
            },
            LineLayer("vela-lane-band", SRC).apply {
                setFilter(kind("band"))
                setProperties(
                    PropertyFactory.lineColor("#2F6FE4"),
                    PropertyFactory.lineWidth(meters(Expression.coalesce(Expression.get("w"), Expression.literal(0)))),
                    off,
                    PropertyFactory.lineCap(Property.LINE_CAP_BUTT), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                    PropertyFactory.lineOpacity(Expression.product(fade, Expression.literal(0.7f))),
                )
            },
        )
        var slot = MapLayerOrder.laneBand(StyleStack(style))
        for (l in layers) {
            l.minZoom = MIN_ZOOM - 0.5f
            style.place(l, slot)
            slot = MapLayerOrder.Slot.Above(l.id)
        }
    }
}
