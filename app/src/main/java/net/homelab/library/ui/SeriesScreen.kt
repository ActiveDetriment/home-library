package net.homelab.library.ui

import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import net.homelab.library.data.AgeRatings
import net.homelab.library.data.ApiException
import net.homelab.library.data.BookEntry
import net.homelab.library.data.DlState
import net.homelab.library.data.DownloadedBook
import net.homelab.library.data.KavitaApi
import net.homelab.library.data.LocalLibrary
import net.homelab.library.data.SeriesDetail
import net.homelab.library.data.SeriesInfo
import net.homelab.library.data.SeriesItem
import net.homelab.library.data.SeriesQuery
import java.io.File

private val Gold = Color(0xFFE0A800)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SeriesScreen(
    item: SeriesItem,
    api: KavitaApi,
    lib: LocalLibrary,
    onBack: () -> Unit,
    onRead: (DownloadedBook) -> Unit,
    onOpenSeries: (SeriesItem) -> Unit,
    onOpenList: (String, SeriesQuery) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<BookEntry>?>(null) }
    var detail by remember { mutableStateOf<SeriesDetail?>(null) }
    var info by remember { mutableStateOf<SeriesInfo?>(null) }
    var favorite by remember { mutableStateOf<Boolean?>(null) }
    var myRating by remember { mutableFloatStateOf(0f) }
    var othersRating by remember { mutableFloatStateOf(0f) }
    var related by remember { mutableStateOf<List<SeriesItem>>(emptyList()) }
    var byAuthor by remember { mutableStateOf<List<SeriesItem>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var pendingOpen by remember { mutableStateOf<Int?>(null) }
    val onPhone by lib.books.collectAsState()
    val downloads by lib.downloads.collectAsState()
    val localCopies = remember(onPhone, item.id) { onPhone.filter { it.seriesId == item.id } }

    LaunchedEffect(item.id, attempt) {
        error = null
        try {
            coroutineScope {
                val e = async { api.books(item.id, item.name) }
                val d = async { runCatching { api.detail(item.id) }.getOrNull() }
                val i = async { runCatching { api.seriesInfo(item.id) }.getOrNull() }
                val f = async { runCatching { api.isFavorite(item.id) }.getOrNull() }
                val a = async { runCatching { api.averageRating(item.id) }.getOrDefault(0f) }
                val r = async { runCatching { api.related(item.id) }.getOrDefault(emptyList()) }
                entries = e.await()
                detail = d.await()
                info = i.await()
                info?.let { myRating = if (it.hasUserRated) it.userRating else 0f }
                favorite = f.await()
                othersRating = a.await()
                related = r.await().filter { it.id != item.id }
            }
            detail?.writers?.firstOrNull()?.let { w ->
                byAuthor = runCatching { api.series(1, 20, SeriesQuery(writerId = w.id)) }
                    .getOrDefault(emptyList()).filter { it.id != item.id }
            }
        } catch (e: Exception) {
            error = (e as? ApiException)?.message ?: "Couldn't load this book: ${e.message}"
        }
    }

    // "Read now" fetches a temporary copy; open the reader as soon as it's ready.
    LaunchedEffect(pendingOpen, onPhone) {
        val id = pendingOpen ?: return@LaunchedEffect
        val ready = onPhone.firstOrNull { it.chapterId == id }
        if (ready != null) {
            pendingOpen = null
            onRead(ready)
        } else if (downloads[id] is DlState.Failed) {
            pendingOpen = null
        }
    }

    fun toast(msg: String) = Toast.makeText(context, msg, Toast.LENGTH_LONG).show()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(item.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest, titleContentColor = Color.White),
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            // ---- Cover, title, author, rating
            Row {
                Cover("remote-${item.id}", item.name, Modifier.width(140.dp)) {
                    remoteCover(api, File(context.cacheDir, "covers"), lib, item.id)
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(item.name, style = MaterialTheme.typography.titleLarge)
                    val writers = detail?.writers.orEmpty()
                    if (writers.isNotEmpty()) {
                        Text("by", style = MaterialTheme.typography.bodyMedium)
                        writers.take(3).forEach { w ->
                            Text(
                                w.name, style = MaterialTheme.typography.bodyLarge, color = Forest,
                                fontWeight = FontWeight.SemiBold, textDecoration = TextDecoration.Underline,
                                modifier = Modifier.clickable { onOpenList("Books by ${w.name}", SeriesQuery(writerId = w.id)) },
                            )
                        }
                    }
                    if (othersRating > 0f) {
                        Text("Others rate it ★ ${"%.1f".format(othersRating)}", style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }

            Column {
                Text(if (myRating > 0f) "Your rating" else "Tap to rate", style = MaterialTheme.typography.bodyMedium)
                StarRow(myRating) { stars ->
                    val old = myRating
                    myRating = stars.toFloat()
                    scope.launch {
                        runCatching { api.rate(item.id, stars.toFloat()) }
                            .onFailure { myRating = old; toast("Couldn't save the rating. Check the connection.") }
                    }
                }
            }

            // ---- Favorite
            val fav = favorite
            if (fav != null) {
                val onToggle: () -> Unit = {
                    favorite = !fav
                    scope.launch {
                        runCatching { api.setFavorite(item.id, !fav) }
                            .onFailure { favorite = fav; toast("Couldn't change Favorites. Check the connection.") }
                    }
                }
                if (fav) {
                    Button(
                        onClick = onToggle, modifier = Modifier.fillMaxWidth().height(56.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFB3261E)),
                    ) {
                        Icon(Icons.Filled.Favorite, null)
                        Spacer(Modifier.width(8.dp))
                        Text("In Favorites (tap to remove)", fontSize = 18.sp)
                    }
                } else {
                    OutlinedButton(onClick = onToggle, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                        Icon(Icons.Filled.Favorite, null, tint = Color(0xFFB3261E))
                        Spacer(Modifier.width(8.dp))
                        Text("Add to Favorites", fontSize = 18.sp)
                    }
                }
            }

            // ---- Progress
            info?.let { inf ->
                if (inf.pagesRead > 0) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            if (inf.percentRead >= 100) "You've finished this." else "You've read ${inf.percentRead}%",
                            style = MaterialTheme.typography.titleSmall,
                        )
                        LinearProgressIndicator(
                            progress = { inf.percentRead / 100f },
                            modifier = Modifier.fillMaxWidth().height(8.dp), color = Forest,
                        )
                    }
                }
            }

            // ---- Books (read online / download)
            val list = entries
            val err = error
            when {
                err != null -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(err, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { attempt++ }) { Text("Try again") }
                    if (localCopies.isNotEmpty()) {
                        Spacer(Modifier.height(12.dp))
                        localCopies.forEach { b ->
                            Button(onClick = { onRead(b) }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                                Text("Read \"${b.title}\" (on this phone)", maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                list == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                list.isEmpty() -> Text(
                    "This one can't be opened by the app (it isn't a single EPUB or PDF file).",
                    style = MaterialTheme.typography.bodyLarge,
                )
                else -> Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (list.size > 1) {
                        val done = list.count { it.finished }
                        Text("Books in this series (${list.size})", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (done == 0) "Listed in reading order." else "You've finished $done of ${list.size}.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        // The book to read next: one in progress, else the first not finished.
                        val upNext = list.firstOrNull { it.pagesRead > 0 && !it.finished } ?: list.firstOrNull { !it.finished }
                        if (upNext != null && (done > 0 || upNext.pagesRead > 0)) {
                            val local = onPhone.firstOrNull { it.chapterId == upNext.chapterId }
                            Button(
                                onClick = {
                                    if (local != null) onRead(local) else {
                                        lib.clearFailed(upNext.chapterId)
                                        pendingOpen = upNext.chapterId
                                        lib.fetch(api, upNext, item.libraryId, detail?.authors?.joinToString(", ").orEmpty(), item.name, forReading = true)
                                    }
                                },
                                modifier = Modifier.fillMaxWidth().heightIn(min = 60.dp),
                            ) {
                                Text("Continue the series: Book ${upNext.number}", fontSize = 19.sp, textAlign = TextAlign.Center)
                            }
                        }
                    }
                    list.forEach { entry ->
                        val local = onPhone.firstOrNull { it.chapterId == entry.chapterId }
                        val author = detail?.authors?.joinToString(", ").orEmpty()
                        BookRow(
                            entry = entry,
                            showTitle = list.size > 1,
                            local = local,
                            state = downloads[entry.chapterId],
                            onReadNow = {
                                if (local != null) onRead(local) else {
                                    lib.clearFailed(entry.chapterId)
                                    pendingOpen = entry.chapterId
                                    lib.fetch(api, entry, item.libraryId, author, item.name, forReading = true)
                                }
                            },
                            onDownload = {
                                lib.clearFailed(entry.chapterId)
                                lib.fetch(api, entry, item.libraryId, author, item.name, forReading = false)
                            },
                            onRemove = { local?.let { lib.remove(it) } },
                        )
                    }
                }
            }

            // ---- Facts and genres
            val d = detail
            val inf = info
            val facts = buildList {
                if (d != null && d.releaseYear > 0) add("Published ${d.releaseYear}")
                if (inf != null && inf.avgHoursToRead > 0f) add("About ${readTime(inf.avgHoursToRead)} to read")
                if (inf != null && inf.wordCount > 0) add("%,d words".format(inf.wordCount))
                if (d != null) AgeRatings.label(d.ageRating)?.let { add(it) }
                if (d != null && d.language.isNotBlank()) add("Language: ${d.language.uppercase()}")
                if (d != null && d.publishers.isNotEmpty()) add(d.publishers.take(2).joinToString(", "))
            }
            if (facts.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    facts.forEach { f ->
                        Text(
                            f, style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier
                                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 6.dp),
                        )
                    }
                }
            }
            if (d != null && d.genres.isNotEmpty()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    d.genres.forEach { g ->
                        AssistChip(
                            onClick = { onOpenList(g.title, SeriesQuery(genreId = g.id)) },
                            label = { Text(g.title, fontSize = 17.sp) },
                        )
                    }
                }
            }

            // ---- Description
            val summary = d?.summary.orEmpty()
            if (summary.isNotBlank()) {
                var expanded by remember { mutableStateOf(false) }
                Column(Modifier.animateContentSize()) {
                    Text("About this book", style = MaterialTheme.typography.titleMedium)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        summary, style = MaterialTheme.typography.bodyLarge,
                        maxLines = if (expanded) Int.MAX_VALUE else 6, overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Show less" else "Read more") }
                }
            }

            // ---- More in this series / by this author
            if (related.isNotEmpty()) {
                HorizontalDivider()
                Text("More in this series", style = MaterialTheme.typography.titleMedium)
                SeriesRow(related, api, lib, onOpen = onOpenSeries)
            }
            val firstWriter = d?.writers?.firstOrNull()
            if (firstWriter != null && byAuthor.isNotEmpty()) {
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("More by ${firstWriter.name}", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onOpenList("Books by ${firstWriter.name}", SeriesQuery(writerId = firstWriter.id)) }) {
                        Text("See all")
                    }
                }
                SeriesRow(byAuthor, api, lib, onOpen = onOpenSeries)
            }
            if (d != null && d.tags.isNotEmpty()) {
                Text("Tags: " + d.tags.joinToString(", ") { it.title }, style = MaterialTheme.typography.bodySmall)
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}

