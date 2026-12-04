package net.homelab.library.reader

import android.annotation.SuppressLint
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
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
import androidx.compose.runtime.mutableFloatStateOf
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
import org.json.JSONObject

/**
 * Holds the reader's state and drives the WebView. The WebView shows one EPUB chapter
 * (spine item) at a time; reader.js lays it out as pages or as one scrolling page.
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

    // Scroll mode position
    var scrollFraction by mutableFloatStateOf(0f)
        private set
    var atTop by mutableStateOf(true)
        private set
    var atEnd by mutableStateOf(false)
        private set
    /** Small technical line shown in the menu, to help diagnose layout problems on a phone. */
    var layoutInfo by mutableStateOf("")
        private set
    /** Set by the screen: called when the middle of the page is tapped in scroll mode. */
    var onMiddleTap: () -> Unit = {}

    private var webView: WebView? = null
    private var pendingPos = 0f
    private var htmlMode = false
    private var started = false
    private var lastSyncedSpine = -1
    private val main = Handler(Looper.getMainLooper())
    private val readerJs: String by lazy { context.assets.open("reader.js").bufferedReader().use { it.readText() } }

    val scrollMode: Boolean get() = prefs.pageMode == "scroll"
    val spineCount: Int get() = epub?.spine?.size ?: 1
    val fraction: Float get() = if (scrollMode) scrollFraction else if (count <= 1) 0f else page.toFloat() / count
    private val chapterDone: Float get() = if (scrollMode) scrollFraction else (page + 1f) / count
    val bookPercent: Int get() = (((spine + chapterDone) / spineCount) * 100).toInt().coerceIn(0, 100)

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
        val o = JSONObject()
        // Exact visible size of the page in CSS pixels (see reader.js for why).
        webView?.let { wv ->
            val d = context.resources.displayMetrics.density
            if (wv.width > 0 && wv.height > 0) o.put("vw", wv.width / d).put("vh", wv.height / d)
        }
        // Text size is applied in CSS (16px x the chosen %), not with WebView text zoom.
        return o.put("fs", 16.0 * prefs.textZoom / 100.0)
            .put("bg", c.bgCss).put("fg", c.fgCss).put("link", c.linkCss)
            .put("font", prefs.readerFont)
            .put("justify", prefs.justify)
            .put("scroll", scrollMode)
            .put("mh", prefs.margin).put("mt", 26).put("mb", if (prefs.pageButtons) 16 else 40)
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
        atTop = true
        atEnd = false
        val prefix = if (html) "bookhtml" else "book"
        val path = e.spine[i].split('/').joinToString("/") { Uri.encode(it) }
        wv.loadUrl("https://appassets.androidplatform.net/$prefix/$path")
    }

    private fun onPageFinished() {
        webView?.evaluateJavascript("$readerJs\n;HL.init(${styleJson()}, $pendingPos, ${!htmlMode});", null)
    }

    fun next() = webView?.evaluateJavascript("window.HL && HL.next();", null)
    fun prev() = webView?.evaluateJavascript("window.HL && HL.prev();", null)
    fun nextChapter() { if (spine < spineCount - 1) load(spine + 1, 0f) else reachedEnd() }
    fun prevChapter() { if (spine > 0) load(spine - 1, 0f) }

    fun goTo(item: TocItem) = load(item.spineIndex, 0f)

    fun goTo(b: Bookmark) {
        if (b.spine == spine && ready) {
            webView?.evaluateJavascript("window.HL && HL.toFraction(${b.fraction});", null)
        } else {
            load(b.spine, b.fraction)
        }
    }

    /** Re-applies text size, font, colours, page mode etc. after a setting changes. */
    fun relayout() {
        if (!ready) return
        webView?.evaluateJavascript("window.HL && HL.layout(${styleJson()}, $fraction);", null)
    }

    fun onResized() = relayout()

    private fun chapterTitle(): String {
        val toc = epub?.toc.orEmpty()
        return toc.lastOrNull { it.spineIndex <= spine }?.title ?: "Chapter ${spine + 1}"
    }

    fun addBookmark() {
        val where = if (scrollMode) "${(scrollFraction * 100).toInt()}% through" else "page ${page + 1}"
        val label = "${chapterTitle()} · $where ($bookPercent% of book)"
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
        val progress = ((spine + chapterDone) / spineCount).coerceIn(0f, 1f)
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
        endReached = true
        book = book.copy(finished = true, progress = 1f, totalPages = spineCount, lastOpened = System.currentTimeMillis())
        lib.update(book)
        lib.syncProgress(api, book)
    }

    fun removeFromPhone() = lib.remove(book)

    /** Leaving the reader: tell Kavita how far we got and tidy up. */
    fun close() {
        lib.syncProgress(api, book)
        webView?.destroy()
        webView = null
    }

    inner class Bridge {
        @JavascriptInterface
        fun onReady(p: Int, c: Int) = main.post {
            page = p; count = c.coerceAtLeast(1); ready = true; savePosition()
        }

        @JavascriptInterface
        fun onPage(p: Int, c: Int) = main.post {
            page = p; count = c.coerceAtLeast(1); savePosition()
        }

        @JavascriptInterface
        fun onScroll(f: Float, top: Boolean, end: Boolean) = main.post {
            scrollFraction = f.coerceIn(0f, 1f); atTop = top; atEnd = end
            if (ready) savePosition()
        }

        @JavascriptInterface
        fun onTap(x: Float, y: Float) = main.post { onMiddleTap() }

        @JavascriptInterface
        fun onLayoutInfo(info: String) = main.post { layoutInfo = info }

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
        wv.settings.textZoom = 100 // size is handled in reader.js
        @Suppress("DEPRECATION")
        wv.settings.layoutAlgorithm = android.webkit.WebSettings.LayoutAlgorithm.NORMAL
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

            // Links inside the book are ignored.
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
    var showTip by remember { mutableStateOf(!prefs.readerTipSeen) }
    ctl.onMiddleTap = { menu = !menu }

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
            showTip -> { showTip = false; prefs.readerTipSeen = true }
            contents != null -> contents = null
            menu -> menu = false
            else -> onClose()
        }
    }

    val colors = readerColors(prefs.theme)
    val scroll = ctl.scrollMode
    Column(Modifier.fillMaxSize().background(colors.bg)) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { ctx -> ctl.createWebView(ctx) },
                modifier = Modifier
                    .fillMaxSize()
                    .alpha(if (ctl.ready) 1f else 0f)
                    .onSizeChanged { ctl.onResized() },
            )

            if (ctl.ready && !prefs.pageButtons) {
                Text(
                    if (scroll) "Chapter ${ctl.spine + 1} of ${ctl.spineCount}  ·  ${ctl.bookPercent}% of book"
                    else "Page ${ctl.page + 1} of ${ctl.count}  ·  ${ctl.bookPercent}% of book",
                    color = colors.fg.copy(alpha = 0.55f), fontSize = 13.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
                )
            }

            // Pages mode: a touch layer over the page. Left third = back (or forward, if set),
            // right third = forward, middle = menu. In scroll mode the page itself takes touches
            // (so it can scroll) and reports taps through reader.js instead.
            if (!scroll) {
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
                        .pointerInput(ctl, prefs.swipe) {
                            if (!prefs.swipe) return@pointerInput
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
            }

            // Scroll mode: clear buttons to move between chapters at the very top / bottom.
            if (scroll && ctl.ready && !menu) {
                if (ctl.atEnd) {
                    BigButton(
                        if (ctl.spine < ctl.spineCount - 1) "Next chapter  ▶" else "Finish the book",
                        Modifier.align(Alignment.BottomCenter).padding(12.dp),
                    ) { ctl.nextChapter() }
                } else if (ctl.atTop && ctl.spine > 0) {
                    BigButton("◀  Previous chapter", Modifier.align(Alignment.TopCenter).padding(12.dp)) { ctl.prevChapter() }
                }
            }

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
                        BigButton("How to use", Modifier.weight(1f)) { showTip = true; menu = false }
                    }
                    if (!ctl.book.saved) {
                        BigButton("Keep this book on the phone", Modifier.fillMaxWidth()) { ctl.keepOnPhone() }
                    }
                    if (ctl.layoutInfo.isNotBlank()) {
                        Text("Layout: ${ctl.layoutInfo}", color = Color.White.copy(alpha = 0.6f), fontSize = 12.sp)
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
        }

        if (prefs.pageButtons) {
            PageButtonsBar(
                status = if (!ctl.ready) "" else if (scroll) "Chapter ${ctl.spine + 1} of ${ctl.spineCount} · ${ctl.bookPercent}%"
                else "Page ${ctl.page + 1} of ${ctl.count} · ${ctl.bookPercent}%",
                scroll = scroll,
                onBack = { ctl.prev() },
                onMenu = { menu = !menu },
                onNext = { ctl.next() },
            )
        }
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

    if (showTip) {
        ReaderTip(
            scroll = scroll,
            buttons = prefs.pageButtons,
            leftGoesForward = prefs.tapMode == "forward",
            onDone = { showTip = false; prefs.readerTipSeen = true },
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
