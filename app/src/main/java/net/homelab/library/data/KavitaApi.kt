package net.homelab.library.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

class ApiException(message: String, val code: Int = 0) : Exception(message)

/**
 * Talks to Kavita's REST API.
 *
 * Auth: every request carries the user's auth key in the x-api-key header (Kavita 0.8.9+)
 * and the login JWT as a Bearer token (older Kavita). If the server answers 401 we sign in
 * again with the saved username/password and retry once.
 */
class KavitaApi(private val prefs: Prefs) {

    companion object {
        val client: OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()

        private val quickClient: OkHttpClient = client.newBuilder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(5, TimeUnit.SECONDS)
            .build()

        private val JSON = "application/json; charset=utf-8".toMediaType()

        fun normalizeUrl(raw: String): String {
            var u = raw.trim().trimEnd('/')
            if (u.isEmpty()) return u
            if (!u.startsWith("http://") && !u.startsWith("https://")) u = "http://$u"
            return u
        }
    }

    private val base: String get() = normalizeUrl(prefs.serverUrl)

    // ---------------------------------------------------------------- auth

    /** Signs in. Saves the server, credentials and keys only if it works. */
    suspend fun login(serverUrl: String, username: String, password: String): LoginResult =
        withContext(Dispatchers.IO) {
            val url = normalizeUrl(serverUrl)
            val body = JSONObject().put("username", username).put("password", password).toString()
            val req = Request.Builder().url("$url/api/Account/login").post(body.toRequestBody(JSON)).build()
            val resp = try {
                client.newCall(req).execute()
            } catch (e: IOException) {
                throw ApiException("Can't reach the library at $url. Check Wi-Fi or Tailscale.")
            }
            resp.use {
                val text = it.body?.string() ?: ""
                when {
                    it.code == 401 -> throw ApiException("Wrong username or password.", 401)
                    !it.isSuccessful -> throw ApiException("The library said: ${it.code} ${text.take(120)}", it.code)
                }
                val result = try {
                    Parse.login(text)
                } catch (e: Exception) {
                    throw ApiException("That address answered, but it doesn't look like Kavita.")
                }
                prefs.serverUrl = url
                prefs.username = username
                prefs.password = password
                prefs.apiKey = result.apiKey
                prefs.token = result.token
                result
            }
        }

    private fun reLogin(): Boolean {
        if (prefs.username.isBlank() || prefs.password.isBlank()) return false
        val body = JSONObject().put("username", prefs.username).put("password", prefs.password).toString()
        val req = Request.Builder().url("$base/api/Account/login").post(body.toRequestBody(JSON)).build()
        return try {
            client.newCall(req).execute().use {
                if (!it.isSuccessful) return false
                val r = Parse.login(it.body?.string() ?: return false)
                prefs.apiKey = r.apiKey
                prefs.token = r.token
                true
            }
        } catch (e: Exception) {
            false
        }
    }

    private fun Request.Builder.auth(): Request.Builder {
        if (prefs.apiKey.isNotBlank()) header("x-api-key", prefs.apiKey)
        if (prefs.token.isNotBlank()) header("Authorization", "Bearer ${prefs.token}")
        return this
    }

    /** Runs a request with auth, re-signing-in once on 401. Caller must close the response. */
    private fun execute(build: () -> Request.Builder): Response {
        fun call(): Response = try {
            client.newCall(build().auth().build()).execute()
        } catch (e: IOException) {
            throw ApiException("Can't reach the library. Check Wi-Fi or Tailscale.")
        }
        val first = call()
        if (first.code != 401) return first
        first.close()
        if (!reLogin()) throw ApiException("The library didn't accept the saved sign-in. Sign in again in Settings.", 401)
        return call()
    }

    private fun getText(path: String): String = execute { Request.Builder().url("$base$path") }.use {
        if (!it.isSuccessful) throw ApiException("The library said: ${it.code}", it.code)
        it.body?.string() ?: ""
    }

    private fun postText(path: String, json: String): String =
        execute { Request.Builder().url("$base$path").post(json.toRequestBody(JSON)) }.use {
            if (!it.isSuccessful) throw ApiException("The library said: ${it.code}", it.code)
            it.body?.string() ?: ""
        }

