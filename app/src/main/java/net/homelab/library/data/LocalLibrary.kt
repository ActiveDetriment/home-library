package net.homelab.library.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import kotlinx.coroutines.withContext
import net.homelab.library.reader.ComicDoc
import net.homelab.library.reader.Epub
import net.homelab.library.reader.Fb2Book
import net.homelab.library.reader.HtmlBook
import net.homelab.library.reader.TextBook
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

/** A saved place in a book. For PDFs [spine] is the page and [fraction] is 0. */
data class Bookmark(val spine: Int, val fraction: Float, val label: String, val at: Long) {
    fun toJson(): JSONObject = JSONObject().put("spine", spine).put("fraction", fraction.toDouble()).put("label", label).put("at", at)

    companion object {
        fun fromJson(o: JSONObject) = Bookmark(o.optInt("spine"), o.optDouble("fraction", 0.0).toFloat(), o.optString("label"), o.optLong("at"))
    }
}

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
    val bookmarks: List<Bookmark> = emptyList(),
    /** Imported from the phone's own storage (not from Kavita): never synced. */
    val local: Boolean = false,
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
        .put("bookmarks", JSONArray().also { a -> bookmarks.forEach { a.put(it.toJson()) } })
        .put("local", local)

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
            bookmarks = o.optJSONArray("bookmarks")?.let { a -> List(a.length()) { Bookmark.fromJson(a.getJSONObject(it)) } } ?: emptyList(),
            local = o.optBoolean("local"),
        )
    }
}

/** Download state shown on the book page. */
sealed class DlState {
    data class Running(val progress: Float, val forReading: Boolean) : DlState() // progress -1 = unknown size
    data class Failed(val message: String) : DlState()
}

