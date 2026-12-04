package net.homelab.library.data

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * A book file on the phone. [saved] = kept in My Books (downloaded); otherwise it's a
 * temporary copy used for reading online, cleaned up automatically.
 * Position is chapter (spine) index + how far through it (0..1); for PDFs spine = page.
 */
data class DownloadedBook(
    val chapterId: Int,
    val volumeId: Int,
    val seriesId: Int,
    val libraryId: Int,
    val title: String,
    val author: String,
    val format: String, // "epub" or "pdf"
    val fileName: String,
    val addedAt: Long,
    val lastOpened: Long = 0,
    val spine: Int = 0,
    val fraction: Float = 0f,
    val progress: Float = 0f,
    val finished: Boolean = false,
    val saved: Boolean = true,
    val pendingSync: Boolean = false,
    val seriesName: String = "",
    val totalPages: Int = 0, // EPUB chapters or PDF pages, filled in by the reader
) {
    /** The "page" Kavita should store: chapter/page index, or the total once finished. */
    val kavitaPage: Int get() = if (finished && totalPages > 0) totalPages else spine

    fun toJson(): JSONObject = JSONObject()
        .put("chapterId", chapterId).put("volumeId", volumeId).put("seriesId", seriesId)
        .put("libraryId", libraryId).put("title", title).put("author", author)
        .put("format", format).put("fileName", fileName).put("addedAt", addedAt)
        .put("lastOpened", lastOpened).put("spine", spine).put("fraction", fraction.toDouble())
        .put("progress", progress.toDouble()).put("finished", finished)
        .put("saved", saved).put("pendingSync", pendingSync).put("seriesName", seriesName).put("totalPages", totalPages)

    companion object {
        fun fromJson(o: JSONObject) = DownloadedBook(
            chapterId = o.getInt("chapterId"),
            volumeId = o.optInt("volumeId"),
            seriesId = o.optInt("seriesId"),
            libraryId = o.optInt("libraryId"),
            title = o.optString("title"),
            author = o.optString("author"),
            format = o.optString("format", "epub"),
            fileName = o.optString("fileName"),
            addedAt = o.optLong("addedAt"),
            lastOpened = o.optLong("lastOpened"),
            spine = o.optInt("spine"),
            fraction = o.optDouble("fraction", 0.0).toFloat(),
            progress = o.optDouble("progress", 0.0).toFloat(),
            finished = o.optBoolean("finished"),
            saved = o.optBoolean("saved", true),
            pendingSync = o.optBoolean("pendingSync"),
            seriesName = o.optString("seriesName"),
            totalPages = o.optInt("totalPages"),
        )
    }
}

/** Download state shown on the book page. */
sealed class DlState {
    data class Running(val progress: Float, val forReading: Boolean) : DlState() // progress -1 = unknown size
    data class Failed(val message: String) : DlState()
}

/** What the reader should do after checking Kavita's saved position. */
data class Reconciled(val book: DownloadedBook, val movedToServer: Boolean)

/**
 * Everything kept on the phone: book files, covers, and an index (books.json).
 * One shared instance so downloads keep going when you leave the book page.
 */
class LocalLibrary private constructor(context: Context) {

    companion object {
        @Volatile private var instance: LocalLibrary? = null
        fun get(context: Context): LocalLibrary =
            instance ?: synchronized(this) { instance ?: LocalLibrary(context).also { instance = it } }

        private const val KEEP_TEMP_BOOKS = 5

        /** Kavita's clock vs the phone's: ignore differences smaller than this. */
        private const val CLOCK_SLACK_MS = 2 * 60 * 1000L
    }

    private val appContext = context.applicationContext
    val booksDir = File(appContext.filesDir, "books").apply { mkdirs() }
    private val tempDir = File(appContext.filesDir, "online").apply { mkdirs() }
    val coversDir = File(appContext.filesDir, "covers").apply { mkdirs() }
    private val extractDir = File(appContext.filesDir, "extracted").apply { mkdirs() }
    private val indexFile = File(appContext.filesDir, "books.json")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _books = MutableStateFlow(load())
    /** Every book file on the phone, saved or temporary. */
    val books: StateFlow<List<DownloadedBook>> = _books.asStateFlow()

    private val _downloads = MutableStateFlow<Map<Int, DlState>>(emptyMap())
    val downloads: StateFlow<Map<Int, DlState>> = _downloads.asStateFlow()

    fun find(chapterId: Int): DownloadedBook? = _books.value.firstOrNull { it.chapterId == chapterId }
    fun file(book: DownloadedBook) = File(if (book.saved) booksDir else tempDir, book.fileName)
    fun cover(seriesId: Int) = File(coversDir, "$seriesId.jpg")
    fun extracted(book: DownloadedBook) = File(extractDir, book.chapterId.toString())

    private fun load(): List<DownloadedBook> = try {
        if (!indexFile.exists()) emptyList() else {
            val arr = JSONArray(indexFile.readText())
            List(arr.length()) { DownloadedBook.fromJson(arr.getJSONObject(it)) }
                .filter { File(if (it.saved) booksDir else tempDir, it.fileName).exists() }
        }
    } catch (e: Exception) {
        emptyList()
    }

    @Synchronized
    private fun save(list: List<DownloadedBook>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        val tmp = File(indexFile.parentFile, "books.json.tmp")
        tmp.writeText(arr.toString())
        tmp.renameTo(indexFile)
    }

