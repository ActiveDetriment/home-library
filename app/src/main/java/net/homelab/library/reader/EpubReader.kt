package net.homelab.library.reader

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.View
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebViewAssetLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import net.homelab.library.data.Bookmark
import net.homelab.library.data.DownloadedBook
import net.homelab.library.data.KavitaApi
import net.homelab.library.data.LocalLibrary
import net.homelab.library.data.Prefs
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/**
 * Holds the reader's state and drives the WebView. The WebView shows one EPUB chapter
 * (spine item) at a time; reader.js splits it into pages.
 */
class EpubController(
    private val context: Context,
    initial: DownloadedBook,
    private val lib: LocalLibrary,
    private val api: KavitaApi,
    private val prefs: Prefs,
) {
    var book by mutableStateOf(initial)
        private set
    var epub by mutableStateOf<Epub?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var spine by mutableIntStateOf(0)
        private set
    var page by mutableIntStateOf(0)
        private set
    var count by mutableIntStateOf(1)
        private set
    var ready by mutableStateOf(false)
        private set
    var endReached by mutableStateOf(false)
    /** Shown briefly at the top of the page. */
    var notice by mutableStateOf<String?>(null)
    var speaking by mutableStateOf(false)
        private set

    private var webView: WebView? = null
    private var pendingPos = 0f
    private var htmlMode = false
    private var started = false
    private var lastSyncedSpine = -1
    private val main = Handler(Looper.getMainLooper())
    private val readerJs: String by lazy { context.assets.open("reader.js").bufferedReader().use { it.readText() } }

    val spineCount: Int get() = epub?.spine?.size ?: 1
    val fraction: Float get() = if (count <= 1) 0f else page.toFloat() / count
    val bookPercent: Int get() = (((spine + (page + 1f) / count) / spineCount) * 100).toInt().coerceIn(0, 100)

    suspend fun openBook() {
        if (epub != null) return
        try {
            val (opened, rec) = coroutineScope {
                val rec = async(Dispatchers.IO) { lib.reconcile(api, book) }
                val opened = withContext(Dispatchers.IO) { Epub.open(lib.file(book), lib.extracted(book)) }
                opened to rec.await()
            }
            if (rec.movedToServer) {
                book = rec.book
                notice = "Picked up where you left off on another device."
            }
            lastSyncedSpine = book.spine
            epub = opened
            maybeStart()
        } catch (e: Exception) {
            error = "Couldn't open this book.\n${e.message ?: ""}"
        }
    }

    private fun maybeStart() {
        val e = epub ?: return
        if (webView == null || started) return
        started = true
        val s = book.spine.coerceIn(0, e.spine.size - 1)
        load(s, if (s == book.spine) book.fraction else 0f)
    }

    private fun styleJson(): String {
        val c = readerColors(prefs.theme)
        return JSONObject()
            .put("bg", c.bgCss).put("fg", c.fgCss).put("link", c.linkCss)
            .put("font", prefs.readerFont)
            .put("justify", prefs.justify)
            .put("mh", prefs.margin).put("mt", 26).put("mb", 40)
            .put("lh", prefs.lineSpacing.toDouble())
            .toString()
    }

    fun load(index: Int, pos: Float, html: Boolean = false) {
        val e = epub ?: return
        val wv = webView ?: return
        val i = index.coerceIn(0, e.spine.size - 1)
        spine = i
        pendingPos = pos
        htmlMode = html
        ready = false
        endReached = false
        val prefix = if (html) "bookhtml" else "book"
        val path = e.spine[i].split('/').joinToString("/") { Uri.encode(it) }
        wv.loadUrl("https://appassets.androidplatform.net/$prefix/$path")
    }

    private fun onPageFinished() {
        webView?.evaluateJavascript("$readerJs\n;HL.init(${styleJson()}, $pendingPos, ${!htmlMode});", null)
    }

    fun next() = webView?.evaluateJavascript("window.HL && HL.next();", null)
    fun prev() = webView?.evaluateJavascript("window.HL && HL.prev();", null)

    fun goTo(item: TocItem) = load(item.spineIndex, 0f)

    fun goTo(b: Bookmark) {
        if (b.spine == spine && ready) {
            webView?.evaluateJavascript("window.HL && HL.toPage(Math.round(${b.fraction} * HL.count));", null)
        } else {
            load(b.spine, b.fraction)
        }
    }

    /** Re-applies text size, font, colours etc. after a setting changes. */
    fun relayout() {
        if (!ready) return
        webView?.settings?.textZoom = prefs.textZoom
        webView?.evaluateJavascript("window.HL && HL.layout(${styleJson()}, $fraction);", null)
    }

    fun onResized() = relayout()

    private fun chapterTitle(): String {
        val toc = epub?.toc.orEmpty()
        return toc.lastOrNull { it.spineIndex <= spine }?.title ?: "Chapter ${spine + 1}"
    }

    fun addBookmark() {
        val label = "${chapterTitle()} · page ${page + 1} ($bookPercent%)"
        val b = Bookmark(spine, fraction, label, System.currentTimeMillis())
        book = book.copy(bookmarks = book.bookmarks.filterNot { it.spine == b.spine && it.fraction == b.fraction } + b)
        lib.update(book)
        notice = "Bookmark added."
    }

    fun deleteBookmark(b: Bookmark) {
        book = book.copy(bookmarks = book.bookmarks - b)
        lib.update(book)
    }

    private fun savePosition() {
        val progress = ((spine + (page + 1f) / count) / spineCount).coerceIn(0f, 1f)
        book = book.copy(
            spine = spine, fraction = fraction, progress = progress,
            lastOpened = System.currentTimeMillis(), totalPages = spineCount,
        )
        lib.update(book)
        // Kavita tracks EPUBs by chapter, so tell it whenever the chapter changes.
        if (spine != lastSyncedSpine) {
            lastSyncedSpine = spine
            lib.syncProgress(api, book)
        }
    }

    fun keepOnPhone() {
        lib.keep(book)
        book = book.copy(saved = true)
        notice = "Saved to My Books."
    }

    private fun reachedEnd() {
        stopSpeaking()
        endReached = true
        book = book.copy(finished = true, progress = 1f, totalPages = spineCount, lastOpened = System.currentTimeMillis())
        lib.update(book)
        lib.syncProgress(api, book)
    }

    fun removeFromPhone() = lib.remove(book)

    // ------------------------------------------------------------ read aloud

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var speech: List<Pair<String, Int>> = emptyList()
    private var continueSpeechOnReady = false

    fun startSpeaking() {
        speaking = true
        val t = tts
        if (t != null && ttsReady) {
            speakChapter()
            return
        }
        if (t != null) return // still starting up
        tts = TextToSpeech(context) { status ->
            main.post {
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    tts?.setOnUtteranceProgressListener(listener)
                    if (speaking) speakChapter()
                } else {
                    speaking = false
                    notice = "Read aloud isn't available. Check the phone's text-to-speech settings."
                }
            }
        }
    }

    fun stopSpeaking() {
        speaking = false
        continueSpeechOnReady = false
        tts?.stop()
        webView?.evaluateJavascript("window.HL && HL.stopSpeaking();", null)
    }

    fun setSpeechRate(rate: Float) {
        prefs.ttsRate = rate.coerceIn(0.5f, 2.0f)
        tts?.setSpeechRate(prefs.ttsRate)
        if (speaking) speakChapter()
    }

    private fun speakChapter() {
        val wv = webView ?: return
        wv.evaluateJavascript("window.HL ? HL.speechText() : '[]'") { raw ->
            val items = try {
                val text = JSONTokener(raw).nextValue() as? String ?: "[]"
                val arr = JSONArray(text)
                List(arr.length()) { i -> arr.getJSONObject(i).let { it.getString("t") to it.getInt("p") } }
            } catch (e: Exception) {
                emptyList()
            }
            speech = items
            val t = tts ?: return@evaluateJavascript
            t.stop()
            t.setSpeechRate(prefs.ttsRate)
            if (items.isEmpty()) {
                onSpeechChapterDone()
                return@evaluateJavascript
            }
            val max = (TextToSpeech.getMaxSpeechInputLength() - 100).coerceAtLeast(500)
            items.forEachIndexed { i, (text, _) ->
                chunks(text, max).forEachIndexed { k, part ->
                    t.speak(part, TextToSpeech.QUEUE_ADD, null, "$i:$k")
                }
            }
            t.speak(" ", TextToSpeech.QUEUE_ADD, null, "end")
        }
    }

    private fun chunks(text: String, max: Int): List<String> {
        if (text.length <= max) return listOf(text)
        val out = mutableListOf<String>()
        var rest = text
        while (rest.length > max) {
            val cut = rest.lastIndexOf(". ", max).takeIf { it > max / 2 }?.plus(1) ?: max
            out += rest.substring(0, cut)
            rest = rest.substring(cut).trimStart()
        }
        if (rest.isNotBlank()) out += rest
        return out
    }

    private fun onSpeechChapterDone() {
        if (!speaking) return
        if (spine < spineCount - 1) {
            continueSpeechOnReady = true
            load(spine + 1, 0f)
        } else {
            speaking = false
            reachedEnd()
        }
    }

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            val idx = utteranceId?.substringBefore(':')?.toIntOrNull() ?: return
            main.post {
                val p = speech.getOrNull(idx)?.second ?: return@post
                webView?.evaluateJavascript("window.HL && HL.speak($idx, $p);", null)
            }
        }

        override fun onDone(utteranceId: String?) {
            if (utteranceId == "end") main.post { onSpeechChapterDone() }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {}
    }

    // ------------------------------------------------------------ lifecycle

    /** Leaving the reader: tell Kavita how far we got and tidy up. */
    fun close() {
        lib.syncProgress(api, book)
        tts?.stop()
        tts?.shutdown()
        tts = null
        webView?.destroy()
        webView = null
    }

    inner class Bridge {
        @JavascriptInterface
        fun onReady(p: Int, c: Int) = main.post {
            page = p; count = c.coerceAtLeast(1); ready = true; savePosition()
            if (continueSpeechOnReady && speaking) {
                continueSpeechOnReady = false
                speakChapter()
            }
        }

        @JavascriptInterface
        fun onPage(p: Int, c: Int) = main.post {
            page = p; count = c.coerceAtLeast(1); savePosition()
        }

        @JavascriptInterface
        fun onEdge(dir: Int) = main.post {
            if (dir > 0) {
                if (spine < spineCount - 1) load(spine + 1, 0f) else reachedEnd()
            } else if (spine > 0) {
                load(spine - 1, -1f)
            }
        }

        @JavascriptInterface
        fun onParseError() = main.post {
            if (!htmlMode) load(spine, pendingPos, html = true)
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun createWebView(ctx: Context): WebView {
        val dir = lib.extracted(book).apply { mkdirs() }
        val loader = WebViewAssetLoader.Builder()
            .addPathHandler("/book/", BookPathHandler(dir, htmlMode = false))
            .addPathHandler("/bookhtml/", BookPathHandler(dir, htmlMode = true))
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(ctx))
            .build()
        val wv = WebView(ctx)
        wv.settings.javaScriptEnabled = true
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        wv.settings.textZoom = prefs.textZoom
        wv.settings.setSupportZoom(false)
        wv.settings.builtInZoomControls = false
        wv.settings.displayZoomControls = false
        wv.settings.useWideViewPort = false
        wv.settings.loadWithOverviewMode = false
        wv.isVerticalScrollBarEnabled = false
        wv.isHorizontalScrollBarEnabled = false
        wv.overScrollMode = View.OVER_SCROLL_NEVER
        wv.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        wv.addJavascriptInterface(Bridge(), "Android")
        wv.webViewClient = object : WebViewClient() {
            override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): WebResourceResponse? =
                request?.url?.let { loader.shouldInterceptRequest(it) }

            // Links inside the book are ignored; taps are handled by the overlay instead.
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

            override fun onPageFinished(view: WebView?, url: String?) = this@EpubController.onPageFinished()
        }
        webView = wv
        maybeStart()
        return wv
    }
}

