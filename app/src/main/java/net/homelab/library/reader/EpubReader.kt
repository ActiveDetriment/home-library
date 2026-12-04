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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.text.font.FontWeight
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
import net.homelab.library.data.DownloadedBook
import net.homelab.library.data.KavitaApi
import net.homelab.library.data.LocalLibrary
import net.homelab.library.data.Prefs
import org.json.JSONObject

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

    var textZoom by mutableIntStateOf(prefs.textZoom)
        private set
    var theme by mutableStateOf(prefs.theme)
        private set
    var plainFont by mutableStateOf(prefs.plainFont)
        private set

    private var webView: WebView? = null
    private var pendingPos = 0f
    private var htmlMode = false
    private var started = false
    private val main = Handler(Looper.getMainLooper())
    private val readerJs: String by lazy { context.assets.open("reader.js").bufferedReader().use { it.readText() } }

    val spineCount: Int get() = epub?.spine?.size ?: 1
    val fraction: Float get() = if (count <= 1) 0f else page.toFloat() / count
    val bookPercent: Int get() = (((spine + (page + 1f) / count) / spineCount) * 100).toInt().coerceIn(0, 100)

    /** Shown briefly when we jumped to a position saved on another device. */
    var notice by mutableStateOf<String?>(null)
    private var lastSyncedSpine = -1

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
        val c = readerColors(theme)
        return JSONObject()
            .put("bg", c.bgCss).put("fg", c.fgCss).put("link", c.linkCss)
            .put("plain", plainFont)
            .put("mh", 22).put("mt", 26).put("mb", 40)
            .put("lh", 1.55)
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

    private fun relayout() {
        if (!ready) return
        webView?.settings?.textZoom = textZoom
        webView?.evaluateJavascript("window.HL && HL.layout(${styleJson()}, $fraction);", null)
    }

    fun setZoom(z: Int) { textZoom = z; prefs.textZoom = z; relayout() }
    fun changeTheme(t: String) { theme = t; prefs.theme = t; relayout() }
    fun changeFont(plain: Boolean) { plainFont = plain; prefs.plainFont = plain; relayout() }
    fun onResized() = relayout()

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
    }

    private fun reachedEnd() {
        endReached = true
        book = book.copy(finished = true, progress = 1f, totalPages = spineCount, lastOpened = System.currentTimeMillis())
        lib.update(book)
        lib.syncProgress(api, book)
    }

    /** Leaving the reader: tell Kavita how far we got (EPUB "page" = chapter index). */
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
            .build()
        val wv = WebView(ctx)
        wv.settings.javaScriptEnabled = true
        wv.settings.allowFileAccess = false
        wv.settings.allowContentAccess = false
        wv.settings.textZoom = textZoom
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
    var showToc by remember { mutableStateOf(false) }

    LaunchedEffect(ctl) { ctl.openBook() }
    DisposableEffect(ctl) { onDispose { ctl.close() } }
    BackHandler {
        when {
            showToc -> showToc = false
            menu -> menu = false
            else -> onClose()
        }
    }

    val colors = readerColors(ctl.theme)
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

        // Touch layer: left third = back a page, right third = forward, middle = menu. Swipes work too.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(ctl) {
                    detectTapGestures(onTap = { o ->
                        val w = size.width
                        when {
                            menu -> menu = false
                            o.x < w * 0.3f -> ctl.prev()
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

        if (menu) {
            ReaderTopBar(ctl.book.title, onBack = onClose, modifier = Modifier.align(Alignment.TopCenter))
            ReaderSettingsPanel(
                textZoom = ctl.textZoom,
                theme = ctl.theme,
                plainFont = ctl.plainFont,
                onZoom = ctl::setZoom,
                onTheme = ctl::changeTheme,
                onPlainFont = ctl::changeFont,
                extra = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        BigButton("Contents", Modifier.weight(1f)) { showToc = true; menu = false }
                        if (!ctl.book.saved) {
                            BigButton("Keep on phone", Modifier.weight(1f)) { ctl.keepOnPhone() }
                        }
                    }
                    Text(
                        "Chapter ${ctl.spine + 1} of ${ctl.spineCount}  ·  ${ctl.bookPercent}% read",
                        color = Color.White, fontSize = 16.sp,
                    )
                },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }

        val note = ctl.notice
        if (note != null) {
            LaunchedEffect(note) { delay(4000); ctl.notice = null }
            Text(
                note, color = Color.White, fontSize = 18.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 24.dp, start = 16.dp, end = 16.dp)
                    .background(Color(0xE62E4A3B))
                    .padding(14.dp),
            )
        }

        if (showToc) {
            TocOverlay(
                toc = ctl.epub?.toc ?: emptyList(),
                currentSpine = ctl.spine,
                onPick = { showToc = false; ctl.goTo(it) },
                onClose = { showToc = false },
            )
        }

        if (ctl.endReached) {
            AlertDialog(
                onDismissRequest = { ctl.endReached = false },
                title = { Text("The End", fontSize = 26.sp) },
                text = { Text("You've finished \"${ctl.book.title}\".", fontSize = 20.sp) },
                confirmButton = {
                    Button(onClick = { ctl.endReached = false; onClose() }) { Text("Back to my books", fontSize = 18.sp) }
                },
                dismissButton = {
                    TextButton(onClick = { ctl.endReached = false }) { Text("Stay here", fontSize = 18.sp) }
                },
            )
        }
    }
}

@Composable
private fun TocOverlay(toc: List<TocItem>, currentSpine: Int, onPick: (TocItem) -> Unit, onClose: () -> Unit) {
    val current = toc.indexOfLast { it.spineIndex <= currentSpine }.coerceAtLeast(0)
    val listState = rememberLazyListState(initialFirstVisibleItemIndex = (current - 2).coerceAtLeast(0))
    Column(Modifier.fillMaxSize().background(Color.White)) {
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF2E4A3B)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("Contents", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            BigButton("Close") { onClose() }
        }
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            itemsIndexed(toc) { i, item ->
                val isCurrent = i == current
                Text(
                    item.title,
                    fontSize = 20.sp,
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                    color = if (isCurrent) Color(0xFF2E4A3B) else Color(0xFF1A1A1A),
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (isCurrent) Color(0xFFE6EFE9) else Color.Transparent)
                        .clickable { onPick(item) }
                        .padding(start = (16 + item.depth * 20).dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
                )
                HorizontalDivider()
            }
        }
    }
}