    // ---------------------------------------------------------------- browsing

    suspend fun libraries(): List<Library> = withContext(Dispatchers.IO) {
        Parse.libraries(getText("/api/Library/libraries"))
    }

    /** Ebook series (EPUB/PDF only) matching [q]. [page] starts at 1. */
    suspend fun series(page: Int, pageSize: Int, q: SeriesQuery): List<SeriesItem> = seriesWithTotal(page, pageSize, q).first

    /** Like [series], plus Kavita's total number of matching books (from its Pagination header; -1 if unknown). */
    suspend fun seriesWithTotal(page: Int, pageSize: Int, q: SeriesQuery): Pair<List<SeriesItem>, Int> = withContext(Dispatchers.IO) {
        val body = withHidden(q).toFilterJson().toString().toRequestBody(JSON)
        execute { Request.Builder().url("$base/api/Series/all-v2?PageNumber=$page&PageSize=$pageSize").post(body) }.use {
            if (!it.isSuccessful) throw ApiException("The library said: ${it.code}", it.code)
            val total = runCatching { JSONObject(it.header("Pagination") ?: "").optInt("totalItems", -1) }.getOrDefault(-1)
            Parse.series(it.body?.string() ?: "[]") to total
        }
    }

    /** Kavita's "Want to Read" list, shown in the app as Favorites. */
    suspend fun favorites(page: Int, pageSize: Int): List<SeriesItem> = withContext(Dispatchers.IO) {
        Parse.series(postText("/api/want-to-read/v2?PageNumber=$page&PageSize=$pageSize", withHidden(SeriesQuery()).toFilterJson().toString()))
    }

    suspend fun isFavorite(seriesId: Int): Boolean = withContext(Dispatchers.IO) {
        getText("/api/want-to-read?seriesId=$seriesId").trim().equals("true", true)
    }