@Composable
fun EpubReaderScreen(book: DownloadedBook, api: KavitaApi, prefs: Prefs, lib: LocalLibrary, onClose: () -> Unit) {
    val context = LocalContext.current
    val ctl = remember(book.chapterId) { EpubController(context, book, lib, api, prefs) }
    var menu by remember { mutableStateOf(false) }
    var contents by remember { mutableStateOf<Boolean?>(null) } // null = closed, true = bookmarks tab
    var removeAfterClose by remember { mutableStateOf(false) }

    LaunchedEffect(ctl) { ctl.openBook() }
    DisposableEffect(ctl) {
        onDispose {
            ctl.close()
            if (removeAfterClose) ctl.removeFromPhone()
        }
    }
    ReaderWindowEffects(prefs)
    if (prefs.volumeKeys) VolumeKeyPaging { forward -> if (forward) ctl.next() else ctl.prev() }
    BackHandler {
        when {
            contents != null -> contents = null
            menu -> menu = false
            else -> onClose()
        }
    }

    val colors = readerColors(prefs.theme)
    Box(Modifier.fillMaxSize().background(colors.bg)) {
        AndroidView(
            factory = { ctx -> ctl.createWebView(ctx) },
            modifier = Modifier
                .fillMaxSize()
                .alpha(if (ctl.ready) 1f else 0f)
                .onSizeChanged { ctl.onResized() },
        )

        if (ctl.ready) {
            Text(
                "Page ${ctl.page + 1} of ${ctl.count}  ·  ${ctl.bookPercent}% of book",
                color = colors.fg.copy(alpha = 0.55f), fontSize = 13.sp,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
            )
        }

        // Touch layer: left third = back (or forward, if set), right third = forward, middle = menu.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(ctl) {
                    detectTapGestures(onTap = { o ->
                        val w = size.width
                        when {
                            menu -> menu = false
                            o.x < w * 0.3f -> if (prefs.tapMode == "forward") ctl.next() else ctl.prev()
                            o.x > w * 0.7f -> ctl.next()
                            else -> menu = true
                        }
                        Unit
                    })
                }
                .pointerInput(ctl) {
                    var total = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { total = 0f },
                        onDragEnd = {
                            if (total < -80f) ctl.next() else if (total > 80f) ctl.prev()
                        },
                    ) { change, dx ->
                        total += dx
                        change.consume()
                    }
                },
        )

        val err = ctl.error
        if (err != null) {
            Column(
                Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(err, color = colors.fg, fontSize = 20.sp, textAlign = TextAlign.Center)
                Button(onClick = onClose) { Text("Go back", fontSize = 20.sp) }
            }
        } else if (!ctl.ready) {
            CircularProgressIndicator(Modifier.align(Alignment.Center))
        }

        if (ctl.speaking && !menu) {
            SpeechBar(
                rate = prefs.ttsRate,
                onSlower = { ctl.setSpeechRate(prefs.ttsRate - 0.15f) },
                onFaster = { ctl.setSpeechRate(prefs.ttsRate + 0.15f) },
                onStop = { ctl.stopSpeaking() },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        if (menu) {
            ReaderTopBar(ctl.book.title, onBack = onClose, modifier = Modifier.align(Alignment.TopCenter))
            ReaderSettingsPanel(
                prefs = prefs,
                epub = true,
                onChanged = { ctl.relayout() },
                modifier = Modifier.align(Alignment.BottomCenter),
            ) {
                Text(
                    "Chapter ${ctl.spine + 1} of ${ctl.spineCount}  ·  ${ctl.bookPercent}% read",
                    color = Color.White, fontSize = 17.sp,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigButton("Contents", Modifier.weight(1f)) { contents = false; menu = false }
                    BigButton("Bookmarks", Modifier.weight(1f)) { contents = true; menu = false }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigButton("Bookmark this page", Modifier.weight(1f)) { ctl.addBookmark(); menu = false }
                    BigButton(if (ctl.speaking) "Stop reading" else "Read aloud", Modifier.weight(1f)) {
                        if (ctl.speaking) ctl.stopSpeaking() else ctl.startSpeaking()
                        menu = false
                    }
                }
                if (!ctl.book.saved) {
                    BigButton("Keep this book on the phone", Modifier.fillMaxWidth()) { ctl.keepOnPhone() }
                }
            }
        }

        val note = ctl.notice
        if (note != null) {
            LaunchedEffect(note) { delay(3500); ctl.notice = null }
            Text(
                note, color = Color.White, fontSize = 18.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 24.dp, start = 16.dp, end = 16.dp)
                    .background(Color(0xE62E4A3B))
                    .padding(14.dp),
            )
        }

        val c = contents
        if (c != null) {
            ContentsOverlay(
                toc = ctl.epub?.toc ?: emptyList(),
                currentSpine = ctl.spine,
                bookmarks = ctl.book.bookmarks,
                startOnBookmarks = c,
                onPickToc = { contents = null; ctl.goTo(it) },
                onPickBookmark = { contents = null; ctl.goTo(it) },
                onDeleteBookmark = { ctl.deleteBookmark(it) },
                onClose = { contents = null },
            )
        }

        if (ctl.endReached) {
            FinishedDialog(
                title = ctl.book.title,
                canRemove = ctl.book.saved,
                action = prefs.finishAction,
                onRemove = { ctl.endReached = false; removeAfterClose = true; onClose() },
                onBack = { ctl.endReached = false; onClose() },
                onStay = { ctl.endReached = false },
            )
        }
    }
}

