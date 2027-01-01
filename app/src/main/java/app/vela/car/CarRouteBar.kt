package app.vela.car

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import app.vela.core.nav.RouteBar
import app.vela.ui.icons.SYM_VIEWPORT
import app.vela.ui.icons.Sym
import app.vela.ui.icons.androidPath
import app.vela.ui.nav.BarPlacing

/**
 * The road ahead bar on the car's map (SPEC 10.2 and 10.6), drawn as the phone's
 * (`RouteBarStrip`): the track with its jams on the screen's side, badges beside it, the minutes a
 * jam costs, and at the foot the arrow with the distance to the next place to stop. [hit] says what
 * a tap on it means. Sizes are at 160 dpi, times the scale of the last [draw].
 */
internal class CarRouteBar(private val light: Bitmap, private val stop: Bitmap) {

    /** What a tap on the bar is for: a place to stop, the road further on, or back to the car. */
    sealed interface Tap {
        data class Stop(val id: String) : Tap
        object Further : Tap
        object Back : Tap
    }

    private val panel = RectF()
    private val stopsAt = ArrayList<Pair<String, Float>>()
    private var puckY = 0f
    private var scrolled = false
    private var right = false
    private var k = 1f

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val blit = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val box = RectF()
    private val glyphs = HashMap<Any, Path>()

    /** Nothing is drawn this frame, so nothing takes a tap. */
    fun hide() { panel.setEmpty(); stopsAt.clear() }

    /** What a tap at [x], [y] on the surface is for, null when it is not on the bar. The target is
     *  as wide as the bar and [TAP_H] tall: bigger than the badge. On the right it runs on to the
     *  screen's edge: a tap makes the host show its buttons, the bar moves aside for them, and the
     *  next tap lands where the bar was. */
    fun hit(x: Float, y: Float): Tap? {
        if (panel.isEmpty || x < panel.left - 8f * k || (!right && x > panel.right + 8f * k) || y < panel.top || y > panel.bottom) return null
        if (scrolled && y >= puckY - TAP_H / 2f * k) return Tap.Back
        stopsAt.minByOrNull { kotlin.math.abs(it.second - y) }?.takeIf { kotlin.math.abs(it.second - y) <= TAP_H / 2f * k }?.let { return Tap.Stop(it.first) }
        return Tap.Further
    }

