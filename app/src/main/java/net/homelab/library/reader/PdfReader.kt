package net.homelab.library.reader

import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import net.homelab.library.data.Bookmark
import net.homelab.library.data.DownloadedBook
import net.homelab.library.data.Prefs
import net.homelab.library.data.KavitaApi
import net.homelab.library.data.LocalLibrary
import java.io.File

/** Thin wrapper over Android's built-in PdfRenderer (not thread-safe, hence the lock). */
class PdfDoc(file: File) {
    private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    private val renderer = PdfRenderer(pfd)
    private val lock = Mutex()
    val pageCount: Int = renderer.pageCount

    suspend fun render(index: Int, width: Int): Bitmap = lock.withLock {
        withContext(Dispatchers.IO) {
            val page = renderer.openPage(index)
            try {
                val w = width.coerceIn(300, 2400)
                val h = (w.toFloat() * page.height / page.width).toInt().coerceIn(1, 4000)
                val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                bmp
            } finally {
                page.close()
            }
        }
    }

    fun close() {
        runCatching { renderer.close() }
        runCatching { pfd.close() }
    }
}

@Composable
fun PdfReaderScreen(book: DownloadedBook, api: KavitaApi, prefs: Prefs, lib: LocalLibrary, onClose: () -> Unit) {
    var doc by remember { mutableStateOf<PdfDoc?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var page by remember { mutableIntStateOf(book.spine.coerceAtLeast(0)) }
    var bitmap by remember { mutableStateOf<Bitmap?>(null) }
    var menu by remember { mutableStateOf(false) }
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var current by remember { mutableStateOf(book) }

    var notice by remember { mutableStateOf<String?>(null) }
    var showBookmarks by remember { mutableStateOf(false) }
    var finishedNow by remember { mutableStateOf(false) }
    var removeAfterClose by remember { mutableStateOf(false) }

    LaunchedEffect(book.chapterId) {
        try {
            val rec = withContext(Dispatchers.IO) { lib.reconcile(api, book) }
            if (rec.movedToServer) {
                current = rec.book
                page = rec.book.spine
                notice = "Picked up where you left off on another device."
            }
            doc = withContext(Dispatchers.IO) { PdfDoc(lib.file(current)) }
        } catch (e: Exception) {
            error = "Couldn't open this PDF.\n${e.message ?: ""}"
        }
    }
    DisposableEffect(book.chapterId) {
        onDispose {
            lib.syncProgress(api, current)
            doc?.close()
            if (removeAfterClose) lib.remove(current)
        }
    }
    ReaderWindowEffects(prefs)
    BackHandler {
        when {
            showBookmarks -> showBookmarks = false
            menu -> menu = false
            else -> onClose()
        }
    }

    fun turn(to: Int) {
        val d = doc ?: return
        val n = to.coerceIn(0, d.pageCount - 1)
        if (n == page) return
        page = n
        scale = 1f
        offset = Offset.Zero
    }

    if (prefs.volumeKeys) VolumeKeyPaging { forward -> turn(if (forward) page + 1 else page - 1) }

    BoxWithConstraints(Modifier.fillMaxSize().background(Color(0xFF3A3A3A))) {
        val widthPx = with(LocalDensity.current) { maxWidth.toPx() }.toInt()
        val d = doc

        LaunchedEffect(d, page, widthPx) {
            if (d == null || d.pageCount == 0) return@LaunchedEffect
            val p = page.coerceIn(0, d.pageCount - 1)
            if (p != page) page = p
            bitmap = d.render(p, (widthPx * 1.6f).toInt())
            val finished = p == d.pageCount - 1
            val wasFinished = current.finished
            current = current.copy(
                spine = p,
                progress = (p + 1f) / d.pageCount,
                finished = current.finished || finished,
                lastOpened = System.currentTimeMillis(),
                totalPages = d.pageCount,
            )
            lib.update(current)
            if (finished && !wasFinished) {
                lib.syncProgress(api, current)
                finishedNow = true
            }
        }

        val bmp = bitmap
        if (bmp != null) {
            Image(
                bitmap = bmp.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer(scaleX = scale, scaleY = scale, translationX = offset.x, translationY = offset.y)
                    .pointerInput(Unit) {
                        detectTransformGestures { _, pan, zoom, _ ->
                            scale = (scale * zoom).coerceIn(1f, 5f)
                            offset = if (scale > 1f) offset + pan else Offset.Zero
                        }
                    }
                    .pointerInput(Unit) {
                        detectTapGestures(
                            onDoubleTap = {
                                if (scale > 1f) {
                                    scale = 1f
                                    offset = Offset.Zero
                                } else {
                                    scale = 2.5f
                                }
                                Unit
                            },
                            onTap = { o ->
                                val w = size.width
                                when {
                                    menu -> menu = false
                                    o.x < w * 0.3f -> turn(if (prefs.tapMode == "forward") page + 1 else page - 1)
                                    o.x > w * 0.7f -> turn(page + 1)
                                    else -> menu = true
                                }
                                Unit
                            },
                        )
                    },
            )
        }

        val err = error
        if (err != null) {
            Column(
                Modifier.align(Alignment.Center).padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Text(err, color = Color.White, fontSize = 20.sp, textAlign = TextAlign.Center)
                Button(onClick = onClose) { Text("Go back", fontSize = 20.sp) }
            }
        } else if (bmp == null) {
            CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
        }

        if (d != null && !menu) {
            Text(
                "Page ${page + 1} of ${d.pageCount}",
                color = Color.White, fontSize = 14.sp,
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 8.dp)
                    .background(Color(0x99000000))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            )
        }

        val note = notice
        if (note != null) {
            LaunchedEffect(note) { delay(4000); notice = null }
            Text(
                note, color = Color.White, fontSize = 18.sp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 24.dp, start = 16.dp, end = 16.dp)
                    .background(Color(0xE62E4A3B))
                    .padding(14.dp),
            )
        }

        if (menu && d != null) {
            ReaderTopBar(book.title, onBack = onClose, modifier = Modifier.align(Alignment.TopCenter))
            var sliderPage by remember(page) { mutableFloatStateOf(page.toFloat()) }
            ReaderSettingsPanel(prefs = prefs, epub = false, onChanged = {}, modifier = Modifier.align(Alignment.BottomCenter)) {
                Text("Page ${sliderPage.toInt() + 1} of ${d.pageCount}", color = Color.White, fontSize = 20.sp)
                if (d.pageCount > 1) {
                    Slider(
                        value = sliderPage,
                        onValueChange = { sliderPage = it },
                        onValueChangeFinished = { turn(sliderPage.toInt()) },
                        valueRange = 0f..(d.pageCount - 1).toFloat(),
                        colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White),
                    )
                }
                Text("Pinch or double-tap to zoom.", color = Color.White, fontSize = 16.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BigButton("Bookmark this page", Modifier.weight(1f)) {
                        val b = Bookmark(page, 0f, "Page ${page + 1}", System.currentTimeMillis())
                        current = current.copy(bookmarks = current.bookmarks.filterNot { it.spine == page } + b)
                        lib.update(current)
                        notice = "Bookmark added."
                        menu = false
                    }
                    BigButton("Bookmarks", Modifier.weight(1f)) { showBookmarks = true; menu = false }
                }
                if (!current.saved) {
                    BigButton("Keep this book on the phone", Modifier.fillMaxWidth()) {
                        lib.keep(current)
                        current = current.copy(saved = true)
                    }
                }
            }
        }

        if (showBookmarks) {
            ContentsOverlay(
                toc = emptyList(),
                currentSpine = page,
                bookmarks = current.bookmarks,
                startOnBookmarks = true,
                onPickToc = {},
                onPickBookmark = { showBookmarks = false; turn(it.spine) },
                onDeleteBookmark = { b ->
                    current = current.copy(bookmarks = current.bookmarks - b)
                    lib.update(current)
                },
                onClose = { showBookmarks = false },
            )
        }

        if (finishedNow) {
            FinishedDialog(
                title = current.title,
                canRemove = current.saved,
                action = prefs.finishAction,
                onRemove = { finishedNow = false; removeAfterClose = true; onClose() },
                onBack = { finishedNow = false; onClose() },
                onStay = { finishedNow = false },
            )
        }
    }
}
