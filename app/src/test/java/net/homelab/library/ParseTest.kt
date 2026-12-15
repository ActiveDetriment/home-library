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

class ParseV2Test {

    @Test
    fun detailWithPeopleGenresAndFacts() {
        val d = Parse.detail(
            """{"summary":"Hi","writers":[{"id":3,"name":"Eric Nylund"}],"genres":[{"id":9,"title":"Sci-Fi"}],
               "tags":[{"id":1,"title":"Halo"}],"publishers":[{"id":4,"name":"Tor"}],"releaseYear":2001,
               "language":"en","ageRating":8}""",
        )
        assertEquals(listOf(net.homelab.library.data.Person(3, "Eric Nylund")), d.writers)
        assertEquals("Sci-Fi", d.genres[0].title)
        assertEquals(listOf("Tor"), d.publishers)
        assertEquals(2001, d.releaseYear)
        assertEquals("Teen", net.homelab.library.data.AgeRatings.label(d.ageRating))
    }

    @Test
    fun seriesInfoAndPercent() {
        val i = Parse.seriesInfo("""{"pages":200,"pagesRead":50,"userRating":4.5,"hasUserRated":true,"avgHoursToRead":7.2,"wordCount":90000}""")
        assertEquals(25, i.percentRead)
        assertEquals(4.5f, i.userRating, 0.001f)
        assertTrue(i.hasUserRated)
    }

    @Test
    fun relatedIsDeduplicatedAcrossKinds() {
        val r = Parse.related("""{"sourceSeriesId":1,"prequels":[{"id":2,"name":"A","format":3}],
            "sequels":[{"id":3,"name":"B","format":3},{"id":2,"name":"A","format":3}],"others":null}""")
        assertEquals(listOf(2, 3), r.map { it.id })
    }

    @Test
    fun progressTimestamps() {
        val withZ = Parse.progress("""{"pageNum":7,"lastModifiedUtc":"2026-12-04T14:03:05.1234567Z"}""")!!
        assertEquals(7, withZ.pageNum)
        assertEquals(java.time.Instant.parse("2026-12-04T14:03:05.1234567Z").toEpochMilli(), withZ.modifiedAt)
        val noZ = Parse.progress("""{"pageNum":1,"lastModifiedUtc":"2026-12-04T14:03:05"}""")!!
        assertEquals(java.time.Instant.parse("2026-12-04T14:03:05Z").toEpochMilli(), noZ.modifiedAt)
        assertEquals(0L, Parse.progress("""{"pageNum":0,"lastModifiedUtc":"0001-01-01T00:00:00"}""")!!.modifiedAt)
    }

    @Test
    fun averageScoreIsOutOf100() {
        assertEquals(84, Parse.averageScore("""{"averageScore":84,"provider":0}"""))
    }

    @Test
    fun queryBuildsKavitaFilter() {
        val f = net.homelab.library.data.SeriesQuery(
            text = "halo", libraryIds = listOf(1, 4), writerId = 3, onlyStarted = true,
            sort = net.homelab.library.data.SeriesQuery.Sort.LastRead,
        ).toFilterJson()
        val st = f.getJSONArray("statements")
        val fields = (0 until st.length()).map { st.getJSONObject(it).getInt("field") }
        assertEquals(listOf(21, 1, 19, 17, 20), fields)
        assertEquals("1,4", st.getJSONObject(2).getString("value"))
        assertEquals(7, f.getJSONObject("sortOptions").getInt("sortField"))
        assertFalse(f.getJSONObject("sortOptions").getBoolean("isAscending"))
    }
}

class SeriesOrderTest {
    @Test
    fun booksSortedByNumberWithTitles() {
        val json = """[
          {"id":2,"name":"2","minNumber":2,"chapters":[{"id":22,"titleName":"Morning Star","pages":40,"pagesRead":0,"files":[{"format":3}]}]},
          {"id":1,"name":"1","minNumber":1,"chapters":[{"id":21,"titleName":"Red Rising","pages":30,"pagesRead":30,"files":[{"format":3}]}]},
          {"id":3,"name":"1.5","minNumber":1.5,"chapters":[{"id":23,"titleName":"Golden Son","pages":35,"pagesRead":10,"files":[{"format":3}]}]}
        ]"""
        val b = Parse.books(json, 1, "Red Rising")
        assertEquals(listOf(21, 23, 22), b.map { it.chapterId })
        assertEquals(listOf("1", "1.5", "2"), b.map { it.number })
        assertEquals(listOf("Red Rising", "Golden Son", "Morning Star"), b.map { it.title })
        assertTrue(b[0].finished)
        assertEquals(28, b[1].percentRead)
    }
}

class SearchParseTest {
    @Test
    fun searchKeepsEbooksAndWriters() {
        val (series, people) = Parse.search("""{"series":[
            {"seriesId":5,"name":"It","localizedName":"","libraryId":2,"format":3},
            {"seriesId":6,"name":"Some Comic","libraryId":3,"format":1}],
          "persons":[{"id":9,"name":"Stephen King","roles":[3]},{"id":10,"name":"Scribner","roles":[10]},{"id":11,"name":"Owen King","roles":[]}]}""")
        assertEquals(listOf(5), series.map { it.id })
        assertEquals(listOf("Stephen King", "Owen King"), people.map { it.name })
    }

    @Test
    fun severalWritersInOneFilter() {
        val f = net.homelab.library.data.SeriesQuery(writerIds = listOf(9, 11)).toFilterJson()
        val st = f.getJSONArray("statements")
        assertEquals("9,11", st.getJSONObject(1).getString("value"))
        assertEquals(17, st.getJSONObject(1).getInt("field"))
    }
}

class HiddenLibraryTest {
    @Test
    fun excludedLibrariesUseNotContains() {
        val f = net.homelab.library.data.SeriesQuery(excludeLibraryIds = listOf(5, 7)).toFilterJson()
        val st = f.getJSONArray("statements")
        val lib = (0 until st.length()).map { st.getJSONObject(it) }.first { it.getInt("field") == 19 }
        assertEquals(8, lib.getInt("comparison"))
        assertEquals("5,7", lib.getString("value"))
    }
}
