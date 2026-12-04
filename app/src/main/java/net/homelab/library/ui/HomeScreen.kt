package net.homelab.library.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.homelab.library.data.ApiException
import net.homelab.library.data.DownloadedBook
import net.homelab.library.data.KavitaApi
import net.homelab.library.data.Library
import net.homelab.library.data.LocalLibrary
import net.homelab.library.data.SeriesItem
import java.io.File

/** Browse/search state. Lives for the whole app session so going back doesn't reload or lose your place. */
class BrowseState(private val api: KavitaApi) {
    private val scope = MainScope()
    var query by mutableStateOf("")
        private set
    var libraries by mutableStateOf<List<Library>>(emptyList())
        private set
    var selectedLib by mutableStateOf<Int?>(null)
        private set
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
    private var searchJob: Job? = null
    private var loadedOnce = false
    private val pageSize = 40

    fun ensureLoaded() { if (!loadedOnce) refresh() }

    fun refresh() {
        loadedOnce = true
        job?.cancel()
        items.clear()
        page = 1
        end = false
        error = null
        job = scope.launch {
            try {
                if (libraries.isEmpty()) {
                    // Only ebook-type libraries (Book, Light Novel) get a filter chip.
                    libraries = api.libraries().filter { it.type == 2 || it.type == 4 }
                }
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
            val ids = selectedLib?.let { listOf(it) } ?: libraries.map { it.id }.ifEmpty { null }
            val result = api.series(page, pageSize, query, ids)
            items.addAll(result.filter { r -> items.none { it.id == r.id } })
            page++
            if (result.size < pageSize) end = true
        } finally {
            loading = false
        }
    }

    fun search(q: String) {
        query = q
        searchJob?.cancel()
        searchJob = scope.launch {
            delay(500)
            refresh()
            grid.scrollToItem(0)
        }
    }

    fun pickLibrary(id: Int?) {
        selectedLib = id
        refresh()
        scope.launch { grid.scrollToItem(0) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    api: KavitaApi,
    lib: LocalLibrary,
    browse: BrowseState,
    onOpenBook: (DownloadedBook) -> Unit,
    onOpenSeries: (SeriesItem) -> Unit,
    onSettings: () -> Unit,
) {
    val books by lib.books.collectAsState()
    var tab by remember { mutableIntStateOf(if (books.isEmpty()) 1 else 0) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Home Library") },
                actions = {
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings", tint = Color.White) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest, titleContentColor = Color.White),
            )
        },
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            TabRow(selectedTabIndex = tab, containerColor = ForestLight, contentColor = Forest) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, modifier = Modifier.height(60.dp)) {
                    Text("My Books (${books.size})", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                }
                Tab(selected = tab == 1, onClick = { tab = 1 }, modifier = Modifier.height(60.dp)) {
                    Text("Find Books", fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (tab == 0) {
                MyBooks(books, lib, onOpenBook, onFind = { tab = 1 })
            } else {
                FindBooks(api, lib, browse, books, onOpenSeries)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MyBooks(books: List<DownloadedBook>, lib: LocalLibrary, onOpen: (DownloadedBook) -> Unit, onFind: () -> Unit) {
    var toRemove by remember { mutableStateOf<DownloadedBook?>(null) }
    if (books.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(
                "No books on this phone yet.",
                style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "Find a book in the library and tap Download. It will then be here, ready to read even without internet.",
                style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(24.dp))
            Button(onClick = onFind, modifier = Modifier.height(60.dp)) { Text("Find Books", fontSize = 22.sp) }
        }
        return
    }
    val sorted = remember(books) { books.sortedByDescending { maxOf(it.lastOpened, it.addedAt) } }
    val gridState = rememberLazyGridState()
    LazyVerticalGrid(
        columns = GridCells.Adaptive(150.dp),
        state = gridState,
        contentPadding = PaddingValues(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
        modifier = Modifier.fillMaxSize(),
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Text("Tap a book to read. Press and hold to remove it from the phone.", style = MaterialTheme.typography.bodySmall)
        }
        items(sorted, key = { it.chapterId }) { book ->
            Column(
                Modifier.combinedClickable(onClick = { onOpen(book) }, onLongClick = { toRemove = book }),
            ) {
                Cover("local-${book.seriesId}", book.title, Modifier.fillMaxWidth()) {
                    CoverCache.decode(lib.cover(book.seriesId))
                }
                Spacer(Modifier.height(6.dp))
                Text(book.title, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (book.author.isNotBlank()) {
                    Text(book.author, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.height(4.dp))
                when {
                    book.finished -> Text("Finished", style = MaterialTheme.typography.labelMedium, color = Forest)
                    book.lastOpened == 0L -> Text("Not started", style = MaterialTheme.typography.labelMedium, color = Color.Gray)
                    else -> {
                        LinearProgressIndicator(
                            progress = { book.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().height(6.dp),
                            color = Forest,
                        )
                        Text("${(book.progress * 100).toInt()}% read", style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }

    toRemove?.let { book ->
        AlertDialog(
            onDismissRequest = { toRemove = null },
            title = { Text("Remove from phone?") },
            text = { Text("\"${book.title}\" will be deleted from this phone. It stays in the library, so you can download it again any time.") },
            confirmButton = {
                Button(onClick = { lib.remove(book); toRemove = null }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = { toRemove = null }) { Text("Keep it") } },
        )
    }
}

@Composable
private fun FindBooks(
    api: KavitaApi,
    lib: LocalLibrary,
    browse: BrowseState,
    books: List<DownloadedBook>,
    onOpenSeries: (SeriesItem) -> Unit,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { browse.ensureLoaded() }
    LaunchedEffect(browse) {
        snapshotFlow { browse.grid.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last -> if (last >= browse.items.size - 8) browse.loadMore() }
    }
    val onPhone = remember(books) { books.map { it.seriesId }.toSet() }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = browse.query,
            onValueChange = { browse.search(it) },
            singleLine = true,
            placeholder = { Text("Search by title") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (browse.query.isNotEmpty()) {
                    IconButton(onClick = { browse.search("") }) { Icon(Icons.Filled.Clear, "Clear search") }
                }
            },
            textStyle = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp),
        )
        if (browse.libraries.size > 1) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    selected = browse.selectedLib == null, onClick = { browse.pickLibrary(null) },
                    label = { Text("All", fontSize = 18.sp) }, modifier = Modifier.height(44.dp),
                )
                browse.libraries.forEach { l ->
                    FilterChip(
                        selected = browse.selectedLib == l.id, onClick = { browse.pickLibrary(l.id) },
                        label = { Text(l.name, fontSize = 18.sp) }, modifier = Modifier.height(44.dp),
                    )
                }
            }
        }

        val err = browse.error
        when {
            err != null && browse.items.isEmpty() -> Column(
                Modifier.fillMaxSize().padding(28.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(err, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                Spacer(Modifier.height(10.dp))
                Text(
                    "Books already on the phone are still in My Books.",
                    style = MaterialTheme.typography.bodyMedium, textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(20.dp))
                Button(onClick = { browse.refresh() }, modifier = Modifier.height(56.dp)) { Text("Try again") }
            }
            browse.items.isEmpty() && browse.loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            browse.items.isEmpty() && browse.end -> Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
                Text(
                    if (browse.query.isBlank()) "No books found in the library." else "No books match \"${browse.query}\".",
                    style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                )
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(150.dp),
                state = browse.grid,
                contentPadding = PaddingValues(14.dp),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                modifier = Modifier.fillMaxSize(),
            ) {
                items(browse.items, key = { it.id }) { s ->
                    Column(Modifier.clickable { onOpenSeries(s) }) {
                        Cover("remote-${s.id}", s.name, Modifier.fillMaxWidth()) {
                            remoteCover(api, File(context.cacheDir, "covers"), lib, s.id)
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(s.name, style = MaterialTheme.typography.titleSmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (s.id in onPhone) {
                            Text("✓ On this phone", style = MaterialTheme.typography.labelMedium, color = Forest)
                        }
                    }
                }
                if (browse.loading || (err != null)) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                            if (err != null) {
                                TextButton(onClick = { browse.refresh() }) { Text("Couldn't load more. Try again") }
                            } else {
                                CircularProgressIndicator()
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Cover from Kavita, cached on disk; prefers the copy saved with a downloaded book. */
fun remoteCover(api: KavitaApi, cacheDir: File, lib: LocalLibrary, seriesId: Int): androidx.compose.ui.graphics.ImageBitmap? {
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
