package app.vela.ui.map

import app.vela.core.model.LatLng
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * A faster route on the drive's map (SPEC 10.2, Lanes ahead): its line in green from where it
 * leaves the route being driven until it is back, and a label with the time it saves just past
 * there. The lanes that lead onto it are [LaneBandLayer]'s.
 */
internal object FasterRouteLayer {
    const val GREEN = "#1E9E57"
    private const val SRC = "vela-faster-src"
    private const val LABEL_SRC = "vela-faster-label-src"
    private const val IMG = "vela-faster-bubble"

    /** What is drawn: the [line], and the [label] at [at]. */
    data class Look(val line: List<LatLng>, val at: LatLng, val label: String)

    private var last: Look? = null

    fun clear(style: Style) {
        (MapLayerOrder.FASTER_LINE + MapLayerOrder.FASTER_LABEL).forEach { runCatching { style.removeLayer(it) } }
        runCatching { style.removeSource(SRC) }
        runCatching { style.removeSource(LABEL_SRC) }
        last = null
    }

    fun apply(style: Style, d: Look?, density: Float) {
        if (d == null) { if (last != null || style.getSource(SRC) != null) clear(style); return }
        val src = style.getSourceAs<GeoJsonSource>(SRC)
        if (src != null && d == last) return
        fun pt(p: LatLng) = Point.fromLngLat(p.lng, p.lat)
        val line = FeatureCollection.fromFeatures(listOf(Feature.fromGeometry(LineString.fromLngLats(d.line.map(::pt)))))
        val label = FeatureCollection.fromFeatures(listOf(Feature.fromGeometry(pt(d.at)).apply { addStringProperty("label", d.label) }))
        last = d
        if (src != null) {
            src.setGeoJson(line)
            style.getSourceAs<GeoJsonSource>(LABEL_SRC)?.setGeoJson(label)
            return
        }
        style.addSource(GeoJsonSource(SRC, line))
        style.addSource(GeoJsonSource(LABEL_SRC, label))
        addRouteBubbleImage(style, IMG, android.graphics.Color.parseColor(GREEN), android.graphics.Color.WHITE, density)
        fun width(extra: Float) = Expression.interpolate(
            Expression.linear(), Expression.zoom(), Expression.stop(10, 3f + extra), Expression.stop(15, 7f + extra), Expression.stop(18, 14f + extra),
        )
        var slot = MapLayerOrder.fasterLine(StyleStack(style))
        for ((id, color, extra) in listOf(Triple(MapLayerOrder.FASTER_LINE[0], "#FFFFFF", 3f), Triple(MapLayerOrder.FASTER_LINE[1], GREEN, 0f))) {
            style.place(
                LineLayer(id, SRC).withProperties(
                    PropertyFactory.lineColor(color), PropertyFactory.lineWidth(width(extra)),
                    PropertyFactory.lineCap(Property.LINE_CAP_ROUND), PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
                ),
                slot,
            )
            slot = MapLayerOrder.Slot.Above(id)
        }
        style.addLayer(
            SymbolLayer(MapLayerOrder.FASTER_LABEL, LABEL_SRC).withProperties(
                PropertyFactory.textField(Expression.get("label")), PropertyFactory.textFont(arrayOf("Noto Sans Bold")),
                PropertyFactory.textSize(16f), PropertyFactory.textColor("#FFFFFF"),
                PropertyFactory.iconImage(IMG), PropertyFactory.iconTextFit(Property.ICON_TEXT_FIT_BOTH),
                PropertyFactory.textAnchor(Property.TEXT_ANCHOR_BOTTOM), PropertyFactory.textOffset(arrayOf(0f, -0.9f)),
                PropertyFactory.iconAllowOverlap(true), PropertyFactory.textAllowOverlap(true),
                PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_VIEWPORT),
                PropertyFactory.textRotationAlignment(Property.TEXT_ROTATION_ALIGNMENT_VIEWPORT),
            ),
        )
    }
}
