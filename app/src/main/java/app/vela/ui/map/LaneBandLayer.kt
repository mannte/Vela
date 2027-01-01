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
 * route line, a blue band over the lanes to use, a faster route's lanes in green, the roads that
 * leave and join beside it, and the road's edges and lane lines, as [LaneBand.draw] worked them out on the ground. From z15, faded in. The data changes when the
 * band does, every couple of hundred meters, never per frame.
 */
internal object LaneBandLayer {
    private const val SRC = "vela-lane-src"
    const val MIN_ZOOM = 15f
    /** The layers' own lowest zoom. In the tilted view far tiles load at a lower zoom than the map's
     *  (`lodPitch`), and a tile under a layer's lowest zoom has none of that layer: with it at
     *  [MIN_ZOOM] the lanes ended in a straight cut at a tile's edge until the car came near. */
    private const val TILE_ZOOM = 8f
    /** How far those tiles may simplify the lanes, in tile pixels: at the default a lane's piece is
     *  small enough to drop out. */
    private const val TOLERANCE = 0.05f

    /** What each map shows: the phone's and the car's can be up at once. */
    private val last = java.util.WeakHashMap<Style, LaneBand.Drawing>()

    fun clear(style: Style) {
        removeLayers(style)
        runCatching { style.removeSource(SRC) }
        last.remove(style)
    }

    private fun removeLayers(style: Style) = MapLayerOrder.LANE_BAND.forEach { runCatching { style.removeLayer(it) } }

    /** Draws [d], or takes the band off for null. Called again with the same drawing, it only
     *  seats the layers above any route piece that has come in over them. */
    fun apply(style: Style, d: LaneBand.Drawing?, dark: Boolean) {
        if (d == null) { if (last[style] != null || style.getSource(SRC) != null) clear(style); return }
        val src = style.getSourceAs<GeoJsonSource>(SRC)
        if (src == null) style.addSource(GeoJsonSource(SRC, features(d), GeoJsonOptions().withMaxZoom(18).withTolerance(TOLERANCE)))
        else if (d !== last[style]) src.setGeoJson(features(d))
        last[style] = d
        if (MapLayerOrder.laneBandNeedsSeat(StyleStack(style))) {
            removeLayers(style)
            addLayers(style, dark)
        }
    }

    private fun features(d: LaneBand.Drawing): FeatureCollection {
        fun pt(p: LatLng) = Point.fromLngLat(p.lng, p.lat)
        fun of(k: String, o: Double, g: org.maplibre.geojson.Geometry) =
            Feature.fromGeometry(g).apply { addStringProperty("k", k); addNumberProperty("o", o) }
        // A quad from each cross-section to the next: one long outline could cross itself in a bend.
        fun quad(a: LatLng, b: LatLng, c: LatLng, e: LatLng) = listOf(listOf(pt(a), pt(b), pt(c), pt(e), pt(a)))
        fun strip(k: String, l: (LaneBand.Section) -> LatLng, r: (LaneBand.Section) -> LatLng) =
            of(k, 1.0, MultiPolygon.fromLngLats(d.sections.zipWithNext { a, b -> quad(l(a), r(a), r(b), l(b)) }))
        // One feature per run of the same opacity, so a fade is a dozen features and not a hundred.
        // Where it fades, each piece is cut in FADE_CUTS, so no step in it is seen.
        fun ribbon(k: String, r: LaneBand.Ribbon): List<Feature> = (0 until r.left.size - 1)
            .flatMap { i ->
                val cuts = if (r.opacity[i] == r.opacity[i + 1]) 1 else FADE_CUTS
                (0 until cuts).map { c ->
                    val f = c.toDouble() / cuts; val t = (c + 1.0) / cuts
                    val a = between(r.left[i], r.left[i + 1], f); val b = between(r.right[i], r.right[i + 1], f)
                    (r.opacity[i] + (r.opacity[i + 1] - r.opacity[i]) * f) to quad(a, b, between(r.right[i], r.right[i + 1], t), between(r.left[i], r.left[i + 1], t))
                }
            }
            .groupBy { Math.round(it.first * 50) / 50.0 }
            .map { (o, at) -> of(k, o, MultiPolygon.fromLngLats(at.map { it.second })) }
        fun lines(k: String, l: List<LaneBand.Stroke>) = l.map { of(k, it.opacity, LineString.fromLngLats(it.pts.map(::pt))) }
        return FeatureCollection.fromFeatures(
            d.sides.flatMap { ribbon("side", it) } + strip("road", { it.left }, { it.right }) + strip("band", { it.bandLeft }, { it.bandRight }) +
                d.green.flatMap { ribbon("green", it) } + lines("edge", d.edges) + lines("line", d.laneLines) + lines("block", d.blocks),
        )
    }

