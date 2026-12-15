package kr.penmemo

import org.json.JSONArray
import org.json.JSONObject
import java.time.DayOfWeek
import java.time.LocalDate
import java.util.UUID
import kotlin.math.roundToInt

/* ---------- 상수 (웹앱과 같은 좌표계: 페이지 = A4, 폭 1000 단위 = 210mm) ---------- */
const val PAGE_W = 1000f
const val PAGE_H = 1414f
const val GAP = 40f
const val MM = PAGE_W / 210f
const val HEADER_H = 118f
const val MARGIN_X = 104f
const val CUE_X = 300f
const val SUMMARY_H = 280f
const val HL_ALPHA = 0.4f

object Pal {
    val PEN = listOf(
        "#1f1f23", "#52525b", "#a1a1aa", "#ffffff", "#1d4ed8", "#0ea5e9",
        "#15803d", "#84cc16", "#dc2626", "#f97316", "#eab308", "#9333ea"
    )
    val HL = listOf("#fde047", "#bef264", "#f9a8d4", "#93c5fd", "#fdba74", "#d8b4fe")
    val PEN_WIDTHS = listOf(0.3f, 0.5f, 0.7f, 1f, 1.4f, 2f)
    val HL_WIDTHS = listOf(3f to "가늘게", 5f to "보통", 8f to "굵게")
    val LINE_COLORS = listOf("#8fb3d9" to "하늘", "#a3a8b0" to "회색", "#8fc4a0" to "연두", "#e6a1b2" to "분홍")
    val LINE_ALPHAS = listOf(0.35f to "연하게", 0.6f to "보통", 0.85f to "진하게")
    val PAPER_COLORS = listOf("#ffffff" to "흰색", "#fbf6e8" to "아이보리", "#eef1f4" to "연회색", "#23262a" to "어두운")
    val PAPER_TYPES = listOf(
        "ruled" to "줄노트", "grid" to "모눈", "dots" to "점",
        "cornell" to "코넬", "staff" to "오선", "blank" to "무지"
    )
    val SPACINGS = listOf(6f, 7f, 8f, 10f)
    val NOTE_COLORS = mapOf("y" to "#fff1a8", "p" to "#ffd9e2", "b" to "#d8ebff", "g" to "#dcf5d8")
    val MARGIN_TYPES = setOf("ruled", "grid", "dots", "blank")
}

/* ---------- 색 ---------- */
fun parseHex(s: String?): Int {
    if (s == null || s.length < 7 || s[0] != '#') return 0xFF000000.toInt()
    return try {
        (0xFF shl 24) or s.substring(1, 7).toInt(16)
    } catch (e: NumberFormatException) {
        0xFF000000.toInt()
    }
}

fun hexLum(s: String): Float {
    val n = parseHex(s)
    return (0.299f * ((n shr 16) and 255) + 0.587f * ((n shr 8) and 255) + 0.114f * (n and 255)) / 255f
}

fun isDark(s: String) = hexLum(s) < 0.4f
fun inkColor(c: String, dark: Boolean) = if (dark && hexLum(c) < 0.3f) "#ececec" else c

fun uid(): String = UUID.randomUUID().toString().replace("-", "").substring(0, 11)
fun r1(v: Float): Double = (v * 10f).roundToInt() / 10.0
fun r2(v: Float): Double = (v * 100f).roundToInt() / 100.0

/* ---------- 날짜 ---------- */
object Dates {
    private val WD = arrayOf("월", "화", "수", "목", "금", "토", "일")
    fun today(): String = LocalDate.now().toString()
    fun parse(s: String): LocalDate = LocalDate.parse(s)
    fun add(s: String, n: Long): String = parse(s).plusDays(n).toString()
    fun weekday(d: LocalDate): String = WD[d.dayOfWeek.value - 1]
    fun long(s: String): String {
        val d = parse(s)
        return "${d.year}년 ${d.monthValue}월 ${d.dayOfMonth}일 ${weekday(d)}요일"
    }
    fun short(s: String): String {
        val d = parse(s)
        return "${d.monthValue}월 ${d.dayOfMonth}일 ${weekday(d)}요일"
    }
    fun isValid(s: String) = Regex("""\d{4}-\d\d-\d\d""").matches(s) && runCatching { parse(s) }.isSuccess
    /** 일요일 = 0 */
    fun sundayIndex(d: LocalDate) = if (d.dayOfWeek == DayOfWeek.SUNDAY) 0 else d.dayOfWeek.value
}

/* ---------- 종이 ---------- */
data class Paper(
    val type: String = "ruled",
    val spacing: Float = 7f,
    val line: String = "#8fb3d9",
    val alpha: Float = 0.6f,
    val color: String = "#ffffff",
    val margin: Boolean = true,
    val bg: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type); put("spacing", spacing.toDouble()); put("line", line)
        put("alpha", alpha.toDouble()); put("color", color); put("margin", margin)
        if (bg != null) put("bg", bg)
    }

    companion object {
        fun from(o: JSONObject?, def: Paper): Paper {
            if (o == null) return def
            val bg = if (o.has("bg") && !o.isNull("bg")) o.optString("bg").ifEmpty { null } else null
            return Paper(
                type = o.optString("type", def.type),
                spacing = o.optDouble("spacing", def.spacing.toDouble()).toFloat(),
                line = o.optString("line", def.line),
                alpha = o.optDouble("alpha", def.alpha.toDouble()).toFloat(),
                color = o.optString("color", def.color),
                margin = o.optBoolean("margin", def.margin),
                bg = bg,
            )
        }
    }
}

