package kr.penmemo

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

enum class Tool { PEN, HL, ERASER }

class PenSlot(var c: String, var w: Float)

/** 도구·종이 기본값 (SharedPreferences 에 JSON 하나로 저장) */
class Settings(private val ctx: Context) {
    val pens = mutableListOf(
        PenSlot("#1f1f23", 0.5f), PenSlot("#1d4ed8", 0.5f), PenSlot("#dc2626", 0.7f), PenSlot("#15803d", 0.5f)
    )
    var activePen = 0
    var tool = Tool.PEN
    var hlColor = "#fde047"
    var hlWidth = 5f
    var eraserPartial = false
    var eraserSize = "m"
    var paper = Paper()
    var paperForNew = true
    var fingerDraw = false
    var lowLatency = true
    var shapeSnap = true

    val eraserPx: Float get() = when (eraserSize) { "s" -> 10f; "l" -> 32f; else -> 18f }

    private val prefs get() = ctx.getSharedPreferences("penmemo", Context.MODE_PRIVATE)

    fun load() {
        val s = prefs.getString("settings", null) ?: return
        runCatching {
            val o = JSONObject(s)
            o.optJSONArray("pens")?.let { a ->
                if (a.length() == 4) for (i in 0 until 4) a.optJSONObject(i)?.let {
                    pens[i] = PenSlot(it.optString("c", pens[i].c), it.optDouble("w", pens[i].w.toDouble()).toFloat())
                }
            }
            activePen = o.optInt("activePen", 0).coerceIn(0, 3)
            tool = runCatching { Tool.valueOf(o.optString("tool", "PEN")) }.getOrDefault(Tool.PEN)
            hlColor = o.optString("hlColor", hlColor)
            hlWidth = o.optDouble("hlWidth", hlWidth.toDouble()).toFloat()
            eraserPartial = o.optBoolean("eraserPartial", false)
            eraserSize = o.optString("eraserSize", "m")
            paper = Paper.from(o.optJSONObject("paper"), Paper())
            paperForNew = o.optBoolean("paperForNew", true)
            fingerDraw = o.optBoolean("fingerDraw", false)
            lowLatency = o.optBoolean("lowLatency", true)
            shapeSnap = o.optBoolean("shapeSnap", true)
        }
    }

    fun save() {
        val o = JSONObject().apply {
            put("pens", JSONArray().apply { pens.forEach { put(JSONObject().put("c", it.c).put("w", it.w.toDouble())) } })
            put("activePen", activePen); put("tool", tool.name)
            put("hlColor", hlColor); put("hlWidth", hlWidth.toDouble())
            put("eraserPartial", eraserPartial); put("eraserSize", eraserSize)
            put("paper", paper.toJson()); put("paperForNew", paperForNew)
            put("fingerDraw", fingerDraw); put("lowLatency", lowLatency); put("shapeSnap", shapeSnap)
        }
        prefs.edit().putString("settings", o.toString()).apply()
    }
}
