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

/** A book saved on the phone. Position is chapter (spine) index + how far through it (0..1). */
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
    val spine: Int = 0, // EPUB chapter index, or PDF page index
    val fraction: Float = 0f, // position inside the EPUB chapter
    val progress: Float = 0f, // 0..1 through the whole book, for display
    val finished: Boolean = false,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("chapterId", chapterId).put("volumeId", volumeId).put("seriesId", seriesId)
        .put("libraryId", libraryId).put("title", title).put("author", author)
        .put("format", format).put("fileName", fileName).put("addedAt", addedAt)
        .put("lastOpened", lastOpened).put("spine", spine).put("fraction", fraction.toDouble())
        .put("progress", progress.toDouble()).put("finished", finished)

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
        )
    }
}

/** Download state shown on the book page. */
sealed class DlState {
    data class Running(val progress: Float) : DlState() // -1 = unknown size
    data class Failed(val message: String) : DlState()
}

/**
 * Everything saved on the phone: the book files, their covers, and an index (books.json).
 * A single shared instance so downloads keep going when you leave the book page.
 */
class LocalLibrary private constructor(context: Context) {

    companion object {
        @Volatile private var instance: LocalLibrary? = null
        fun get(context: Context): LocalLibrary =
            instance ?: synchronized(this) { instance ?: LocalLibrary(context).also { instance = it } }
    }

    private val appContext = context.applicationContext
    val booksDir = File(appContext.filesDir, "books").apply { mkdirs() }
    val coversDir = File(appContext.filesDir, "covers").apply { mkdirs() }
    val extractDir = File(appContext.filesDir, "extracted").apply { mkdirs() }
    private val indexFile = File(appContext.filesDir, "books.json")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _books = MutableStateFlow(load())
    val books: StateFlow<List<DownloadedBook>> = _books.asStateFlow()

    private val _downloads = MutableStateFlow<Map<Int, DlState>>(emptyMap())
    val downloads: StateFlow<Map<Int, DlState>> = _downloads.asStateFlow()

    fun find(chapterId: Int): DownloadedBook? = _books.value.firstOrNull { it.chapterId == chapterId }
    fun file(book: DownloadedBook) = File(booksDir, book.fileName)
    fun cover(seriesId: Int) = File(coversDir, "$seriesId.jpg")
    fun extracted(book: DownloadedBook) = File(extractDir, book.chapterId.toString())

    private fun load(): List<DownloadedBook> = try {
        if (!indexFile.exists()) emptyList() else {
            val arr = JSONArray(indexFile.readText())
            List(arr.length()) { DownloadedBook.fromJson(arr.getJSONObject(it)) }
                .filter { File(booksDir, it.fileName).exists() }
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

    fun startDownload(api: KavitaApi, entry: BookEntry, libraryId: Int, author: String) {
        if (_downloads.value[entry.chapterId] is DlState.Running) return
        _downloads.update { it + (entry.chapterId to DlState.Running(0f)) }
        scope.launch {
            try {
                val fileName = "${entry.chapterId}.${entry.format}"
                api.download(entry.chapterId, entry.bytes, File(booksDir, fileName)) { p ->
                    _downloads.update { it + (entry.chapterId to DlState.Running(p)) }
                }
                val coverFile = cover(entry.seriesId)
                if (!coverFile.exists()) {
                    api.fetchBytes(api.seriesCoverUrl(entry.seriesId))?.let { coverFile.writeBytes(it) }
                }
                // Pick up where they left off in Kavita's web reader, if anywhere.
                val serverPage = api.getProgress(entry.chapterId) ?: 0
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
                    spine = serverPage.coerceAtLeast(0),
                )
                mutate { list -> list.filter { it.chapterId != book.chapterId } + book }
                _downloads.update { it - entry.chapterId }
            } catch (e: Exception) {
                val msg = (e as? ApiException)?.message ?: "Download failed: ${e.message}"
                _downloads.update { it + (entry.chapterId to DlState.Failed(msg)) }
            }
        }
    }

    fun clearFailed(chapterId: Int) = _downloads.update { it - chapterId }

    /** Best-effort: tell Kavita where we are. Silently does nothing when offline. */
    fun syncProgress(api: KavitaApi, book: DownloadedBook, pageNum: Int) {
        scope.launch { runCatching { api.saveProgress(book, pageNum) } }
    }
}