    fun draw(canvas: Canvas, model: RouteBar.Model, left: Float, top: Float, bottom: Float, scale: Float, night: Boolean, rectangleSign: Boolean, onRight: Boolean) {
        k = scale
        right = onRight
        scrolled = model.fromM > 0.0
        panel.set(left, top, left + WIDTH * k, bottom)
        stopsAt.clear()
        val ink = if (night) INK_NIGHT else INK_DAY
        fill.color = if (night) PANEL_NIGHT else PANEL_DAY
        canvas.drawRoundRect(panel, 16f * k, 16f * k, fill)

        // The track on the screen's side, the badges toward the road.
        val trackCx = if (onRight) panel.right - TRACK_COL / 2f * k else left + TRACK_COL / 2f * k
        val badgeCx = if (onRight) left + (1f + STOP_D / 2f) * k else panel.right - (1f + STOP_D / 2f) * k
        words(canvas, app.vela.ui.formatDistance(model.fromM + model.spanM), panel.centerX(), top + 13f * k, 12f, ink, true)

        puckY = bottom - (6f + BADGE / 2f) * k
        val trackTop = top + (22f + BADGE / 2f) * k
        // The road begins above the arrow's row, so a badge near the car never covers the distance there.
        val foot = puckY - ((BADGE + STOP_D) / 2f + 2f) * k
        fun yAt(f: Double) = foot - f.toFloat() * (foot - trackTop)

        val half = TRACK_W / 2f * k
        box.set(trackCx - half, trackTop, trackCx + half, puckY)
        fill.color = if (night) TRACK_NIGHT else TRACK_DAY
        canvas.drawRoundRect(box, half, half, fill)
        for (b in model.bands) {
            val y0 = if (b.from <= 0.0) puckY else yAt(b.from)
            val y1 = minOf(yAt(b.to), y0 - TRACK_W * k)
            box.set(trackCx - half, y1, trackCx + half, y0)
            fill.color = when { b.level >= 3 -> JAM_SEVERE; b.level == 2 -> JAM_HEAVY; else -> JAM_MODERATE }
            canvas.drawRoundRect(box, half, half, fill)
        }

        val badges = ArrayList<Float>()
        for (p in model.pins) {
            val y = yAt(p.at)
            when (p.kind) {
                RouteBar.Mark.SIGNAL -> bitmap(canvas, light, trackCx, y)
                RouteBar.Mark.STOP -> bitmap(canvas, stop, trackCx, y)
                RouteBar.Mark.LIMIT_DROP -> { badges += y; limit(canvas, p.limitKmh ?: 0.0, badgeCx, y, rectangleSign) }
                else -> {
                    badges += y
                    val (color, sym) = when (p.kind) {
                        RouteBar.Mark.CAMERA -> CAMERA to Sym.Videocam
                        RouteBar.Mark.RAIL_CROSSING -> CROSSING to Sym.Train
                        else -> HUMP to Sym.Warning
                    }
                    fill.color = color
                    canvas.drawCircle(badgeCx, y, BADGE / 2f * k, fill)
                    glyph(canvas, p.kind, sym, badgeCx, y, BADGE - 10f, Color.WHITE)
                }
            }
        }
        badges.sortDescending()
        for (s in model.stops) {
            val y = BarPlacing.stopY(yAt(s.at), badges, (BADGE + STOP_D) / 2f * k)
            // On a short bar the nearest of stops that would overlap shows; the next ones follow as it passes.
            if (stopsAt.any { kotlin.math.abs(it.second - y) < STOP_D * k }) continue
            val (color, sym) = when (s.kind) {
                RouteBar.StopKind.FUEL -> FUEL to Sym.LocalGasStation
                RouteBar.StopKind.CHARGER -> CHARGER to Sym.EvStation
                RouteBar.StopKind.REST -> REST to Sym.LocalParking
            }
            val r = STOP_D / 2f * k
            box.set(badgeCx - r, y - r, badgeCx + r, y + r)
            fill.color = color
            canvas.drawRoundRect(box, 8f * k, 8f * k, fill)
            glyph(canvas, s.kind, sym, badgeCx, y, 20f, Color.WHITE)
            stopsAt += s.id to y
        }
        val taken = (badges.map { it to BADGE / 2f * k } + stopsAt.map { it.second to STOP_D / 2f * k }).sortedByDescending { it.first }
        for (d in model.delays) {
            val said = "+${d.minutes}"
            val y = BarPlacing.delayY(yAt(d.at), 8f * k, taken)
            text.textSize = (if (d.minutes >= 100) 10f else 12f) * k
            text.isFakeBoldText = true
            val w = text.measureText(said) / 2f + 3f * k
            box.set(badgeCx - w, y - 8f * k, badgeCx + w, y + 8f * k)
            fill.color = Color.WHITE
            canvas.drawRoundRect(box, 5f * k, 5f * k, fill)
            words(canvas, said, badgeCx, y, text.textSize / k, DELAY, true)
        }

        model.nextStopM?.let { m ->
            val (number, unit) = app.vela.ui.distanceParts(m)
            words(canvas, number, badgeCx, puckY - 6f * k, 14f, ink, true)
            words(canvas, unit, badgeCx, puckY + 8f * k, 10f, ink, false)
        }
        fill.color = if (night) PUCK_NIGHT else Color.WHITE
        canvas.drawCircle(trackCx, puckY, BADGE / 2f * k, fill)
        edge.color = if (night) PUCK_EDGE_NIGHT else PUCK_EDGE_DAY
        edge.strokeWidth = 1.5f * k
        canvas.drawCircle(trackCx, puckY, BADGE / 2f * k, edge)
        if (scrolled) glyph(canvas, "back", Sym.KeyboardArrowDown, trackCx, puckY, 22f, ink)
        else glyph(canvas, "arrow", Sym.Navigation, trackCx, puckY, 16f, ink)
    }