/* ---------- 획 ----------
 * k = "pen" | "hl", c = 색, w = 굵기(mm), p = [x, y, 압력, ...] (페이지 단위), sh = 도형(일정 굵기)
 * 한 번 만든 획은 바꾸지 않는다(그리는 스레드와 함께 쓰기 때문). */
class Stroke(val k: String, val c: String, val w: Float, val p: FloatArray, val sh: Boolean = false) {
    val n: Int get() = p.size / 3
    val isHl: Boolean get() = k == "hl"

    /** x0, y0, x1, y1 (굵기 여유 포함) */
    val bbox: FloatArray by lazy(LazyThreadSafetyMode.PUBLICATION) {
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE
        var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        var i = 0
        while (i + 1 < p.size) {
            val x = p[i]; val y = p[i + 1]
            if (x < x0) x0 = x; if (x > x1) x1 = x
            if (y < y0) y0 = y; if (y > y1) y1 = y
            i += 3
        }
        val m = w * MM * 0.75f
        floatArrayOf(x0 - m, y0 - m, x1 + m, y1 + m)
    }

    /** 그리기용 캐시(PageRenderer 가 채움) */
    @Volatile var renderCache: Any? = null

    fun withPoints(q: FloatArray) = Stroke(k, c, w, q, sh)

    fun toJson(): JSONObject {
        val a = JSONArray()
        for (i in p.indices) a.put(if (i % 3 == 2) r2(p[i]) else r1(p[i]))
        return JSONObject().apply {
            put("k", k); put("c", c); put("w", w.toDouble()); put("p", a)
            if (sh) put("sh", 1)
        }
    }

    companion object {
        fun from(o: JSONObject): Stroke? {
            val a = o.optJSONArray("p") ?: return null
            val len = a.length() / 3 * 3
            if (len == 0) return null
            val p = FloatArray(len) { a.optDouble(it, 0.5).toFloat() }
            val shv = o.opt("sh")
            val sh = shv == true || (shv is Number && shv.toInt() != 0)
            val k = if (o.optString("k") == "hl") "hl" else "pen"
            return Stroke(k, o.optString("c", "#1f1f23"), o.optDouble("w", 0.5).toFloat(), p, sh)
        }
    }
}

/* ---------- 쪽 (바꿀 때마다 새 객체) ----------
 * images / notes 는 웹앱 백업과 맞추려고 JSON 그대로 둔다(읽기 전용). */
class Page(
    val id: String,
    val paper: Paper,
    val strokes: List<Stroke>,
    val images: List<JSONObject>,
    val notes: List<JSONObject>,
) {
    fun withStrokes(s: List<Stroke>) = Page(id, paper, s, images, notes)
    fun withPaper(pp: Paper) = Page(id, pp, strokes, images, notes)

    fun hasContent(): Boolean = strokes.isNotEmpty() || images.isNotEmpty() || paper.bg != null ||
        notes.any { it.optString("text").isNotBlank() }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("paper", paper.toJson())
        put("strokes", JSONArray().apply { strokes.forEach { put(it.toJson()) } })
        put("images", JSONArray().apply { images.forEach { put(it) } })
        put("notes", JSONArray().apply { notes.forEach { put(it) } })
    }

    companion object {
        fun blank(paper: Paper) = Page(uid(), paper, emptyList(), emptyList(), emptyList())

        fun from(o: JSONObject, def: Paper): Page {
            val strokes = ArrayList<Stroke>()
            o.optJSONArray("strokes")?.let { a ->
                for (i in 0 until a.length()) a.optJSONObject(i)?.let { Stroke.from(it) }?.let { strokes.add(it) }
            }
            return Page(
                id = o.optString("id").ifEmpty { uid() },
                paper = Paper.from(o.optJSONObject("paper"), def),
                strokes = strokes,
                images = objs(o.optJSONArray("images")),
                notes = objs(o.optJSONArray("notes")),
            )
        }

        private fun objs(a: JSONArray?): List<JSONObject> {
            if (a == null) return emptyList()
            return (0 until a.length()).mapNotNull { a.optJSONObject(it) }
        }
    }
}

/* ---------- 하루 ---------- */
class Day(val date: String, var pages: List<Page>, var updated: Long = 0L) {
    fun hasContent() = pages.any { it.hasContent() }

    fun toJson(): JSONObject = JSONObject().apply {
        put("date", date)
        put("pages", JSONArray().apply { pages.forEach { put(it.toJson()) } })
        put("updated", updated)
    }

    companion object {
        fun blank(date: String, paper: Paper) = Day(date, listOf(Page.blank(paper)))

        /** 잘못된 형식이면 null */
        fun from(o: JSONObject, def: Paper): Day? {
            val date = o.optString("date")
            if (!Dates.isValid(date)) return null
            val a = o.optJSONArray("pages") ?: return null
            val pages = (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Page.from(it, def) }
            return Day(date, pages.ifEmpty { listOf(Page.blank(def)) }, o.optLong("updated", 0L))
        }
    }
}