private fun readTime(hours: Float): String = when {
    hours < 1f -> "${(hours * 60).toInt().coerceAtLeast(5)} minutes"
    hours < 1.5f -> "1 hour"
    else -> "${hours.toInt()} hours"
}

@Composable
private fun StarRow(rating: Float, onRate: (Int) -> Unit) {
    Row {
        for (i in 1..5) {
            IconButton(onClick = { onRate(i) }, modifier = Modifier.size(52.dp)) {
                Icon(
                    Icons.Filled.Star,
                    contentDescription = "$i stars",
                    tint = if (rating >= i - 0.25f) Gold else Color(0xFFCCCCCC),
                    modifier = Modifier.size(40.dp),
                )
            }
        }
    }
}

@Composable
private fun BookRow(
    entry: BookEntry,
    showTitle: Boolean,
    local: DownloadedBook?,
    state: DlState?,
    onReadNow: () -> Unit,
    onDownload: () -> Unit,
    onRemove: () -> Unit,
) {
    var confirmRemove by remember { mutableStateOf(false) }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (showTitle) {
                if (entry.number.isNotBlank()) {
                    Text("Book ${entry.number}", style = MaterialTheme.typography.labelLarge, color = Forest)
                }
                Text(entry.title, style = MaterialTheme.typography.titleMedium)
                val status = when {
                    entry.finished -> "✓ Finished"
                    entry.pagesRead > 0 -> "${entry.percentRead}% read"
                    else -> ""
                }
                if (status.isNotBlank()) Text(status, style = MaterialTheme.typography.bodyMedium, color = Forest)
            }
            val sizeMb = if (entry.bytes > 0) "%.1f MB".format(entry.bytes / 1_000_000.0) else ""
            Text(
                listOf(entry.format.uppercase(), sizeMb).filter { it.isNotBlank() }.joinToString("  ·  "),
                style = MaterialTheme.typography.bodySmall,
            )
            when {
                state is DlState.Running -> {
                    val what = if (state.forReading) "Opening" else "Downloading"
                    if (state.progress < 0f) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(10.dp))
                        Text("$what…", style = MaterialTheme.typography.bodyLarge)
                    } else {
                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth().height(10.dp))
                        Text("$what… ${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.bodyLarge)
                    }
                }
                else -> {
                    if (state is DlState.Failed) {
                        Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
                    }
                    val started = local != null && local.lastOpened > 0
                    Button(onClick = onReadNow, modifier = Modifier.fillMaxWidth().height(60.dp)) {
                        Text(if (started) "Continue reading" else "Read now", fontSize = 22.sp)
                    }
                    if (local?.saved == true) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "✓ Saved on this phone. Works without internet.",
                                style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f),
                            )
                            TextButton(onClick = { confirmRemove = true }) { Text("Remove") }
                        }
                    } else {
                        OutlinedButton(onClick = onDownload, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                            Text("Download to phone (for reading offline)", fontSize = 17.sp, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
    }
    if (confirmRemove) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Remove from phone?") },
            text = { Text("It stays in the library. You can still read it online or download it again.") },
            confirmButton = { Button(onClick = { confirmRemove = false; onRemove() }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Keep it") } },
        )
    }
}