/** A place books can be kept: the app's private storage, shared phone storage, or an SD card. */
data class StorageOption(val root: String, val label: String, val freeBytes: Long)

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

        /** Kavita's clock vs the phone's: ignore differences smaller than this. */
        private const val CLOCK_SLACK_MS = 2 * 60 * 1000L

        /** Formats only the server can convert (Calibre). */
        private val KINDLE_AND_OLD = listOf(
            ".mobi", ".azw", ".azw3", ".azw4", ".kf8", ".prc", ".pdb", ".lit", ".lrf",
            ".rtf", ".doc", ".docx", ".odt", ".chm", ".djvu", ".djv",
        )
    }

    private val appContext = context.applicationContext
    private val prefs = Prefs.get(appContext)

    /** Where downloaded books live; follows the "Where to save books" setting. */
    val booksDir: File get() = File(rootFor(prefs.storageRoot), "books").apply { mkdirs() }

    private fun rootFor(root: String): File {
        if (root.isBlank()) return appContext.filesDir
        val f = File(root)
        return if (f.exists() || f.mkdirs()) f else appContext.filesDir
    }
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
        temps.drop((prefs.onlineCopies - 1).coerceAtLeast(0)).filter { !it.pendingSync }.forEach { remove(it) }
    }

    /** Deletes every online (temporary) copy that has nothing left to sync. */
    fun clearOnline() {
        _books.value.filter { !it.saved && !it.pendingSync }.forEach { remove(it) }
    }

    fun savedBytes(): Long = _books.value.filter { it.saved }.sumOf { file(it).length() }
    fun onlineBytes(): Long = _books.value.filter { !it.saved }.sumOf { file(it).length() }

    // ------------------------------------------------------------------ storage location

    fun storageOptions(): List<StorageOption> {
        val out = mutableListOf(StorageOption("", "Phone (private to this app)", appContext.filesDir.usableSpace))
        appContext.getExternalFilesDirs(null).filterNotNull().forEach { d ->
            val removable = runCatching { Environment.isExternalStorageRemovable(d) }.getOrDefault(false)
            out += StorageOption(d.absolutePath, if (removable) "SD card" else "Phone (shared storage)", d.usableSpace)
        }
        return out
    }

    /** Moves every downloaded book to [newRoot], then switches the setting. */
    fun moveStorage(newRoot: String, onDone: (String) -> Unit) {
        scope.launch {
            val result = try {
                val from = booksDir
                val to = File(rootFor(newRoot), "books").apply { mkdirs() }
                if (from.canonicalPath == to.canonicalPath) "Already saving there." else {
                    val saved = _books.value.filter { it.saved }
                    val needed = saved.sumOf { File(from, it.fileName).length() }
                    if (needed > to.usableSpace) throw IllegalStateException("Not enough free space there.")
                    for (b in saved) {
                        val src = File(from, b.fileName)
                        if (src.exists()) src.copyTo(File(to, b.fileName), overwrite = true)
                    }
                    withContext(Dispatchers.Main) { prefs.storageRoot = newRoot }
                    for (b in saved) File(from, b.fileName).delete()
                    "Moved ${saved.size} books."
                }
            } catch (e: Exception) {
                "Couldn't move the books: ${e.message}"
            }
            withContext(Dispatchers.Main) { onDone(result) }
        }
    }

    // ------------------------------------------------------------------ phone files

    /**
     * Copies EPUB/PDF files chosen from the phone into the library (shown under
     * "Phone files"). Calls [onDone] with a short message for the user.
     */
    fun importFiles(uris: List<Uri>, onDone: (String) -> Unit) {
        scope.launch {
            var added = 0
            val problems = mutableListOf<String>()
            for (uri in uris) {
                try {
                    if (importOne(uri)) added++
                } catch (e: Exception) {
                    problems += (displayName(uri) ?: "a file") + ": " + (e.message ?: "couldn't be read")
                }
            }
            val msg = buildString {
                append(if (added == 1) "Added 1 book." else "Added $added books.")
                if (problems.isNotEmpty()) append(" Skipped: ").append(problems.joinToString("; "))
            }
            withContext(Dispatchers.Main) { onDone(msg) }
        }
    }

    private fun displayName(uri: Uri): String? = runCatching {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull() ?: uri.lastPathSegment

    private suspend fun importOne(uri: Uri): Boolean {
        val name = displayName(uri) ?: "book"
        val lower = name.lowercase()
        val mime = appContext.contentResolver.getType(uri) ?: ""
        val kind = when {
            lower.endsWith(".epub") || mime == "application/epub+zip" -> "epub"
            lower.endsWith(".pdf") || mime == "application/pdf" -> "pdf"
            lower.endsWith(".fb2") || lower.endsWith(".fb2.zip") || lower.endsWith(".fbz") || mime.contains("fictionbook") -> "fb2"
            lower.endsWith(".cbz") || lower.endsWith(".zip") || mime.contains("comicbook+zip") || mime == "application/x-cbz" -> "cbz"
            lower.endsWith(".cbr") || lower.endsWith(".rar") || mime.contains("comicbook-rar") || mime == "application/x-cbr" -> "cbr"
            lower.endsWith(".txt") || mime == "text/plain" -> "txt"
            lower.endsWith(".html") || lower.endsWith(".htm") || lower.endsWith(".xhtml") -> "html"
            KINDLE_AND_OLD.any { lower.endsWith(it) } -> throw IllegalArgumentException(
                "this format (${lower.substringAfterLast('.')}) can't be opened on the phone. " +
                    "Put it in the library's ebook folder instead and the server converts it automatically",
            )
            else -> throw IllegalArgumentException("not a book format the app knows")
        }
        // Stable negative id per file so importing the same file twice doesn't duplicate it.
        val id = -((name.hashCode().toLong() and 0x3fffffffL).toInt() + 1)
        if (find(id) != null) return false

        val raw = File(appContext.cacheDir, "import_$id").apply { delete() }
        appContext.contentResolver.openInputStream(uri)?.use { input -> raw.outputStream().use { input.copyTo(it) } }
            ?: throw IllegalStateException("couldn't be opened")

        val format = when (kind) { "pdf" -> "pdf"; "cbz" -> "cbz"; "cbr" -> "cbr"; else -> "epub" }
        val fileName = "local_${-id}.$format"
        val dest = File(booksDir, fileName)
        var title = name.substringBeforeLast('.').removeSuffix(".fb2").replace('_', ' ')
        var author = ""
        try {
            when (kind) {
                "txt" -> TextBook.convert(raw.readBytes(), title, dest)
                "html" -> HtmlBook.convert(raw.readBytes(), title, dest)
                "fb2" -> Fb2Book.convert(raw.readBytes(), title, dest).let { title = it.title; author = it.author }
                else -> raw.copyTo(dest, overwrite = true)
            }
        } finally {
            raw.delete()
        }

        val coverFile = cover(id)
        when (format) {
            "epub" -> {
                val dir = File(extractDir, id.toString())
                val epub = Epub.open(dest, dir)
                if (epub.title.isNotBlank()) title = epub.title
                if (epub.author.isNotBlank()) author = epub.author
                epub.cover?.let { File(dir, it) }?.takeIf { it.exists() }?.copyTo(coverFile, overwrite = true)
            }
            "pdf" -> runCatching { renderPdfCover(dest, coverFile) }
            else -> runCatching {
                val doc = ComicDoc(dest, rar = format == "cbr")
                try {
                    val bmp = doc.render(0, 400)
                    coverFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                } finally {
                    doc.close()
                }
            }.onFailure { if (it.message?.contains("RAR5") == true || it.message?.contains("No pictures") == true) { dest.delete(); throw it } }
        }
        val book = DownloadedBook(
            chapterId = id, volumeId = 0, seriesId = id, libraryId = 0,
            title = title, author = author, format = format, fileName = fileName,
            addedAt = System.currentTimeMillis(), saved = true, seriesName = title, local = true,
        )
        mutate { list -> list + book }
        return true
    }

    private fun renderPdfCover(pdf: File, out: File) {
        val pfd = ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)
        run {
            PdfRenderer(pfd).use { r -> // closes pfd too
                if (r.pageCount == 0) return
                val page = r.openPage(0)
                try {
                    val w = 400
                    val h = (w.toFloat() * page.height / page.width).toInt().coerceIn(1, 1200)
                    val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                    bmp.eraseColor(android.graphics.Color.WHITE)
                    page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                } finally {
                    page.close()
                }
            }
        }
    }

    // ------------------------------------------------------------------ progress sync

    /**
     * Before opening a book: if Kavita has a newer position (read on the website or
     * another device since), move to it. Offline = keep the phone's position.
     */
    fun reconcile(api: KavitaApi, book: DownloadedBook): Reconciled {
        if (book.local) return Reconciled(book, false)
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
        if (book.local) return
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
