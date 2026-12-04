package net.homelab.library.data

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

data class Library(val id: Int, val name: String, val type: Int)

data class SeriesItem(
    val id: Int,
    val name: String,
    val libraryId: Int,
    val format: Int,
    val pages: Int = 0,
    val pagesRead: Int = 0,
) {
    val percentRead: Int get() = if (pages <= 0) 0 else ((pagesRead * 100f) / pages).toInt().coerceIn(0, 100)
}

/** One downloadable book (a Kavita chapter that is a single EPUB or PDF file). */
data class BookEntry(
    val chapterId: Int,
    val volumeId: Int,
    val seriesId: Int,
    val title: String,
    val format: String, // "epub" or "pdf"
    val bytes: Long,
    val pages: Int,
    val pagesRead: Int,
    /** Position in the series ("1", "2", "2.5"), or "" if Kavita has none. */
    val number: String = "",
) {
    val finished: Boolean get() = pages > 0 && pagesRead >= pages
    val percentRead: Int get() = if (pages <= 0) 0 else ((pagesRead * 100f) / pages).toInt().coerceIn(0, 100)
}

data class Person(val id: Int, val name: String)
data class Tag(val id: Int, val title: String)

data class SeriesDetail(
    val summary: String,
    val writers: List<Person>,
    val genres: List<Tag>,
    val tags: List<Tag>,
    val publishers: List<String>,
    val releaseYear: Int,
    val language: String,
    val ageRating: Int,
) {
    val authors: List<String> get() = writers.map { it.name }
}

/** Per-user numbers for a series from /api/Series/{id}. */
data class SeriesInfo(
    val pages: Int,
    val pagesRead: Int,
    val userRating: Float,
    val hasUserRated: Boolean,
    val avgHoursToRead: Float,
    val wordCount: Long,
) {
    val percentRead: Int get() = if (pages <= 0) 0 else ((pagesRead * 100f) / pages).toInt().coerceIn(0, 100)
}

data class KCollection(val id: Int, val title: String, val itemCount: Int)

/** Kavita's saved reading position for a chapter. [modifiedAt] is epoch millis (0 = never read). */
data class ServerProgress(val pageNum: Int, val modifiedAt: Long)

data class LoginResult(val token: String, val apiKey: String, val roles: List<String>, val username: String) {
    val canDownload: Boolean get() = roles.any { it.equals("Download", true) || it.equals("Admin", true) }
}

/** Kavita MangaFormat values. */
object KFormat {
    const val EPUB = 3
    const val PDF = 4
}

object AgeRatings {
    fun label(v: Int): String? = when (v) {
        2 -> "Early Childhood"
        3 -> "Everyone"
        4 -> "G"
        5 -> "Everyone 10+"
        6 -> "PG"
        7 -> "Kids to Adults"
        8 -> "Teen"
        9 -> "MA15+"
        10 -> "Mature 17+"
        11 -> "M"
        12 -> "R18+"
        13 -> "Adults Only 18+"
        14 -> "X18+"
        else -> null
    }
}

/**
 * Pure JSON -> model parsing, kept apart from networking so it can be unit tested.
 */
object Parse {

    fun login(json: String): LoginResult {
        val o = JSONObject(json)
        val roles = o.optJSONArray("roles")?.let { arr -> List(arr.length()) { arr.optString(it) } } ?: emptyList()
        return LoginResult(
            token = o.str("token"),
            apiKey = o.str("apiKey"),
            roles = roles,
            username = o.str("username"),
        )
    }

