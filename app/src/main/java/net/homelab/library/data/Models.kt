package net.homelab.library.data

import org.json.JSONArray
import org.json.JSONObject

data class Library(val id: Int, val name: String, val type: Int)

data class SeriesItem(val id: Int, val name: String, val libraryId: Int, val format: Int)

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
)

data class SeriesDetail(val summary: String, val authors: List<String>)

data class LoginResult(val token: String, val apiKey: String, val roles: List<String>, val username: String) {
    val canDownload: Boolean get() = roles.any { it.equals("Download", true) || it.equals("Admin", true) }
}

/** Kavita MangaFormat values. */
object KFormat {
    const val EPUB = 3
    const val PDF = 4
}

/**
 * Pure JSON -> model parsing, kept apart from networking so it can be unit tested.
 */
object Parse {

    fun login(json: String): LoginResult {
        val o = JSONObject(json)
        val roles = o.optJSONArray("roles")?.let { arr -> List(arr.length()) { arr.optString(it) } } ?: emptyList()
        return LoginResult(
            token = o.optStringOrEmpty("token"),
            apiKey = o.optStringOrEmpty("apiKey"),
            roles = roles,
            username = o.optStringOrEmpty("username"),
        )
    }

    fun libraries(json: String): List<Library> {
        val arr = JSONArray(json)
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            Library(o.optInt("id"), o.optStringOrEmpty("name"), o.optInt("type"))
        }
    }

    fun series(json: String): List<SeriesItem> {
        val arr = JSONArray(json)
        return List(arr.length()) { i ->
            val o = arr.getJSONObject(i)
            val name = o.optStringOrEmpty("localizedName").ifBlank { o.optStringOrEmpty("name") }
            SeriesItem(o.optInt("id"), name, o.optInt("libraryId"), o.optInt("format"))
        }
    }

    /**
     * Turns the /api/Series/volumes response into a flat list of readable books.
     * Only chapters that are exactly one EPUB or PDF file are kept (those download as the
     * raw file; anything else would arrive as a zip).
     */
    fun books(json: String, seriesId: Int, seriesName: String): List<BookEntry> {
        val vols = JSONArray(json)
        val out = mutableListOf<BookEntry>()
        for (v in 0 until vols.length()) {
            val vol = vols.getJSONObject(v)
            val volName = vol.optStringOrEmpty("name")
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
                val chapTitle = ch.optStringOrEmpty("titleName").ifBlank { ch.optStringOrEmpty("title") }
                out += BookEntry(
                    chapterId = ch.optInt("id"),
                    volumeId = vol.optInt("id"),
                    seriesId = seriesId,
                    title = chapTitle,
                    format = format,
                    bytes = f.optLong("bytes"),
                    pages = ch.optInt("pages"),
                    pagesRead = ch.optInt("pagesRead"),
                ).let { it.copy(title = it.title.ifBlank { volName }) }
            }
        }
        // A single book just uses the series name. Several books keep their own titles,
        // falling back to "Book N" when Kavita has nothing useful (e.g. "-100000").
        if (out.size == 1) return listOf(out[0].copy(title = seriesName))
        return out.mapIndexed { i, b ->
            val bad = b.title.isBlank() || b.title.startsWith("-") || b.title == "0" || b.title.all { it.isDigit() || it == '.' }
            b.copy(title = if (bad) "$seriesName – Book ${i + 1}" else b.title)
        }
    }

    fun detail(json: String): SeriesDetail {
        val o = JSONObject(json)
        val writers = o.optJSONArray("writers")
        val authors = if (writers == null) emptyList() else List(writers.length()) { i ->
            writers.optJSONObject(i)?.optStringOrEmpty("name") ?: ""
        }.filter { it.isNotBlank() }
        return SeriesDetail(stripHtml(o.optStringOrEmpty("summary")), authors)
    }

    fun progressPage(json: String): Int? {
        if (json.isBlank()) return null
        val o = JSONObject(json)
        if (!o.has("pageNum")) return null
        return o.optInt("pageNum")
    }

    fun stripHtml(s: String): String =
        s.replace(Regex("(?i)<br\\s*/?>|</p>"), "\n")
            .replace(Regex("<[^>]+>"), "")
            .replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'")
            .replace("&lt;", "<").replace("&gt;", ">").replace("&nbsp;", " ")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()

    /** org.json's optString returns the text "null" for JSON nulls; we want "". */
    private fun JSONObject.optStringOrEmpty(key: String): String =
        if (isNull(key)) "" else optString(key, "")
}
