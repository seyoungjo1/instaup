package kr.penmemo

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CodecTest {
    // 웹앱(pen-memo) 백업 파일 모양 그대로
    private val webBackup = """
    {"app":"penmemo","version":1,"exported":"2026-12-15T02:00:00.000Z","days":[
      {"date":"2026-12-15","updated":1765764000000,"pages":[
        {"id":"abc","paper":{"type":"grid","spacing":8,"line":"#a3a8b0","alpha":0.6,"color":"#fbf6e8","margin":false},
         "strokes":[{"k":"pen","c":"#1d4ed8","w":0.7,"p":[10,20,0.5,30.5,40,0.61]},
                    {"k":"hl","c":"#fde047","w":5,"p":[1,2,0.5,3,4,0.5]},
                    {"k":"pen","c":"#000000","w":0.5,"p":[0,0,0.55,10,10,0.55],"sh":1}],
         "images":[{"id":"i1","src":"data:image/webp;base64,AAAA","x":1,"y":2,"w":3,"h":4}],
         "notes":[{"id":"n1","x":10,"y":10,"w":360,"h":250,"text":"메모","color":"y"}]}]},
      {"date":"bad-date","pages":[]}
    ]}
    """.trimIndent()

    @Test fun parsesWebBackup() {
        val days = Store.parseBackup(webBackup, Paper())
        assertNotNull(days)
        assertEquals(1, days!!.size)
        val d = days[0]
        assertEquals("2026-12-15", d.date)
        val pg = d.pages[0]
        assertEquals("grid", pg.paper.type)
        assertEquals(8f, pg.paper.spacing)
        assertEquals(false, pg.paper.margin)
        assertEquals(3, pg.strokes.size)
        assertTrue(pg.strokes[1].isHl)
        assertTrue(pg.strokes[2].sh)
        assertEquals(30.5f, pg.strokes[0].p[3])
        assertEquals(1, pg.images.size)
        assertEquals(1, pg.notes.size)
        assertTrue(d.hasContent())
    }

    @Test fun roundTripKeepsEverything() {
        val d = Store.parseBackup(webBackup, Paper())!![0]
        val again = Day.from(JSONObject(d.toJson().toString()), Paper())!!
        val a = d.pages[0]; val b = again.pages[0]
        assertEquals(a.paper, b.paper)
        assertEquals(a.strokes.size, b.strokes.size)
        for (i in a.strokes.indices) {
            assertEquals(a.strokes[i].k, b.strokes[i].k)
            assertEquals(a.strokes[i].sh, b.strokes[i].sh)
            assertEquals(a.strokes[i].p.toList(), b.strokes[i].p.toList())
        }
        assertEquals("메모", b.notes[0].optString("text"))
        assertEquals(1765764000000L, again.updated)
    }

    @Test fun rejectsNonBackup() {
        assertNull(Store.parseBackup("hello", Paper()))
        assertEquals(0, Store.parseBackup("{\"days\":[]}", Paper())!!.size)
    }

    @Test fun emptyDayHasNoContent() {
        assertTrue(!Day.blank("2026-12-15", Paper()).hasContent())
    }

    @Test fun datesInKorean() {
        assertEquals("2026년 12월 15일 화요일", Dates.long("2026-12-15"))
        assertEquals("12월 14일 월요일", Dates.short("2026-12-14"))
        assertEquals("2027-01-01", Dates.add("2026-12-31", 1))
        assertEquals(2, Dates.sundayIndex(Dates.parse("2026-12-15")))
    }

    @Test fun colors() {
        assertEquals(0xFF1D4ED8.toInt(), parseHex("#1d4ed8"))
        assertTrue(isDark("#23262a"))
        assertEquals("#ececec", inkColor("#1f1f23", true))
        assertEquals("#1f1f23", inkColor("#1f1f23", false))
    }
}
