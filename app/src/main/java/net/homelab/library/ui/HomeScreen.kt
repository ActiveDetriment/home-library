package net.homelab.library.ui

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Surface
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import net.homelab.library.data.DownloadedBook
import net.homelab.library.data.KCollection
import net.homelab.library.data.KavitaApi
import net.homelab.library.data.Library
import net.homelab.library.data.Person
import net.homelab.library.data.LocalLibrary
import net.homelab.library.data.Prefs
import net.homelab.library.data.SeriesItem
import net.homelab.library.data.SeriesQuery
import net.homelab.library.data.Tag

/** State for the Find tab: search text, library, sort, plus the result list. */
class FindState(private val api: KavitaApi, private val prefs: Prefs) {
    private val scope = MainScope()
    var query by mutableStateOf("")
        private set
    var sort by mutableStateOf(SeriesQuery.Sort.Title)
        private set
    var libraries by mutableStateOf<List<Library>>(emptyList())
        private set
    var selectedLib by mutableStateOf<Int?>(null)
        private set
    var collections by mutableStateOf<List<KCollection>>(emptyList())
        private set
    var genres by mutableStateOf<List<Tag>>(emptyList())
        private set
    private var searchJob: Job? = null

    private fun libIds(): List<Int> = selectedLib?.let { listOf(it) } ?: libraries.map { it.id }

    /** Authors whose name matches the search text (shown as buttons above the results). */
    var matchingAuthors by mutableStateOf<List<Person>>(emptyList())
        private set
    var allAuthors by mutableStateOf<List<Person>>(emptyList())
        private set
    /** How many books Kavita says match (no search), or -1. */
    var total by mutableIntStateOf(-1)
        private set

    val paged = PagedSeries { p, s ->
        val q = query.trim()
        if (q.isBlank()) {
            matchingAuthors = emptyList()
            val (list, n) = api.seriesWithTotal(p, s, SeriesQuery(libraryIds = libIds(), sort = sort))
            if (p == 1) total = n
            list
        } else if (p > 1) {
            emptyList() // searches return everything on the first page
        } else {
            // Title matches, plus every book by an author whose name matches.
            val (hits, people) = runCatching { api.search(q) }.getOrDefault(emptyList<SeriesItem>() to emptyList<Person>())
            val authors = people.take(8)
            matchingAuthors = authors
            val ids = libIds()
            val byTitle = api.series(1, 500, SeriesQuery(text = q, libraryIds = ids, sort = sort))
            val byAuthor = if (authors.isEmpty()) emptyList()
            else api.series(1, 500, SeriesQuery(writerIds = authors.map { it.id }, libraryIds = ids, sort = sort))
            val extra = hits.filter { ids.isEmpty() || it.libraryId in ids }
            (byTitle + byAuthor + extra).distinctBy { it.id }
        }
    }

    fun loadAuthors(onDone: () -> Unit) {
        if (allAuthors.isNotEmpty()) { onDone(); return }
        scope.launch {
            allAuthors = runCatching { api.authors() }.getOrDefault(emptyList())
            onDone()
        }
    }

    private var extrasJob: Job? = null

    /**
     * Loads the library buttons, collections and genres. Runs on its own, so a search or
     * sort tapped while the first page is still loading can't cancel it (that used to leave
     * the library buttons missing until the app was restarted). Retried each time Find opens.
     */
    private fun loadExtras() {
        if (extrasJob?.isActive == true) return
        if (libraries.isNotEmpty() && collections.isNotEmpty() && genres.isNotEmpty()) return
        extrasJob = scope.launch {
            if (libraries.isEmpty()) {
                // Only ebook-type libraries (Book, Light Novel) get a button.
                val libs = runCatching { api.libraries() }.getOrNull()?.filter { it.type == 2 || it.type == 4 }
                if (!libs.isNullOrEmpty()) {
                    libraries = libs
                    // Restore the library picked last time, if it still exists.
                    val saved = prefs.findLibrary
                    val restored = libs.firstOrNull { it.id == saved }?.id
                    if (restored != selectedLib) {
                        selectedLib = restored
                        paged.refresh()
                    }
                }
            }
            if (collections.isEmpty()) collections = runCatching { api.collections() }.getOrDefault(emptyList())
            if (genres.isEmpty()) genres = runCatching { api.genres(libIds()) }.getOrDefault(emptyList())
        }
    }

