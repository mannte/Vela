package app.vela.ui.map

import app.vela.core.model.LatLng
import app.vela.core.nav.LaneBand
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.sources.GeoJsonOptions
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.MultiPolygon
import org.maplibre.geojson.Point

/**
 * The lane band (SPEC 10.2, Lanes ahead): near a lane decision an opaque road surface over the
 * route line, a blue band over the lanes to use, and the road's edges and lane lines, as
 * [LaneBand.draw] worked them out on the ground. From z15, faded in. The data changes when the
 * band does, every couple of hundred meters, never per frame.
 */
internal object LaneBandLayer {
    private const val SRC = "vela-lane-src"
    const val MIN_ZOOM = 15f

    private var last: LaneBand.Drawing? = null

    fun clear(style: Style) {
        removeLayers(style)
        runCatching { style.removeSource(SRC) }
        last = null
    }

    private fun removeLayers(style: Style) = MapLayerOrder.LANE_BAND.forEach { runCatching { style.removeLayer(it) } }

    /** Draws [d], or takes the band off for null. Called again with the same drawing, it only
     *  seats the layers above any route piece that has come in over them. */
    fun apply(style: Style, d: LaneBand.Drawing?, dark: Boolean) {
        if (d == null) { if (last != null || style.getSource(SRC) != null) clear(style); return }
        val src = style.getSourceAs<GeoJsonSource>(SRC)
        if (src == null) style.addSource(GeoJsonSource(SRC, features(d), GeoJsonOptions().withMaxZoom(18)))
        else if (d !== last) src.setGeoJson(features(d))
        last = d
        if (MapLayerOrder.laneBandNeedsSeat(StyleStack(style))) {
            removeLayers(style)
            addLayers(style, dark)
        }
    }

    private fun features(d: LaneBand.Drawing): FeatureCollection {
        fun pt(p: LatLng) = Point.fromLngLat(p.lng, p.lat)
        // A quad from each cross-section to the next: one long outline could cross itself in a bend.
        fun strip(k: String, l: (LaneBand.Section) -> LatLng, r: (LaneBand.Section) -> LatLng) = Feature.fromGeometry(
            MultiPolygon.fromLngLats(d.sections.zipWithNext { a, b -> listOf(listOf(pt(l(a)), pt(r(a)), pt(r(b)), pt(l(b)), pt(l(a)))) }),
        ).apply { addStringProperty("k", k) }
        fun line(k: String, pts: List<LatLng>) = Feature.fromGeometry(LineString.fromLngLats(pts.map(::pt))).apply { addStringProperty("k", k) }
        return FeatureCollection.fromFeatures(
            listOf(
                strip("road", { it.left }, { it.right }), strip("band", { it.bandLeft }, { it.bandRight }),
                line("edge", d.sections.map { it.left }), line("edge", d.sections.map { it.right }),
            ) + d.laneLines.map { line("line", it) },
        )
    }

    private fun addLayers(style: Style, dark: Boolean) {
        val fade = Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(MIN_ZOOM, 0f), Expression.stop(MIN_ZOOM + 0.7f, 1f))
        val thin = Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(15, 1f), Expression.stop(18, 2.4f), Expression.stop(20, 4f))
        fun kind(k: String) = Expression.eq(Expression.get("k"), Expression.literal(k))
        // No antialiasing: it would draw a hairline where two quads meet. The lines cover the edges.
        fun fill(color: String) = arrayOf(PropertyFactory.fillColor(color), PropertyFactory.fillAntialias(false), PropertyFactory.fillOpacity(fade))
        fun stroke() = arrayOf(
            PropertyFactory.lineColor("#FFFFFF"), PropertyFactory.lineWidth(thin), PropertyFactory.lineOpacity(fade),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        val layers = listOf(
            FillLayer("vela-lane-road", SRC).apply { setFilter(kind("road")); setProperties(*fill(if (dark) "#39424E" else "#7C8794")) },
            FillLayer("vela-lane-band", SRC).apply { setFilter(kind("band")); setProperties(*fill("#2F6FE4")) },
            LineLayer("vela-lane-edges", SRC).apply { setFilter(kind("edge")); setProperties(*stroke()) },
            LineLayer("vela-lane-lines", SRC).apply { setFilter(kind("line")); setProperties(*stroke(), PropertyFactory.lineDasharray(arrayOf(5f, 6f))) },
        )
        var slot = MapLayerOrder.laneBand(StyleStack(style))
        for (l in layers) {
            l.minZoom = MIN_ZOOM - 0.5f
            style.place(l, slot)
            slot = MapLayerOrder.Slot.Above(l.id)
        }
    }
}
