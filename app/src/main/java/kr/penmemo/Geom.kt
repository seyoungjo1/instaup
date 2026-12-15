package kr.penmemo

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** 획 계산(안드로이드 의존 없음 → 단위 시험 가능). 웹앱 app.js 와 같은 규칙. */
object Geom {

    /** 압력에 따른 한 구간의 굵기(페이지 단위). 0.25 단위로 끊어 같은 굵기끼리 묶어 그린다. */
    fun segW(wMm: Float, pa: Float, pb: Float): Float {
        val v = wMm * MM * (0.3f + 0.9f * (pa + pb) / 2f)
        return max(0.25f, (v * 4f).roundToInt() / 4f)
    }

    fun dSeg(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
        val dx = bx - ax; val dy = by - ay
        val l = dx * dx + dy * dy
        var t = if (l > 0f) ((px - ax) * dx + (py - ay) * dy) / l else 0f
        t = t.coerceIn(0f, 1f)
        return hypot(ax + t * dx - px, ay + t * dy - py)
    }

    fun hitStroke(s: Stroke, x: Float, y: Float, r: Float): Boolean {
        val p = s.p
        val rr = r + s.w * MM * 0.5f
        if (p.size == 3) return hypot(p[0] - x, p[1] - y) < rr
        var i = 3
        while (i < p.size) {
            if (dSeg(x, y, p[i - 3], p[i - 2], p[i], p[i + 1]) < rr) return true
            i += 3
        }
        return false
    }

    /** 부분 지우개: 원(x,y,r)에 걸린 부분을 잘라 낸 조각들. 걸리지 않으면 null. */
    fun splitStroke(s: Stroke, x: Float, y: Float, r: Float): List<Stroke>? {
        val p = s.p
        val n = p.size / 3
        var any = false
        val runs = ArrayList<FloatArray>()
        val cur = FloatList()
        for (i in 0 until n) {
            val px = p[i * 3]; val py = p[i * 3 + 1]
            if (hypot(px - x, py - y) < r) {
                any = true
                if (cur.size > 0) runs.add(cur.toArray()); cur.clear()
                continue
            }
            if (cur.size > 0 && dSeg(x, y, p[i * 3 - 3], p[i * 3 - 2], px, py) < r) {
                any = true
                runs.add(cur.toArray()); cur.clear()
            }
            cur.add(px); cur.add(py); cur.add(p[i * 3 + 2])
        }
        if (!any) return null
        if (cur.size > 0) runs.add(cur.toArray())
        return runs.filter { it.size >= 6 }.map { s.withPoints(it) }
    }

    /** 지우개 한 번. 바뀐 것이 없으면 null. */
    fun erase(strokes: List<Stroke>, x: Float, y: Float, r: Float, partial: Boolean): List<Stroke>? {
        var changed = false
        val out = ArrayList<Stroke>(strokes.size)
        for (s in strokes) {
            val b = s.bbox
            if (x < b[0] - r || x > b[2] + r || y < b[1] - r || y > b[3] + r) { out.add(s); continue }
            if (!partial) {
                if (hitStroke(s, x, y, r)) changed = true else out.add(s)
            } else {
                val parts = splitStroke(s, x, y, r)
                if (parts == null) out.add(s) else { changed = true; out.addAll(parts) }
            }
        }
        return if (changed) out else null
    }

    /** 그리고 잠깐 멈추면 직선·원(타원)·사각형으로 보정. 알아보지 못하면 null. */
    fun recognize(p: FloatArray): FloatArray? {
        val n = p.size / 3
        if (n < 5) return null
        val xs = FloatArray(n) { p[it * 3] }
        val ys = FloatArray(n) { p[it * 3 + 1] }
        var len = 0f
        for (i in 1 until n) len += hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1])
        if (len < 14f) return null
        val ax = xs[0]; val ay = ys[0]
        var bx = xs[n - 1]; var by = ys[n - 1]
        val chord = hypot(bx - ax, by - ay)
        val out = FloatList()
        fun add(x: Float, y: Float) { out.add(r1(x).toFloat()); out.add(r1(y).toFloat()); out.add(0.55f) }
        fun seg(x0: Float, y0: Float, x1: Float, y1: Float) {
            val m = max(1, ceil(hypot(x1 - x0, y1 - y0) / 4f).toInt())
            for (i in (if (out.size > 0) 1 else 0)..m) add(x0 + (x1 - x0) * i / m, y0 + (y1 - y0) * i / m)
        }
        if (chord > len * 0.85f) {
            var maxd = 0f
            for (i in 0 until n) maxd = max(maxd, abs((bx - ax) * (ay - ys[i]) - (ax - xs[i]) * (by - ay)) / chord)
            if (maxd < max(3f, chord * 0.07f)) {
                val ang = atan2((by - ay).toDouble(), (bx - ax).toDouble())
                val step = PI / 4
                val snapA = Math.round(ang / step) * step
                if (abs(snapA - ang) < 5 * PI / 180) {
                    bx = ax + (cos(snapA) * chord).toFloat()
                    by = ay + (sin(snapA) * chord).toFloat()
                }
                seg(ax, ay, bx, by)
                return out.toArray()
            }
        }
        if (chord < max(30f, len * 0.2f)) {
            var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE
            var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
            for (i in 0 until n) {
                x0 = min(x0, xs[i]); x1 = max(x1, xs[i]); y0 = min(y0, ys[i]); y1 = max(y1, ys[i])
            }
            var rx = (x1 - x0) / 2f; var ry = (y1 - y0) / 2f
            if (rx < 6f || ry < 6f) return null
            val cx = (x0 + x1) / 2f; val cy = (y0 + y1) / 2f
            var ell = 0f; var rect = 0f
            for (i in 0 until n) {
                val dx = (xs[i] - cx) / rx; val dy = (ys[i] - cy) / ry
                ell += abs(hypot(dx, dy) - 1f)
                rect += min(abs(abs(dx) - 1f), abs(abs(dy) - 1f))
            }
            ell /= n; rect /= n
            if (ell < 0.12f && ell <= rect) {
                if (abs(rx - ry) < 0.15f * max(rx, ry)) { rx = (rx + ry) / 2f; ry = rx }
                val m = 72
                for (i in 0..m) {
                    val t = i.toDouble() / m * PI * 2
                    add(cx + (cos(t) * rx).toFloat(), cy + (sin(t) * ry).toFloat())
                }
                return out.toArray()
            }
            if (rect < 0.09f) {
                seg(x0, y0, x1, y0); seg(x1, y0, x1, y1); seg(x1, y1, x0, y1); seg(x0, y1, x0, y0)
                return out.toArray()
            }
        }
        return null
    }
}

/** 늘어나는 float 배열 */
class FloatList(cap: Int = 96) {
    var data = FloatArray(cap)
    var size = 0
        private set

    fun add(v: Float) {
        if (size == data.size) data = data.copyOf(data.size * 2)
        data[size++] = v
    }

    operator fun get(i: Int) = data[i]
    fun clear() { size = 0 }
    fun toArray(): FloatArray = data.copyOf(size)
}
