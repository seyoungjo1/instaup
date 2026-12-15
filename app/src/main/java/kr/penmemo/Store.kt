package kr.penmemo

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.util.TreeMap

/**
 * 날짜별 메모 저장: files/days/YYYY-MM-DD.json (웹앱 백업과 같은 형식),
 * 썸네일 files/thumbs/YYYY-MM-DD.jpg, 목록 files/index.json.
 */
class Store(root: File) {
    data class Meta(val date: String, val pages: Int, val updated: Long)

    private val daysDir = File(root, "days").apply { mkdirs() }
    val thumbDir = File(root, "thumbs").apply { mkdirs() }
    private val indexFile = File(root, "index.json")
    private val index = TreeMap<String, Meta>()

    init {
        synchronized(this) { loadIndex() }
    }

    private fun dayFile(date: String) = File(daysDir, "$date.json")
    fun thumbFile(date: String) = File(thumbDir, "$date.jpg")

    private fun loadIndex() {
        index.clear()
        val ok = runCatching {
            val o = JSONObject(indexFile.readText())
            for (k in o.keys()) {
                val m = o.getJSONObject(k)
                if (dayFile(k).exists()) index[k] = Meta(k, m.optInt("pages", 1), m.optLong("updated"))
            }
        }.isSuccess
        if (!ok || index.size != (daysDir.list()?.count { it.endsWith(".json") } ?: 0)) rebuildIndex()
    }

    private fun rebuildIndex() {
        index.clear()
        daysDir.listFiles()?.filter { it.name.endsWith(".json") }?.forEach { f ->
            runCatching {
                val o = JSONObject(f.readText())
                val d = o.optString("date")
                if (Dates.isValid(d)) index[d] = Meta(d, o.optJSONArray("pages")?.length() ?: 1, o.optLong("updated"))
            }
        }
        writeIndex()
    }

    private fun writeIndex() {
        val o = JSONObject()
        for (m in index.values) o.put(m.date, JSONObject().put("pages", m.pages).put("updated", m.updated))
        atomicWrite(indexFile, o.toString())
    }

    @Synchronized fun metas(): List<Meta> = index.values.toList()
    @Synchronized fun has(date: String) = index.containsKey(date)
    @Synchronized fun dates(): Set<String> = index.keys.toSet()

    fun load(date: String, def: Paper): Day? = runCatching {
        val f = dayFile(date)
        if (!f.exists()) null else Day.from(JSONObject(f.readText()), def)
    }.getOrNull()

    /** 내용이 있는 날은 저장, 없는 날은 지움 */
    @Synchronized fun save(date: String, json: String, pages: Int, updated: Long) {
        atomicWrite(dayFile(date), json)
        index[date] = Meta(date, pages, updated)
        writeIndex()
    }

    @Synchronized fun delete(date: String) {
        dayFile(date).delete()
        thumbFile(date).delete()
        if (index.remove(date) != null) writeIndex()
    }

    /** 웹앱과 같은 백업 형식: {"app":"penmemo","version":1,"exported":..., "days":[...]} */
    @Synchronized fun exportTo(out: OutputStream): Int {
        val w = out.bufferedWriter(Charsets.UTF_8)
        w.write("{\"app\":\"penmemo\",\"version\":1,\"exported\":")
        w.write(JSONObject.quote(java.time.Instant.now().toString()))
        w.write(",\"days\":[")
        var n = 0
        for (m in index.values) {
            val txt = runCatching { dayFile(m.date).readText() }.getOrNull() ?: continue
            if (n > 0) w.write(",")
            w.write(txt); n++
        }
        w.write("]}")
        w.flush()
        return n
    }

    companion object {
        /** 백업 파일 글 → 날짜별 메모(형식이 틀리면 null) */
        fun parseBackup(text: String, def: Paper): List<Day>? {
            val arr: JSONArray = runCatching {
                val t = text.trimStart()
                if (t.startsWith("[")) JSONArray(t) else JSONObject(t).getJSONArray("days")
            }.getOrNull() ?: return null
            return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.mapNotNull { Day.from(it, def) }
        }

        fun atomicWrite(f: File, text: String) {
            val tmp = File(f.parentFile, f.name + ".tmp")
            tmp.writeText(text, Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                f.delete()
                if (!tmp.renameTo(f)) { f.writeText(text, Charsets.UTF_8); tmp.delete() }
            }
        }
    }
}
