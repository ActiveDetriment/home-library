package net.homelab.library

import net.homelab.library.data.KavitaApi
import net.homelab.library.data.Parse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JSON shapes taken from Kavita 0.9.1's openapi.json. */
class ParseTest {

    @Test
    fun login() {
        val r = Parse.login("""{"id":1,"username":"vee","token":"jwt","refreshToken":"r","apiKey":"abc123","roles":["Pleb","Download"]}""")
        assertEquals("abc123", r.apiKey)
        assertEquals("jwt", r.token)
        assertTrue(r.canDownload)
        assertFalse(Parse.login("""{"apiKey":"k","token":"t","roles":["Pleb"]}""").canDownload)
        assertTrue(Parse.login("""{"apiKey":"k","token":"t","roles":["Admin"]}""").canDownload)
    }

    @Test
    fun seriesUsesLocalizedNameWhenPresent() {
        val s = Parse.series("""[{"id":5,"name":"Orig","localizedName":"Nice Name","libraryId":2,"format":3},
            {"id":6,"name":"Plain","localizedName":null,"libraryId":2,"format":4}]""")
        assertEquals(listOf("Nice Name", "Plain"), s.map { it.name })
        assertEquals(4, s[1].format)
    }

    @Test
    fun singleBookTakesSeriesName() {
        val json = """[{"id":10,"name":"-100000","chapters":[{"id":20,"title":"-100000","titleName":"","pages":12,"pagesRead":3,
            "files":[{"id":1,"format":3,"bytes":123456,"extension":".epub"}]}]}]"""
        val b = Parse.books(json, 7, "Halo: The Fall of Reach")
        assertEquals(1, b.size)
        assertEquals("Halo: The Fall of Reach", b[0].title)
        assertEquals("epub", b[0].format)
        assertEquals(20, b[0].chapterId)
        assertEquals(10, b[0].volumeId)
    }

    @Test
    fun multiBookSkipsNonEbooksAndNamesBadTitles() {
        val json = """[
          {"id":1,"name":"1","chapters":[{"id":11,"title":"1","titleName":"","files":[{"format":3,"bytes":1}]}]},
          {"id":2,"name":"2","chapters":[{"id":12,"title":"2","titleName":"The Second One","files":[{"format":4,"bytes":1}]}]},
          {"id":3,"name":"3","chapters":[{"id":13,"title":"3","titleName":"","files":[{"format":1,"bytes":1}]}]},
          {"id":4,"name":"4","chapters":[{"id":14,"title":"4","titleName":"","files":[{"format":3},{"format":3}]}]}
        ]"""
        val b = Parse.books(json, 9, "Saga")
        assertEquals(listOf(11, 12), b.map { it.chapterId })
        assertEquals("Saga – Book 1", b[0].title)
        assertEquals("The Second One", b[1].title)
        assertEquals("pdf", b[1].format)
    }

    @Test
    fun detailStripsHtml() {
        val d = Parse.detail("""{"summary":"<p>Line one</p><p>Two &amp; three</p>","writers":[{"name":"A"},{"name":"B"}]}""")
        assertEquals("Line one\nTwo & three", d.summary)
        assertEquals(listOf("A", "B"), d.authors)
        assertEquals("", Parse.detail("""{"summary":null,"writers":null}""").summary)
    }

    @Test
    fun progress() {
        assertEquals(4, Parse.progressPage("""{"pageNum":4,"chapterId":1}"""))
        assertNull(Parse.progressPage(""))
    }

    @Test
    fun urlNormalising() {
        assertEquals("http://192.168.1.20:5000", KavitaApi.normalizeUrl(" 192.168.1.20:5000/ "))
        assertEquals("https://x.ts.net", KavitaApi.normalizeUrl("https://x.ts.net"))
    }
}
