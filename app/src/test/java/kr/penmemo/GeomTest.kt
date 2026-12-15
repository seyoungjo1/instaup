package kr.penmemo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

class GeomTest {
    private fun pts(vararg xy: Float): FloatArray {
        val out = FloatList()
        var i = 0
        while (i < xy.size) { out.add(xy[i]); out.add(xy[i + 1]); out.add(0.5f); i += 2 }
        return out.toArray()
    }

    private fun wobblyLine(): FloatArray {
        val l = FloatList()
        for (i in 0..40) { l.add(100f + i * 10f); l.add(300f + (if (i % 2 == 0) 1.5f else -1.5f) + i * 0.2f); l.add(0.5f) }
        return l.toArray()
    }

    @Test fun lineSnapsStraightAndHorizontal() {
        val r = Geom.recognize(wobblyLine())
        assertNotNull(r)
        val ys = (0 until r!!.size / 3).map { r[it * 3 + 1] }
        assertTrue("수평으로 맞춰져야 함", ys.max() - ys.min() < 0.5f)
    }

    @Test fun circleIsRecognized() {
        val l = FloatList()
        for (i in 0..60) {
            val t = i / 60.0 * 2 * PI
            l.add((500 + 120 * cos(t) + (i % 3)).toFloat()); l.add((500 + 118 * sin(t)).toFloat()); l.add(0.5f)
        }
        val r = Geom.recognize(l.toArray())
        assertNotNull(r)
        assertEquals(73, r!!.size / 3)
        for (i in 0 until r.size / 3) {
            val d = hypot(r[i * 3] - 500f, r[i * 3 + 1] - 500f)
            assertTrue(abs(d - 119.5f) < 3f)
        }
    }

    @Test fun rectangleIsRecognized() {
        val l = FloatList()
        fun edge(x0: Float, y0: Float, x1: Float, y1: Float) { for (i in 0 until 20) { l.add(x0 + (x1 - x0) * i / 20); l.add(y0 + (y1 - y0) * i / 20); l.add(0.5f) } }
        edge(100f, 100f, 400f, 102f); edge(400f, 102f, 401f, 300f); edge(401f, 300f, 100f, 299f); edge(100f, 299f, 101f, 104f)
        val r = Geom.recognize(l.toArray())
        assertNotNull(r)
        val xs = (0 until r!!.size / 3).map { r[it * 3] }
        assertEquals(100f, xs.min(), 0.6f)
        assertEquals(401f, xs.max(), 0.6f)
    }

    @Test fun scribbleIsNotRecognized() {
        assertNull(Geom.recognize(pts(0f, 0f, 3f, 1f)))
        assertNull(Geom.recognize(pts(0f, 0f, 20f, 60f, 40f, 0f, 60f, 60f, 80f, 0f, 100f, 60f)))
    }

    @Test fun partialEraseSplitsStroke() {
        val l = FloatList()
        for (i in 0..20) { l.add(i * 10f); l.add(50f); l.add(0.5f) }
        val s = Stroke("pen", "#000000", 0.5f, l.toArray())
        val parts = Geom.splitStroke(s, 100f, 50f, 12f)
        assertNotNull(parts)
        assertEquals(2, parts!!.size)
        assertNull(Geom.splitStroke(s, 100f, 300f, 12f))
    }

    @Test fun strokeEraseRemovesWholeStroke() {
        val a = Stroke("pen", "#000000", 0.5f, pts(0f, 0f, 100f, 0f))
        val b = Stroke("pen", "#000000", 0.5f, pts(0f, 500f, 100f, 500f))
        val out = Geom.erase(listOf(a, b), 50f, 2f, 5f, false)
        assertEquals(listOf(b), out)
        assertNull(Geom.erase(listOf(a, b), 50f, 250f, 5f, false))
    }

    @Test fun segWidthFollowsPressure() {
        assertTrue(Geom.segW(0.5f, 0.9f, 0.9f) > Geom.segW(0.5f, 0.1f, 0.1f))
        assertTrue(Geom.segW(0.3f, 0f, 0f) >= 0.25f)
    }
}