    private fun mutate(change: (List<DownloadedBook>) -> List<DownloadedBook>) {
        _books.update(change)
        val snapshot = _books.value
        scope.launch { save(snapshot) }
    }

    fun update(book: DownloadedBook) = mutate { list -> list.map { if (it.chapterId == book.chapterId) book else it } }

    fun remove(book: DownloadedBook) {
        mutate { list -> list.filter { it.chapterId != book.chapterId } }
        scope.launch {
            file(book).delete()
            extracted(book).deleteRecursively()
            if (_books.value.none { it.seriesId == book.seriesId }) cover(book.seriesId).delete()
        }
    }

    /** Turns an online (temporary) copy into a kept download without fetching it again. */
    fun keep(book: DownloadedBook) {
        if (book.saved) return
        val from = File(tempDir, book.fileName)
        val to = File(booksDir, book.fileName)
        if (from.renameTo(to) || (from.exists() && runCatching { from.copyTo(to, true); from.delete() }.isSuccess)) {
            update(book.copy(saved = true, addedAt = System.currentTimeMillis()))
        }
    }

    /**
     * Fetches a book. [forReading] = true means "read online": a temporary copy that
     * doesn't appear in My Books. Either way the file ends up on the phone, so the reader
     * works the same and keeps working if the connection drops.
     */
    fun fetch(api: KavitaApi, entry: BookEntry, libraryId: Int, author: String, seriesName: String, forReading: Boolean) {
        val existing = find(entry.chapterId)
        if (existing != null) {
            if (!forReading) keep(existing)
            return
        }
        if (_downloads.value[entry.chapterId] is DlState.Running) return
        _downloads.update { it + (entry.chapterId to DlState.Running(0f, forReading)) }
        scope.launch {
            try {
                val fileName = "${entry.chapterId}.${entry.format}"
                val dir = if (forReading) tempDir else booksDir
                api.download(entry.chapterId, entry.bytes, File(dir, fileName)) { p ->
                    _downloads.update { it + (entry.chapterId to DlState.Running(p, forReading)) }
                }
                val coverFile = cover(entry.seriesId)
                if (!coverFile.exists()) {
                    api.fetchBytes(api.seriesCoverUrl(entry.seriesId))?.let { coverFile.writeBytes(it) }
                }
                // Start where Kavita says they are (web reader or another phone).
                val server = api.serverProgress(entry.chapterId)
                val book = DownloadedBook(
                    chapterId = entry.chapterId,
                    volumeId = entry.volumeId,
                    seriesId = entry.seriesId,
                    libraryId = libraryId,
                    title = entry.title,
                    author = author,
                    format = entry.format,
                    fileName = fileName,
                    addedAt = System.currentTimeMillis(),
                    lastOpened = server?.modifiedAt ?: 0,
                    spine = (server?.pageNum ?: 0).coerceAtLeast(0),
                    saved = !forReading,
                    seriesName = seriesName,
                )
                mutate { list -> list.filter { it.chapterId != book.chapterId } + book }
                _downloads.update { it - entry.chapterId }
                if (forReading) trimTemporary(keepChapter = entry.chapterId)
            } catch (e: Exception) {
                val msg = (e as? ApiException)?.message ?: "Download failed: ${e.message}"
                _downloads.update { it + (entry.chapterId to DlState.Failed(msg)) }
            }
        }
    }

    fun clearFailed(chapterId: Int) = _downloads.update { it - chapterId }

    /** Keeps only the most recent few online copies. */
    private fun trimTemporary(keepChapter: Int) {
        val temps = _books.value.filter { !it.saved && it.chapterId != keepChapter }
            .sortedByDescending { maxOf(it.lastOpened, it.addedAt) }
        temps.drop(KEEP_TEMP_BOOKS - 1).filter { !it.pendingSync }.forEach { remove(it) }
    }

    // ------------------------------------------------------------------ progress sync

    /**
     * Before opening a book: if Kavita has a newer position (read on the website or
     * another device since), move to it. Offline = keep the phone's position.
     */
    fun reconcile(api: KavitaApi, book: DownloadedBook): Reconciled {
        val server = api.serverProgress(book.chapterId) ?: return Reconciled(book, false)
        if (server.modifiedAt <= 0) return Reconciled(book, false)
        val serverIsNewer = server.modifiedAt > book.lastOpened + CLOCK_SLACK_MS
        if (!serverIsNewer || server.pageNum == book.spine || book.pendingSync) return Reconciled(book, false)
        val moved = book.copy(spine = server.pageNum.coerceAtLeast(0), fraction = 0f, finished = false, lastOpened = server.modifiedAt)
        update(moved)
        return Reconciled(moved, true)
    }

    /** Tells Kavita where we are. If offline, remembers to try again later. */
    fun syncProgress(api: KavitaApi, book: DownloadedBook) {
        scope.launch {
            val ok = runCatching { api.saveProgress(book, book.kavitaPage) }.isSuccess
            val current = find(book.chapterId) ?: return@launch
            if (current.pendingSync == ok) update(current.copy(pendingSync = !ok))
        }
    }

    /** Sends any positions saved while offline. Call when the app comes back to the foreground. */
    fun flushPending(api: KavitaApi) {
        _books.value.filter { it.pendingSync }.forEach { syncProgress(api, it) }
    }
}