    fun ensureLoaded() {
        loadExtras()
        if (paged.items.isEmpty() && paged.error == null && !paged.loading) paged.refresh()
    }

    fun search(q: String) {
        query = q
        searchJob?.cancel()
        searchJob = scope.launch {
            delay(500)
            paged.refresh()
            paged.scrollToTop()
        }
    }

    fun pickLibrary(id: Int?) {
        selectedLib = id
        prefs.findLibrary = id ?: -1
        genres = emptyList()
        loadExtras()
        paged.refresh()
        paged.scrollToTop()
    }
    fun pickSort(s: SeriesQuery.Sort) { sort = s; paged.refresh(); paged.scrollToTop() }
}

/** Everything the home tabs need to remember while you visit other screens. */
class HomeState(api: KavitaApi, prefs: Prefs) {
    var tab by mutableIntStateOf(-1)
    val find = FindState(api, prefs)
    val favorites = PagedSeries { p, s -> api.favorites(p, s) }
    val history = PagedSeries { p, s -> api.series(p, s, SeriesQuery(onlyStarted = true, sort = SeriesQuery.Sort.LastRead)) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    api: KavitaApi,
    lib: LocalLibrary,
    prefs: Prefs,
    state: HomeState,
    onOpenBook: (DownloadedBook) -> Unit,
    onOpenSeries: (SeriesItem) -> Unit,
    onOpenList: (String, SeriesQuery) -> Unit,
    onSettings: () -> Unit,
) {
    val all by lib.books.collectAsState()
    val saved = remember(all) { all.filter { it.saved } }
    val tab = if (state.tab < 0) (if (saved.isEmpty()) 1 else 0) else state.tab.coerceIn(0, 3)
    val titles = listOf("My Books", "Find Books", "Favorites", "History")

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(titles[tab], maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                        if (tab == 1 && state.find.libraries.size > 1) {
                            Spacer(Modifier.width(8.dp))
                            LibraryDropdown(state.find)
                        }
                    }
                },
                actions = {
                    IconButton(onClick = onSettings) { Icon(Icons.Filled.Settings, "Settings", tint = Color.White) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest, titleContentColor = Color.White),
            )
        },
        bottomBar = {
            NavigationBar(containerColor = ForestLight) {
                val icons = listOf(Icons.Filled.Home, Icons.Filled.Search, Icons.Filled.Favorite, Icons.AutoMirrored.Filled.List)
                val labels = listOf("My Books", "Find", "Favorites", "History")
                labels.forEachIndexed { i, label ->
                    NavigationBarItem(
                        selected = tab == i,
                        onClick = { state.tab = i },
                        icon = { Icon(icons[i], contentDescription = null) },
                        label = { Text(label, fontSize = 15.sp, maxLines = 1) },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = Color.White,
                            indicatorColor = Forest,
                            selectedTextColor = Forest,
                        ),
                    )
                }
            }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> MyBooks(
                    saved, lib, prefs, onOpenBook,
                    onDetails = { b -> onOpenSeries(SeriesItem(b.seriesId, b.seriesName.ifBlank { b.title }, b.libraryId, 0)) },
                    onFind = { state.tab = 1 },
                )
                1 -> FindBooks(api, lib, state.find, onOpenSeries, onOpenList)
                2 -> {
                    LaunchedEffect(Unit) { state.favorites.refreshIfStale(10_000) }
                    SeriesGrid(
                        state.favorites, api, lib,
                        emptyText = "No favorites yet.\n\nOpen any book and tap \"Add to Favorites\".",
                        showProgress = true, onOpen = onOpenSeries,
                    )
                }
                else -> {
                    LaunchedEffect(Unit) { state.history.refreshIfStale(10_000) }
                    SeriesGrid(
                        state.history, api, lib,
                        emptyText = "Nothing read yet. Books you start (here or on the Kavita website) show up here.",
                        showProgress = true, onOpen = onOpenSeries,
                        errorExtra = { LocalHistory(all, onOpenBook) },
                    )
                }
            }
        }
    }
}

