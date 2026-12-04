package net.homelab.library.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import net.homelab.library.data.ApiException
import net.homelab.library.data.KavitaApi
import net.homelab.library.data.LocalLibrary
import net.homelab.library.data.SeriesItem
import net.homelab.library.data.SeriesQuery
import java.io.File

/**
 * A list of books that loads page by page from Kavita. Plain class (not tied to a screen)
 * so it can outlive navigation and keep its scroll position.
 */
class PagedSeries(private val loader: suspend (page: Int, size: Int) -> List<SeriesItem>) {
    private val scope = MainScope()
    val items = mutableStateListOf<SeriesItem>()
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    var end by mutableStateOf(false)
        private set
    val grid = LazyGridState()

    private var page = 1
    private var job: Job? = null
    private var loadedAt = 0L
    private val pageSize = 40

    fun ensureLoaded() { if (loadedAt == 0L) refresh() }

    /** Reloads if the list is older than [maxAgeMs] (Favorites/History change elsewhere). */
    fun refreshIfStale(maxAgeMs: Long) {
        if (loadedAt == 0L || System.currentTimeMillis() - loadedAt > maxAgeMs) refresh()
    }

    fun refresh(before: suspend () -> Unit = {}) {
        loadedAt = System.currentTimeMillis()
        job?.cancel()
        items.clear()
        page = 1
        end = false
        error = null
        job = scope.launch {
            try {
                before()
                loadPage()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = (e as? ApiException)?.message ?: "Couldn't load the library: ${e.message}"
            }
        }
    }

    fun loadMore() {
        if (loading || end || error != null || job?.isActive == true) return
        job = scope.launch {
            try {
                loadPage()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = (e as? ApiException)?.message ?: "Couldn't load more: ${e.message}"
            }
        }
    }

    private suspend fun loadPage() {
        loading = true
        try {
            val result = loader(page, pageSize)
            items.addAll(result.filter { r -> items.none { it.id == r.id } })
            page++
            if (result.size < pageSize) end = true
        } finally {
            loading = false
        }
    }

    fun scrollToTop() { scope.launch { grid.scrollToItem(0) } }
}

/** Cover from Kavita, cached on disk; prefers the copy saved with a downloaded book. */
fun remoteCover(api: KavitaApi, cacheDir: File, lib: LocalLibrary, seriesId: Int): ImageBitmap? {
    val local = lib.cover(seriesId)
    if (local.exists()) return CoverCache.decode(local)
    val f = File(cacheDir, "$seriesId.jpg")
    if (!f.exists()) {
        val bytes = api.fetchBytes(api.seriesCoverUrl(seriesId)) ?: return null
        cacheDir.mkdirs()
        f.writeBytes(bytes)
    }
    return CoverCache.decode(f)
}

/** One book in a grid or row: cover, title, and optionally how far you've read. */
@Composable
fun SeriesTile(
    s: SeriesItem,
    api: KavitaApi,
    lib: LocalLibrary,
    onPhone: Boolean,
    showProgress: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    Column(modifier.clickable(onClick = onClick)) {
        Cover("remote-${s.id}", s.name, Modifier.fillMaxWidth()) {
            remoteCover(api, File(context.cacheDir, "covers"), lib, s.id)
        }
        Spacer(Modifier.height(6.dp))
        Text(s.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (showProgress && s.pagesRead > 0) {
            Spacer(Modifier.height(4.dp))
            if (s.percentRead >= 100) {
                Text("Finished", style = MaterialTheme.typography.labelMedium, color = Forest)
            } else {
                LinearProgressIndicator(
                    progress = { s.percentRead / 100f },
                    modifier = Modifier.fillMaxWidth().height(6.dp),
                    color = Forest,
                )
                Text("${s.percentRead}% read", style = MaterialTheme.typography.labelSmall)
            }
        }
        if (onPhone) Text("✓ On this phone", style = MaterialTheme.typography.labelMedium, color = Forest)
    }
}

/** A paged grid of books with loading, empty and error states. */
@Composable
fun SeriesGrid(
    paged: PagedSeries,
    api: KavitaApi,
    lib: LocalLibrary,
    emptyText: String,
    showProgress: Boolean,
    onOpen: (SeriesItem) -> Unit,
    errorExtra: (@Composable () -> Unit)? = null,
) {
    val books by lib.books.collectAsState()
    val onPhone = remember(books) { books.filter { it.saved }.map { it.seriesId }.toSet() }
    LaunchedEffect(paged) {
        snapshotFlow { paged.grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last -> if (paged.items.isNotEmpty() && last >= paged.items.size - 8) paged.loadMore() }
    }
    val err = paged.error
    when {
        err != null && paged.items.isEmpty() -> Column(
            Modifier.fillMaxSize().padding(28.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(err, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
            Spacer(Modifier.height(20.dp))
            Button(onClick = { paged.refresh() }, modifier = Modifier.height(56.dp)) { Text("Try again") }
            if (errorExtra != null) {
                Spacer(Modifier.height(20.dp))
                errorExtra()
            }
        }
        paged.items.isEmpty() && !paged.end -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator()
        }
        paged.items.isEmpty() -> Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
            Text(emptyText, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        }
        else -> LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            state = paged.grid,
            contentPadding = PaddingValues(14.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(paged.items, key = { it.id }) { s ->
                SeriesTile(s, api, lib, s.id in onPhone, showProgress) { onOpen(s) }
            }
            if (paged.loading || err != null) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        if (err != null) {
                            TextButton(onClick = { paged.loadMore() }) { Text("Couldn't load more. Try again") }
                        } else {
                            CircularProgressIndicator()
                        }
                    }
                }
            }
        }
    }
}

/** A sideways row of books (used for "More in this series" etc.). */
@Composable
fun SeriesRow(items: List<SeriesItem>, api: KavitaApi, lib: LocalLibrary, tileWidth: Dp = 120.dp, onOpen: (SeriesItem) -> Unit) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(items, key = { it.id }) { s ->
            SeriesTile(s, api, lib, onPhone = false, showProgress = false, modifier = Modifier.width(tileWidth)) { onOpen(s) }
        }
    }
}

/** "Books by …", "Genre: …", "Collection: …" — a full screen list for one filter. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeriesListScreen(
    title: String,
    query: SeriesQuery,
    api: KavitaApi,
    lib: LocalLibrary,
    onBack: () -> Unit,
    onOpen: (SeriesItem) -> Unit,
) {
    val paged = remember(query) { PagedSeries { p, s -> api.series(p, s, query) } }
    LaunchedEffect(paged) { paged.ensureLoaded() }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest, titleContentColor = Color.White),
            )
        },
    ) { pad ->
        Box(Modifier.padding(pad)) {
            SeriesGrid(paged, api, lib, "No books found.", showProgress = true, onOpen = onOpen)
        }
    }
}