    private fun between(a: LatLng, b: LatLng, f: Double) =
        if (f <= 0.0) a else if (f >= 1.0) b else LatLng(a.lat + (b.lat - a.lat) * f, a.lng + (b.lng - a.lng) * f)

    private const val FADE_CUTS = 4

    private fun addLayers(style: Style, dark: Boolean) {
        // The fade by zoom is the layer's and the fade by place is the color's: with both in one
        // expression a tile gets the values of its own zoom, and a far one would be clear.
        val fade = Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(MIN_ZOOM, 0f), Expression.stop(MIN_ZOOM + 0.7f, 1f))
        fun color(hex: String): Expression {
            val c = android.graphics.Color.parseColor(hex)
            fun n(v: Int) = Expression.literal(v)
            return Expression.rgba(n(android.graphics.Color.red(c)), n(android.graphics.Color.green(c)), n(android.graphics.Color.blue(c)), Expression.get("o"))
        }
        val thin = Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(15, 1f), Expression.stop(18, 2.4f), Expression.stop(20, 4f))
        fun kind(k: String) = Expression.eq(Expression.get("k"), Expression.literal(k))
        // No antialiasing: it would draw a hairline where two quads meet. The lines cover the edges.
        fun fill(hex: String) = arrayOf(PropertyFactory.fillColor(color(hex)), PropertyFactory.fillAntialias(false), PropertyFactory.fillOpacity(fade))
        val thick = Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(15, 2f), Expression.stop(18, 6f), Expression.stop(20, 10f))
        fun stroke(width: Expression = thin) = arrayOf(
            PropertyFactory.lineColor(color("#FFFFFF")), PropertyFactory.lineWidth(width), PropertyFactory.lineOpacity(fade),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
        val road = if (dark) "#39424E" else "#7C8794"
        val layers = listOf(
            FillLayer("vela-lane-sides", SRC).apply { setFilter(kind("side")); setProperties(*fill(road)) },
            FillLayer("vela-lane-road", SRC).apply { setFilter(kind("road")); setProperties(*fill(road)) },
            FillLayer("vela-lane-band", SRC).apply { setFilter(kind("band")); setProperties(*fill("#2F6FE4")) },
            FillLayer("vela-lane-green", SRC).apply { setFilter(kind("green")); setProperties(*fill(FasterRouteLayer.GREEN)) },
            LineLayer("vela-lane-edges", SRC).apply { setFilter(kind("edge")); setProperties(*stroke()) },
            LineLayer("vela-lane-lines", SRC).apply { setFilter(kind("line")); setProperties(*stroke(), PropertyFactory.lineDasharray(arrayOf(5f, 6f))) },
            LineLayer("vela-lane-blocks", SRC).apply { setFilter(kind("block")); setProperties(*stroke(thick), PropertyFactory.lineDasharray(arrayOf(1.2f, 1f))) },
        )
        var slot = MapLayerOrder.laneBand(StyleStack(style))
        for (l in layers) {
            l.minZoom = TILE_ZOOM
            style.place(l, slot)
            slot = MapLayerOrder.Slot.Above(l.id)
        }
    }
}