/** Offline fallback for History: books opened on this phone. */
@Composable
private fun LocalHistory(all: List<DownloadedBook>, onOpenBook: (DownloadedBook) -> Unit) {
    val recent = remember(all) { all.filter { it.lastOpened > 0 }.sortedByDescending { it.lastOpened }.take(10) }
    if (recent.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Text("Recently read on this phone", style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        LazyColumn(Modifier.heightIn(max = 400.dp)) {
            items(recent, key = { it.chapterId }) { b ->
                Row(
                    Modifier.fillMaxWidth().clickable { onOpenBook(b) }.padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(b.title, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f), maxLines = 2)
                    Text("${(b.progress * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                }
                HorizontalDivider()
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MyBooks(
    allSaved: List<DownloadedBook>,
    lib: LocalLibrary,
    prefs: Prefs,
    onOpen: (DownloadedBook) -> Unit,
    onDetails: (DownloadedBook) -> Unit,
    onFind: () -> Unit,
) {
    val context = LocalContext.current
    var chosen by remember { mutableStateOf<DownloadedBook?>(null) }
    var confirmRemove by remember { mutableStateOf<DownloadedBook?>(null) }
    var phoneFiles by remember { mutableStateOf(false) }
    var filter by remember { mutableStateOf("all") }
    var importing by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            importing = true
            lib.importFiles(uris) { msg ->
                importing = false
                Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
            }
        }
    }
    val pick = {
        picker.launch(
            arrayOf(
                "application/epub+zip", "application/pdf", "text/plain", "text/html",
                "application/x-fictionbook+xml", "application/zip", "application/x-cbz", "application/vnd.comicbook+zip",
                "application/x-cbr", "application/vnd.comicbook-rar", "application/x-rar-compressed",
                "application/x-mobipocket-ebook", "application/octet-stream",
            ),
        )
    }

    val source = allSaved.filter { it.local == phoneFiles }
    val books = remember(source, filter, prefs.myBooksSort) {
        source
            .filter {
                when (filter) {
                    "reading" -> !it.finished && it.lastOpened > 0
                    "unread" -> it.lastOpened == 0L
                    "finished" -> it.finished
                    else -> true
                }
            }
            .let { list ->
                when (prefs.myBooksSort) {
                    "title" -> list.sortedBy { it.title.lowercase() }
                    "author" -> list.sortedWith(compareBy({ it.author.lowercase().ifBlank { "~" } }, { it.title.lowercase() }))
                    else -> list.sortedByDescending { maxOf(it.lastOpened, it.addedAt) }
                }
            }
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FindChip("From the library", !phoneFiles) { phoneFiles = false }
            FindChip("Phone files", phoneFiles) { phoneFiles = true }
        }
        if (source.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FindChip("Recent", prefs.myBooksSort == "recent") { prefs.myBooksSort = "recent" }
                FindChip("Title", prefs.myBooksSort == "title") { prefs.myBooksSort = "title" }
                FindChip("Author", prefs.myBooksSort == "author") { prefs.myBooksSort = "author" }
                Spacer(Modifier.width(8.dp))
                FindChip("All", filter == "all") { filter = "all" }
                FindChip("Reading", filter == "reading") { filter = "reading" }
                FindChip("Not started", filter == "unread") { filter = "unread" }
                FindChip("Finished", filter == "finished") { filter = "finished" }
            }
        }
        if (phoneFiles) {
            Button(
                onClick = pick, enabled = !importing,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp).height(56.dp),
            ) { Text(if (importing) "Adding…" else "Add books from this phone") }
        }

        if (source.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (phoneFiles) {
                    Text("No phone files yet.", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Books already on this phone (for example in Downloads) can be added with the button above: " +
                            "EPUB, PDF, TXT, FB2, HTML and comics (CBZ/CBR). " +
                            "You can also choose \"Open with Home Library\" from a file manager.",
                        style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                    )
                } else {
                    Text("No books on this phone yet.", style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Find a book and tap \"Download to phone\". It will then be here, ready to read even without internet.",
                        style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(24.dp))
                    Button(onClick = onFind, modifier = Modifier.height(60.dp)) { Text("Find Books", fontSize = 22.sp) }
                }
            }
        } else if (books.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(28.dp), contentAlignment = Alignment.Center) {
                Text("No books match that filter.", style = MaterialTheme.typography.bodyLarge)
            }
        } else {
            BookGrid(books, lib, onOpen, onLongPress = { chosen = it })
        }
    }

    chosen?.let { book ->
        AlertDialog(
            onDismissRequest = { chosen = null },
            title = { Text(book.title, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(onClick = { chosen = null; onOpen(book) }, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Read") }
                    if (!book.local) {
                        OutlinedButton(onClick = { chosen = null; onDetails(book) }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                            Text("Book details")
                        }
                    }
                    OutlinedButton(onClick = { chosen = null; confirmRemove = book }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Text("Remove from phone")
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { chosen = null }) { Text("Cancel") } },
        )
    }

    confirmRemove?.let { book ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove from phone?") },
            text = {
                Text(
                    if (book.local) "\"${book.title}\" will be removed from Home Library. The original file on your phone isn't touched."
                    else "\"${book.title}\" will be deleted from this phone. It stays in the library, so you can download it again any time.",
                )
            },
            confirmButton = { Button(onClick = { lib.remove(book); confirmRemove = null }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Keep it") } },
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun BookGrid(
    books: List<DownloadedBook>,
    lib: LocalLibrary,
    onOpen: (DownloadedBook) -> Unit,
    onLongPress: (DownloadedBook) -> Unit,
) {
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
            Text("Tap a book to read. Press and hold for more options.", style = MaterialTheme.typography.bodySmall)
        }
        items(books, key = { it.chapterId }) { book ->
            Column(Modifier.combinedClickable(onClick = { onOpen(book) }, onLongClick = { onLongPress(book) })) {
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
}

@Composable
private fun FindBooks(
    api: KavitaApi,
    lib: LocalLibrary,
    find: FindState,
    onOpenSeries: (SeriesItem) -> Unit,
    onOpenList: (String, SeriesQuery) -> Unit,
) {
    LaunchedEffect(Unit) { find.ensureLoaded() }
    var picker by remember { mutableStateOf<String?>(null) } // "collections" or "genres"

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = find.query,
            onValueChange = { find.search(it) },
            singleLine = true,
            placeholder = { Text("Search by title or author") },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                if (find.query.isNotEmpty()) {
                    IconButton(onClick = { find.search("") }) { Icon(Icons.Filled.Clear, "Clear search") }
                }
            },
            textStyle = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 12.dp),
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FindChip("A–Z", find.sort == SeriesQuery.Sort.Title) { find.pickSort(SeriesQuery.Sort.Title) }
            FindChip("Newest", find.sort == SeriesQuery.Sort.Newest) { find.pickSort(SeriesQuery.Sort.Newest) }
            FindChip("My top rated", find.sort == SeriesQuery.Sort.MyRating) { find.pickSort(SeriesQuery.Sort.MyRating) }
            OutlinedButton(onClick = { find.loadAuthors { picker = "authors" } }, modifier = Modifier.height(44.dp)) {
                Text("Authors", fontSize = 17.sp)
            }
            if (find.genres.isNotEmpty()) {
                OutlinedButton(onClick = { picker = "genres" }, modifier = Modifier.height(44.dp)) { Text("Genres", fontSize = 17.sp) }
            }
            if (find.collections.isNotEmpty()) {
                OutlinedButton(onClick = { picker = "collections" }, modifier = Modifier.height(44.dp)) { Text("Collections", fontSize = 17.sp) }
            }
        }
        }
        if (find.query.isBlank() && find.total >= 0) {
            Text(
                if (find.total == 1) "1 book" else "${find.total} books",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
        if (find.query.isNotBlank() && find.matchingAuthors.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Authors:", style = MaterialTheme.typography.titleSmall)
                find.matchingAuthors.forEach { a ->
                    OutlinedButton(onClick = { onOpenList("Books by ${a.name}", SeriesQuery(writerId = a.id)) }, modifier = Modifier.height(44.dp)) {
                        Text(a.name, fontSize = 17.sp, maxLines = 1)
                    }
                }
            }
        }
        SeriesGrid(
            find.paged, api, lib,
            emptyText = if (find.query.isBlank()) "No books found in the library." else "No books or authors match \"${find.query}\".",
            showProgress = true,
            onOpen = onOpenSeries,
        )
    }

    when (picker) {
        "authors" -> if (find.allAuthors.isEmpty()) {
            AlertDialog(
                onDismissRequest = { picker = null },
                title = { Text("Authors") },
                text = { Text("Couldn't load the list of authors. Check the connection and try again.") },
                confirmButton = { TextButton(onClick = { picker = null }) { Text("OK") } },
            )
        } else {
            PickerDialog("Authors", find.allAuthors.map { it.id to it.name }, onDismiss = { picker = null }) { id, name ->
                picker = null
                onOpenList("Books by $name", SeriesQuery(writerId = id))
            }
        }
        "genres" -> PickerDialog("Genres", find.genres.map { it.id to it.title }, onDismiss = { picker = null }) { id, title ->
            picker = null
            onOpenList(title, SeriesQuery(genreId = id))
        }
        "collections" -> PickerDialog(
            "Collections", find.collections.map { it.id to "${it.title} (${it.itemCount})" }, onDismiss = { picker = null },
        ) { id, _ ->
            picker = null
            val title = find.collections.firstOrNull { it.id == id }?.title ?: "Collection"
            onOpenList(title, SeriesQuery(collectionId = id))
        }
    }
}

/** "My Ebooks ▾" button in the top bar; picks which Kavita library Find shows. */
@Composable
private fun LibraryDropdown(find: FindState) {
    var open by remember { mutableStateOf(false) }
    val current = find.libraries.firstOrNull { it.id == find.selectedLib }?.name ?: "All libraries"
    Box {
        Surface(
            onClick = { open = true },
            shape = RoundedCornerShape(20.dp),
            color = Color.White.copy(alpha = 0.18f),
            contentColor = Color.White,
        ) {
            Row(Modifier.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(current, fontSize = 17.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
                Icon(Icons.Filled.ArrowDropDown, contentDescription = "Choose library")
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("All libraries", fontSize = 19.sp) },
                onClick = { open = false; find.pickLibrary(null) },
                trailingIcon = { if (find.selectedLib == null) Icon(Icons.Filled.Check, null) },
            )
            find.libraries.forEach { l ->
                DropdownMenuItem(
                    text = { Text(l.name, fontSize = 19.sp) },
                    onClick = { open = false; find.pickLibrary(l.id) },
                    trailingIcon = { if (find.selectedLib == l.id) Icon(Icons.Filled.Check, null) },
                )
            }
        }
    }
}

@Composable
private fun FindChip(label: String, selected: Boolean, onClick: () -> Unit) {
    FilterChip(selected = selected, onClick = onClick, label = { Text(label, fontSize = 17.sp) }, modifier = Modifier.height(44.dp))
}

@Composable
private fun PickerDialog(title: String, options: List<Pair<Int, String>>, onDismiss: () -> Unit, onPick: (Int, String) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(options, key = { it.first }) { (id, label) ->
                    Text(
                        label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium,
                        modifier = Modifier.fillMaxWidth().clickable { onPick(id, label) }.padding(vertical = 14.dp),
                    )
                    HorizontalDivider()
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
