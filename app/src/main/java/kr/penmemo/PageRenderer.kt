package kr.penmemo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.util.Base64
import android.util.LruCache
import kotlin.math.max

/** 획 하나를 그리기 위한 경로(같은 굵기 구간끼리 묶음). 한 번 만들면 바꾸지 않는다. */
class StrokeGeo(val widths: FloatArray, val paths: Array<Path>, val dotR: Float)

/** 쪽 하나(종이·사진·형광펜·펜·포스트잇)를 페이지 단위 좌표로 그린다. 스레드마다 하나씩 쓴다. */
class PageRenderer {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.DEFAULT, 600, false)
    }
    private val noteText = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 24f }
    private val bmpPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val rect = RectF()
    private var pts = FloatArray(512)

    fun drawPage(c: Canvas, pg: Page, pi: Int, date: String, hair: Float) {
        val dark = isDark(pg.paper.color)
        c.save()
        c.clipRect(0f, 0f, PAGE_W, PAGE_H)
        drawPaper(c, pg, pi, hair, date)
        drawImages(c, pg)
        if (pg.strokes.any { it.isHl }) {
            // 형광펜은 한 층에 불투명하게 모아 그린 뒤 층 전체를 반투명으로 → 겹쳐도 진해지지 않음
            c.saveLayerAlpha(0f, 0f, PAGE_W, PAGE_H, (HL_ALPHA * 255).toInt())
            for (s in pg.strokes) if (s.isHl) drawStroke(c, s, dark)
            c.restore()
        }
        for (s in pg.strokes) if (!s.isHl) drawStroke(c, s, dark)
        drawNotes(c, pg)
        c.restore()
    }

    /* ---------- 종이 ---------- */
    private fun ensure(n: Int) { if (pts.size < n) pts = FloatArray(max(n, pts.size * 2)) }

    fun drawPaper(c: Canvas, pg: Page, pi: Int, hair: Float, date: String) {
        val p = pg.paper
        val dark = isDark(p.color)
        c.drawColor(parseHex(p.color))
        p.bg?.let { src -> ImageCache.get(src)?.let { b -> rect.set(0f, 0f, PAGE_W, PAGE_H); c.drawBitmap(b, null, rect, bmpPaint) } }
        val s = p.spacing * MM
        val lw = max(1.2f, hair)
        val top = HEADER_H
        val bot = PAGE_H - 44f
        line.color = parseHex(p.line)
        line.alpha = (p.alpha.coerceIn(0f, 1f) * 255).toInt()
        line.strokeWidth = lw
        line.strokeCap = Paint.Cap.BUTT
        var k = 0
        fun h(y: Float, x0: Float = 0f, x1: Float = PAGE_W) {
            ensure(k + 4); pts[k++] = x0; pts[k++] = y; pts[k++] = x1; pts[k++] = y
        }
        fun v(x: Float, y0: Float, y1: Float) {
            ensure(k + 4); pts[k++] = x; pts[k++] = y0; pts[k++] = x; pts[k++] = y1
        }
        fun flush() { if (k > 0) c.drawLines(pts, 0, k, line); k = 0 }
        when (p.type) {
            "ruled" -> { var y = top + s; while (y <= bot) { h(y); y += s } }
            "grid", "dots" -> {
                val x0 = (PAGE_W % s) / 2f
                val x1 = PAGE_W - x0
                val yEnd = top + ((bot - top) / s).toInt() * s
                if (p.type == "grid") {
                    var y = top; while (y <= yEnd + 0.01f) { h(y, x0, x1); y += s }
                    var x = x0; while (x <= x1 + 0.01f) { v(x, top, yEnd); x += s }
                } else {
                    val r = max(1.7f, hair * 1.4f)
                    line.strokeWidth = r * 2f
                    line.strokeCap = Paint.Cap.ROUND
                    line.alpha = (minOf(1f, p.alpha * 1.25f) * 255).toInt()
                    var y = top
                    while (y <= yEnd + 0.01f) {
                        var x = x0
                        while (x <= x1 + 0.01f) { ensure(k + 2); pts[k++] = x; pts[k++] = y; x += s }
                        y += s
                    }
                    if (k > 0) c.drawPoints(pts, 0, k, line)
                    k = 0
                }
            }
            "cornell" -> {
                val sy = PAGE_H - SUMMARY_H
                var y = top + s; while (y <= sy - 8f) { h(y); y += s }
                y = sy + s; while (y <= bot) { h(y); y += s }
                flush()
                line.strokeWidth = lw * 1.8f
                line.alpha = (minOf(1f, p.alpha + 0.2f) * 255).toInt()
                h(top); v(CUE_X, top, sy); h(sy)
            }
            "staff" -> {
                val g = s * 0.32f
                val pitch = s * 2.8f
                var y = top + s
                while (y + 4 * g <= bot) { for (i in 0 until 5) h(y + i * g, 60f, PAGE_W - 60f); y += pitch }
            }
        }
        flush()
        if (p.margin && p.type in Pal.MARGIN_TYPES) {
            line.color = 0xFFE5484D.toInt(); line.alpha = 128
            line.strokeWidth = lw * 1.2f; line.strokeCap = Paint.Cap.BUTT
            c.drawLine(MARGIN_X, top - 20f, MARGIN_X, PAGE_H, line)
        }
        // 날짜 머리글과 쪽 번호
        text.textAlign = Paint.Align.LEFT
        text.textSize = 28f
        text.color = if (dark) 0xC7FFFFFF.toInt() else 0xCC1C2028.toInt()
        c.drawText(Dates.long(date), 60f, 76f, text)
        text.textAlign = Paint.Align.RIGHT
        text.textSize = 22f
        text.color = if (dark) 0x73FFFFFF else 0x661C2028
        c.drawText((pi + 1).toString(), PAGE_W - 60f, 76f, text)
    }

    fun drawImages(c: Canvas, pg: Page) {
        for (o in pg.images) {
            val b = ImageCache.get(o.optString("src")) ?: continue
            val x = o.optDouble("x", 0.0).toFloat(); val y = o.optDouble("y", 0.0).toFloat()
            rect.set(x, y, x + o.optDouble("w", 100.0).toFloat(), y + o.optDouble("h", 100.0).toFloat())
            c.drawBitmap(b, null, rect, bmpPaint)
        }
    }

    fun drawNotes(c: Canvas, pg: Page) {
        for (o in pg.notes) {
            val x = o.optDouble("x", 0.0).toFloat(); val y = o.optDouble("y", 0.0).toFloat()
            val w = o.optDouble("w", 360.0).toFloat(); val h = o.optDouble("h", 250.0).toFloat()
            fill.color = parseHex(Pal.NOTE_COLORS[o.optString("color")] ?: Pal.NOTE_COLORS.getValue("y"))
            fill.setShadowLayer(8f, 0f, 2f, 0x26000000)
            c.drawRect(x, y, x + w, y + h, fill)
            fill.clearShadowLayer()
            noteText.color = 0xFF26282C.toInt()
            var ty = y + 50f + 24f
            loop@ for (para in o.optString("text").split('\n')) {
                var lineStr = StringBuilder()
                for (ch in para) {
                    if (noteText.measureText(lineStr.toString() + ch) > w - 32f) {
                        c.drawText(lineStr.toString(), x + 16f, ty, noteText); ty += 35f
                        lineStr = StringBuilder()
                        if (ty > y + h - 6f) break@loop
                    }
                    lineStr.append(ch)
                }
                c.drawText(lineStr.toString(), x + 16f, ty, noteText); ty += 35f
                if (ty > y + h - 6f) break
            }
        }
    }

    /* ---------- 획 ---------- */
    fun drawStroke(c: Canvas, s: Stroke, dark: Boolean) {
        val geo = geo(s)
        val col = parseHex(if (s.isHl) s.c else inkColor(s.c, dark))
        if (geo.dotR > 0f) {
            fill.color = col
            c.drawCircle(s.p[0], s.p[1], geo.dotR, fill)
            return
        }
        ink.color = col
        for (i in geo.paths.indices) {
            ink.strokeWidth = geo.widths[i]
            c.drawPath(geo.paths[i], ink)
        }
    }

    companion object {
        fun geo(s: Stroke): StrokeGeo {
            (s.renderCache as? StrokeGeo)?.let { return it }
            val g = build(s)
            s.renderCache = g
            return g
        }

        private fun build(s: Stroke): StrokeGeo {
            val p = s.p
            val n = p.size / 3
            if (s.isHl || s.sh) {
                val path = Path()
                path.moveTo(p[0], p[1])
                if (n == 1) path.lineTo(p[0] + 0.01f, p[1])
                for (i in 1 until n) path.lineTo(p[i * 3], p[i * 3 + 1])
                val w = if (s.isHl) s.w * MM else s.w * MM * 0.8f
                return StrokeGeo(floatArrayOf(w), arrayOf(path), 0f)
            }
            if (n == 1) return StrokeGeo(FloatArray(0), emptyArray(), Geom.segW(s.w, p[2], p[2]) / 2f)
            val ws = ArrayList<Float>()
            val paths = ArrayList<Path>()
            var i = 1
            while (i < n) {
                val w = Geom.segW(s.w, p[i * 3 - 1], p[i * 3 + 2])
                val path = Path()
                path.moveTo(p[i * 3 - 3], p[i * 3 - 2])
                while (i < n && Geom.segW(s.w, p[i * 3 - 1], p[i * 3 + 2]) == w) {
                    path.lineTo(p[i * 3], p[i * 3 + 1]); i++
                }
                ws.add(w); paths.add(path)
            }
            return StrokeGeo(ws.toFloatArray(), paths.toTypedArray(), 0f)
        }
    }
}

/** data:image/...;base64 사진 해독 캐시 */
object ImageCache {
    private val cache = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount
    }
    private val failed = HashSet<String>()

    fun get(src: String): Bitmap? {
        if (src.isEmpty()) return null
        val key = src.length.toString() + ":" + src.hashCode() + ":" + src.takeLast(32)
        cache.get(key)?.let { return it }
        synchronized(failed) { if (key in failed) return null }
        val b = try {
            val comma = src.indexOf(',')
            if (!src.startsWith("data:") || comma < 0) null
            else {
                val bytes = Base64.decode(src.substring(comma + 1), Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }
        } catch (e: Exception) { null }
        if (b == null) synchronized(failed) { failed.add(key) } else cache.put(key, b)
        return b
    }
}