/** Big, simple controls while the book is being read aloud. */
@Composable
fun SpeechBar(rate: Float, onSlower: () -> Unit, onFaster: () -> Unit, onStop: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(Color(0xF02E4A3B))
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        BigButton("Stop", Modifier.weight(1f)) { onStop() }
        BigButton("Slower", Modifier.weight(1f)) { onSlower() }
        Text("${"%.1f".format(rate)}×", color = Color.White, fontSize = 18.sp)
        BigButton("Faster", Modifier.weight(1f)) { onFaster() }
    }
}

/**
 * Shown at the end of a book. What it offers depends on the "When I finish a book" setting:
 * ask = offer to remove it; remove = it will be removed when you leave; keep = just "The End".
 */
@Composable
fun FinishedDialog(
    title: String,
    canRemove: Boolean,
    action: String,
    onRemove: () -> Unit,
    onBack: () -> Unit,
    onStay: () -> Unit,
) {
    val offerRemove = canRemove && action != "keep"
    AlertDialog(
        onDismissRequest = onStay,
        title = { Text("The End", fontSize = 26.sp) },
        text = {
            Text(
                when {
                    !offerRemove -> "You've finished \"$title\"."
                    action == "remove" -> "You've finished \"$title\". It will now be removed from this phone (it stays in the library)."
                    else -> "You've finished \"$title\". Remove it from this phone to free up space? It stays in the library."
                },
                fontSize = 20.sp,
            )
        },
        confirmButton = {
            if (offerRemove) {
                Button(onClick = onRemove) { Text(if (action == "remove") "OK" else "Remove it", fontSize = 18.sp) }
            } else {
                Button(onClick = onBack) { Text("Back to my books", fontSize = 18.sp) }
            }
        },
        dismissButton = {
            if (offerRemove) {
                TextButton(onClick = onBack) { Text(if (action == "remove") "Keep it this time" else "Keep it", fontSize = 18.sp) }
            } else {
                TextButton(onClick = onStay) { Text("Stay here", fontSize = 18.sp) }
            }
        },
    )
}