    fun libraries(json: String): List<Library> {
        val arr = JSONArray(json)
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Library(o.optInt("id"), o.str("name"), o.optInt("type"))
        }
    }

    fun seriesItem(o: JSONObject): SeriesItem {
        val name = o.str("localizedName").ifBlank { o.str("name") }
        return SeriesItem(
            id = o.optInt("id"),
            name = name,
            libraryId = o.optInt("libraryId"),
            format = o.optInt("format"),
            pages = o.optInt("pages"),
            pagesRead = o.optInt("pagesRead"),
        )
    }

    fun series(json: String): List<SeriesItem> {
        val arr = JSONArray(json)
        return List(arr.length()) { i -> seriesItem(arr.getJSONObject(i)) }
    }

    fun seriesInfo(json: String): SeriesInfo {
        val o = JSONObject(json)
        return SeriesInfo(
            pages = o.optInt("pages"),
            pagesRead = o.optInt("pagesRead"),
            userRating = o.optDouble("userRating", 0.0).toFloat(),
            hasUserRated = o.optBoolean("hasUserRated"),
            avgHoursToRead = o.optDouble("avgHoursToRead", 0.0).toFloat(),
            wordCount = o.optLong("wordCount"),
        )
    }

    /**
     * Turns the /api/Series/volumes response into a flat list of readable books.
     * Only chapters that are exactly one EPUB or PDF file are kept (those download as the
     * raw file; anything else would arrive as a zip).
     */
    fun books(json: String, seriesId: Int, seriesName: String): List<BookEntry> {
        val vols = JSONArray(json)
        data class Found(val entry: BookEntry, val order: Double)
        val out = mutableListOf<Found>()
        for (v in 0 until vols.length()) {
            val vol = vols.getJSONObject(v)
            val volName = vol.str("name")
            // Kavita uses -100000 (or similar) for books with no volume number.
            val volNum = vol.optDouble("minNumber", Double.NaN).takeIf { !it.isNaN() && it > -1000 && it != 0.0 }
                ?: volName.toDoubleOrNull()?.takeIf { it > 0 }
            val chapters = vol.optJSONArray("chapters") ?: continue
            for (c in 0 until chapters.length()) {
                val ch = chapters.getJSONObject(c)
                val files = ch.optJSONArray("files") ?: continue
                if (files.length() != 1) continue
                val f = files.getJSONObject(0)
                val format = when (f.optInt("format", -1)) {
                    KFormat.EPUB -> "epub"
                    KFormat.PDF -> "pdf"
                    else -> continue
                }
                val chapTitle = ch.str("titleName").ifBlank { ch.str("title") }
                out += Found(
                    BookEntry(
                        chapterId = ch.optInt("id"),
                        volumeId = vol.optInt("id"),
                        seriesId = seriesId,
                        title = chapTitle.ifBlank { volName },
                        format = format,
                        bytes = f.optLong("bytes"),
                        pages = ch.optInt("pages"),
                        pagesRead = ch.optInt("pagesRead"),
                        number = volNum?.let { formatNumber(it) } ?: "",
                    ),
                    volNum ?: Double.MAX_VALUE,
                )
            }
        }
        // Series order: by book number, unnumbered ones last.
        val sorted = out.sortedBy { it.order }.map { it.entry }
        // A single book just uses the series name. Several books keep their own titles,
        // falling back to "Book N" when Kavita has nothing useful (e.g. "-100000").
        if (sorted.size == 1) return listOf(sorted[0].copy(title = seriesName))
        return sorted.mapIndexed { i, b ->
            val bad = b.title.isBlank() || b.title.startsWith("-") || b.title.all { it.isDigit() || it == '.' }
            val n = b.number.ifBlank { (i + 1).toString() }
            b.copy(title = if (bad) "$seriesName – Book $n" else b.title, number = n)
        }
    }

    private fun formatNumber(d: Double): String =
        if (d == Math.floor(d)) d.toLong().toString() else d.toString()

    fun detail(json: String): SeriesDetail {
        val o = JSONObject(json)
        fun people(key: String): List<Person> {
            val a = o.optJSONArray(key) ?: return emptyList()
            return List(a.length()) { i ->
                val p = a.optJSONObject(i)
                Person(p?.optInt("id") ?: 0, p?.str("name") ?: "")
            }.filter { it.name.isNotBlank() }
        }
        fun tags(key: String): List<Tag> {
            val a = o.optJSONArray(key) ?: return emptyList()
            return List(a.length()) { i ->
                val t = a.optJSONObject(i)
                Tag(t?.optInt("id") ?: 0, t?.str("title") ?: "")
            }.filter { it.title.isNotBlank() }
        }
        return SeriesDetail(
            summary = stripHtml(o.str("summary")),
            writers = people("writers"),
            genres = tags("genres"),
            tags = tags("tags"),
            publishers = people("publishers").map { it.name },
            releaseYear = o.optInt("releaseYear"),
            language = o.str("language"),
            ageRating = o.optInt("ageRating"),
        )
    }

    fun related(json: String): List<SeriesItem> {
        val o = JSONObject(json)
        val keys = listOf(
            "parent", "prequels", "sequels", "contains", "sideStories", "spinOffs",
            "others", "editions", "alternativeVersions", "alternativeSettings",
        )
        val out = LinkedHashMap<Int, SeriesItem>()
        for (k in keys) {
            val a = o.optJSONArray(k) ?: continue
            for (i in 0 until a.length()) {
                val s = seriesItem(a.getJSONObject(i))
                out.putIfAbsent(s.id, s)
            }
        }
        return out.values.toList()
    }

    fun collections(json: String): List<KCollection> {
        val a = JSONArray(json)
        return List(a.length()) { i ->
            val o = a.getJSONObject(i)
            KCollection(o.optInt("id"), o.str("title"), o.optInt("itemCount"))
        }.filter { it.title.isNotBlank() }
    }

    fun genres(json: String): List<Tag> {
        val a = JSONArray(json)
        return List(a.length()) { i ->
            val o = a.getJSONObject(i)
            Tag(o.optInt("id"), o.str("title"))
        }.filter { it.title.isNotBlank() }.sortedBy { it.title.lowercase() }
    }

    /** Writers from a list of PersonDto (people-by-role, or the persons part of a search). */
    fun writers(arr: JSONArray?): List<Person> {
        if (arr == null) return emptyList()
        return List(arr.length()) { i -> arr.optJSONObject(i) }
            .filterNotNull()
            .filter { o ->
                val roles = o.optJSONArray("roles")
                roles == null || roles.length() == 0 || (0 until roles.length()).any { roles.optInt(it) == 3 }
            }
            .map { Person(it.optInt("id"), it.str("name")) }
            .filter { it.name.isNotBlank() }
            .distinctBy { it.id }
    }

    /** /api/Search/search: matching ebook series and matching authors. */
    fun search(json: String): Pair<List<SeriesItem>, List<Person>> {
        val o = JSONObject(json)
        val sa = o.optJSONArray("series")
        val series = if (sa == null) emptyList() else List(sa.length()) { i ->
            val s = sa.getJSONObject(i)
            SeriesItem(
                id = s.optInt("seriesId"),
                name = s.str("localizedName").ifBlank { s.str("name") },
                libraryId = s.optInt("libraryId"),
                format = s.optInt("format"),
            )
        }.filter { it.format == KFormat.EPUB || it.format == KFormat.PDF }
        return series to writers(o.optJSONArray("persons"))
    }

    /** /api/Rating/overall-series: averageScore is 0..100 (stars x 20); 0 means no other ratings. */
    fun averageScore(json: String): Int = JSONObject(json).optInt("averageScore")

    fun progressPage(json: String): Int? = progress(json)?.pageNum

    fun progress(json: String): ServerProgress? {
        if (json.isBlank()) return null
        val o = JSONObject(json)
        if (!o.has("pageNum")) return null
        return ServerProgress(o.optInt("pageNum"), parseUtc(o.str("lastModifiedUtc")))
    }

    /** .NET UTC dates sometimes come without a "Z". Year-1 dates mean "never". */
    fun parseUtc(s: String): Long {
        if (s.isBlank() || s.startsWith("0001")) return 0
        return try {
            if (s.endsWith("Z") || s.contains('+')) Instant.parse(s.replace(Regex("\\+00:00$"), "Z")).toEpochMilli()
            else LocalDateTime.parse(s).toInstant(ZoneOffset.UTC).toEpochMilli()
        } catch (e: Exception) {
            0
        }
    }

    fun stripHtml(s: String): String =
        s.replace(Regex("(?i)<br\\s*/?>|</p>"), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()

    /** org.json's optString returns the text "null" for JSON nulls; we want "". */
    private fun JSONObject.str(key: String): String =
        if (isNull(key)) "" else optString(key, "")
}