    suspend fun setFavorite(seriesId: Int, on: Boolean) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("seriesIds", JSONArray().put(seriesId)).toString()
        postText(if (on) "/api/want-to-read/add-series" else "/api/want-to-read/remove-series", body)
        Unit
    }

    suspend fun seriesInfo(seriesId: Int): SeriesInfo = withContext(Dispatchers.IO) {
        Parse.seriesInfo(getText("/api/Series/$seriesId"))
    }

    /** Average of everyone else's star ratings, 0..5 (0 = nobody else has rated it). */
    suspend fun averageRating(seriesId: Int): Float = withContext(Dispatchers.IO) {
        Parse.averageScore(getText("/api/Rating/overall-series?seriesId=$seriesId")) / 20f
    }

    suspend fun rate(seriesId: Int, stars: Float) = withContext(Dispatchers.IO) {
        val body = JSONObject().put("seriesId", seriesId).put("chapterId", JSONObject.NULL).put("userRating", stars.toDouble()).toString()
        postText("/api/Rating/series", body)
        Unit
    }

    suspend fun related(seriesId: Int): List<SeriesItem> = withContext(Dispatchers.IO) {
        Parse.related(getText("/api/Series/all-related?seriesId=$seriesId"))
            .filter { (it.format == KFormat.EPUB || it.format == KFormat.PDF) && it.libraryId !in prefs.hiddenLibraries }
    }

    /** Leaves out the libraries switched off in Settings. */
    private fun withHidden(q: SeriesQuery): SeriesQuery =
        if (prefs.hiddenLibraries.isEmpty()) q else q.copy(excludeLibraryIds = (q.excludeLibraryIds + prefs.hiddenLibraries).distinct())

    val hiddenLibraries: List<Int> get() = prefs.hiddenLibraries

    /** Kavita's own search: titles plus people (so "king" finds Stephen King). */
    suspend fun search(text: String): Pair<List<SeriesItem>, List<Person>> = withContext(Dispatchers.IO) {
        val q = java.net.URLEncoder.encode(text.trim(), "UTF-8")
        Parse.search(getText("/api/Search/search?queryString=$q&includeChapterAndFiles=false"))
    }

    /** Every author (writer) in the libraries this account can see, A-Z. */
    suspend fun authors(): List<Person> = withContext(Dispatchers.IO) {
        Parse.writers(JSONArray(getText("/api/Metadata/people-by-role?role=3"))).sortedBy { it.name.lowercase() }
    }

    suspend fun collections(): List<KCollection> = withContext(Dispatchers.IO) {
        Parse.collections(getText("/api/Collection"))
    }

    suspend fun genres(libraryIds: List<Int>): List<Tag> = withContext(Dispatchers.IO) {
        val q = if (libraryIds.isEmpty()) "" else "?libraryIds=" + libraryIds.joinToString(",")
        Parse.genres(getText("/api/Metadata/genres$q"))
    }

    suspend fun books(seriesId: Int, seriesName: String): List<BookEntry> = withContext(Dispatchers.IO) {
        Parse.books(getText("/api/Series/volumes?seriesId=$seriesId"), seriesId, seriesName)
    }

    suspend fun detail(seriesId: Int): SeriesDetail = withContext(Dispatchers.IO) {
        Parse.detail(getText("/api/Series/metadata?seriesId=$seriesId"))
    }

    fun seriesCoverUrl(seriesId: Int) = "$base/api/Image/series-cover?seriesId=$seriesId"

    /** Fetches raw bytes (covers) with auth. Returns null on any failure. */
    fun fetchBytes(url: String): ByteArray? = try {
        execute { Request.Builder().url(url) }.use { if (it.isSuccessful) it.body?.bytes() else null }
    } catch (e: Exception) {
        null
    }

    // ---------------------------------------------------------------- downloads

    /**
     * Downloads a book file to [dest] (via a temp file, so a cut-off download never
     * leaves a broken book). [onProgress] gets 0..1, or -1 if the size is unknown.
     */
    fun download(chapterId: Int, expectedBytes: Long, dest: File, onProgress: (Float) -> Unit) {
        val tmp = File(dest.parentFile, dest.name + ".part")
        execute { Request.Builder().url("$base/api/Download/chapter?chapterId=$chapterId") }.use { resp ->
            if (resp.code == 403) throw ApiException("This account isn't allowed to download. Ask whoever runs the library to turn on \"Download\" for you in Kavita.", 403)
            if (!resp.isSuccessful) throw ApiException("Download failed (${resp.code}).", resp.code)
            val body = resp.body ?: throw ApiException("Download failed (empty).")
            val total = body.contentLength().takeIf { it > 0 } ?: expectedBytes
            body.byteStream().use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastReport = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        if (done - lastReport > 256 * 1024) {
                            lastReport = done
                            onProgress(if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else -1f)
                        }
                    }
                }
            }
        }
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) throw ApiException("Couldn't save the book on this phone.")
    }

    // ---------------------------------------------------------------- reading progress

    /** Kavita's "page" for an EPUB is the chapter (spine) index; for a PDF it's the page. */
    fun saveProgress(book: DownloadedBook, pageNum: Int) {
        val body = JSONObject()
            .put("volumeId", book.volumeId)
            .put("chapterId", book.chapterId)
            .put("pageNum", pageNum)
            .put("seriesId", book.seriesId)
            .put("libraryId", book.libraryId)
            .put("bookScrollId", JSONObject.NULL)
            .toString()
        postText("/api/Reader/progress", body)
    }

    fun getProgress(chapterId: Int): Int? = try {
        Parse.progressPage(getText("/api/Reader/get-progress?chapterId=$chapterId"))
    } catch (e: Exception) {
        null
    }

    /**
     * Kavita's position for a chapter, or null if the server can't be reached quickly.
     * Uses short timeouts so opening a book while offline isn't held up.
     */
    fun serverProgress(chapterId: Int): ServerProgress? = try {
        val req = Request.Builder().url("$base/api/Reader/get-progress?chapterId=$chapterId").auth().build()
        quickClient.newCall(req).execute().use {
            if (it.isSuccessful) Parse.progress(it.body?.string() ?: "") else null
        }
    } catch (e: Exception) {
        null
    }
}