    /** [s] centered on [cx], [cy], [size] tall at 160 dpi, smaller when the bar is too narrow for it. */
    private fun words(canvas: Canvas, s: String, cx: Float, cy: Float, size: Float, color: Int, bold: Boolean) {
        text.color = color
        text.isFakeBoldText = bold
        text.textSize = size * k
        val room = (WIDTH - 4f) * k
        val w = text.measureText(s)
        if (w > room) text.textSize *= room / w
        canvas.drawText(s, cx, cy - (text.ascent() + text.descent()) / 2f, text)
    }

    private fun bitmap(canvas: Canvas, b: Bitmap, cx: Float, cy: Float) {
        val h = MINI * k
        val w = h * b.width / b.height
        box.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
        canvas.drawBitmap(b, null, box, blit)
    }

    private fun limit(canvas: Canvas, kmh: Double, cx: Float, cy: Float, rectangle: Boolean) {
        val r = BADGE / 2f * k
        val line = (if (rectangle) 2f else 3f) * k
        edge.strokeWidth = line
        edge.color = if (rectangle) Color.BLACK else LIMIT
        fill.color = Color.WHITE
        box.set(cx - r, cy - r, cx + r, cy + r)
        val round = if (rectangle) 4f * k else r
        canvas.drawRoundRect(box, round, round, fill)
        box.inset(line / 2f, line / 2f)
        canvas.drawRoundRect(box, round, round, edge)
        words(canvas, app.vela.ui.formatSpeedLimit(kmh).first.toString(), cx, cy, 10f, Color.BLACK, true)
    }

    private fun glyph(canvas: Canvas, key: Any, sym: androidx.compose.ui.graphics.vector.ImageVector, cx: Float, cy: Float, size: Float, color: Int) {
        val path = glyphs.getOrPut(key) { sym.androidPath() }
        val s = size * k
        fill.color = color
        canvas.save()
        canvas.translate(cx - s / 2f, cy - s / 2f)
        canvas.scale(s / SYM_VIEWPORT, s / SYM_VIEWPORT)
        canvas.drawPath(path, fill)
        canvas.restore()
    }

    companion object {
        const val WIDTH = 58f
        private const val TRACK_COL = 26f
        private const val TRACK_W = 8f
        private const val BADGE = 26f
        private const val STOP_D = 30f
        private const val MINI = 16f
        private const val TAP_H = 44f
        private val PANEL_NIGHT = Color.parseColor("#D9131416")
        private val PANEL_DAY = Color.parseColor("#E6FFFFFF")
        private val INK_NIGHT = Color.parseColor("#E8EAED")
        private val INK_DAY = Color.parseColor("#202124")
        private val TRACK_NIGHT = Color.parseColor("#E65F6368")
        private val TRACK_DAY = Color.parseColor("#E6C4C9CF")
        private val PUCK_NIGHT = Color.parseColor("#1B1F2B")
        private val PUCK_EDGE_NIGHT = Color.parseColor("#55FFFFFF")
        private val PUCK_EDGE_DAY = Color.parseColor("#33000000")
        private val JAM_SEVERE = Color.parseColor("#9C1C1C")
        private val JAM_HEAVY = Color.parseColor("#D93025")
        private val JAM_MODERATE = Color.parseColor("#F9AB00")
        private val CAMERA = Color.parseColor("#8E24AA")
        private val CROSSING = Color.parseColor("#37474F")
        private val HUMP = Color.parseColor("#FFA000")
        private val LIMIT = Color.parseColor("#D32F2F")
        private val DELAY = Color.parseColor("#B3261E")
        private val FUEL = Color.parseColor("#1967D2")
        private val CHARGER = Color.parseColor("#188038")
        private val REST = Color.parseColor("#3F51B5")
    }
}
