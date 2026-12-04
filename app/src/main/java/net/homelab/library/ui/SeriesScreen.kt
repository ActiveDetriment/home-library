package net.homelab.library.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.homelab.library.data.ApiException
import net.homelab.library.data.BookEntry
import net.homelab.library.data.DlState
import net.homelab.library.data.DownloadedBook
import net.homelab.library.data.KavitaApi
import net.homelab.library.data.LocalLibrary
import net.homelab.library.data.SeriesDetail
import net.homelab.library.data.SeriesItem
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeriesScreen(
    item: SeriesItem,
    api: KavitaApi,
    lib: LocalLibrary,
    onBack: () -> Unit,
    onRead: (DownloadedBook) -> Unit,
) {
    val context = LocalContext.current
    var entries by remember { mutableStateOf<List<BookEntry>?>(null) }
    var detail by remember { mutableStateOf<SeriesDetail?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    val downloaded by lib.books.collectAsState()
    val downloads by lib.downloads.collectAsState()

    LaunchedEffect(item.id, attempt) {
        error = null
        try {
            entries = api.books(item.id, item.name)
            detail = runCatching { api.detail(item.id) }.getOrNull()
        } catch (e: Exception) {
            error = (e as? ApiException)?.message ?: "Couldn't load this book: ${e.message}"
        }
    }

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
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row {
                Cover("remote-${item.id}", item.name, Modifier.width(140.dp)) {
                    remoteCover(api, File(context.cacheDir, "covers"), lib, item.id)
                }
                Spacer(Modifier.width(16.dp))
                Column(Modifier.weight(1f)) {
                    Text(item.name, style = MaterialTheme.typography.titleLarge)
                    val authors = detail?.authors.orEmpty()
                    if (authors.isNotEmpty()) {
                        Spacer(Modifier.height(6.dp))
                        Text("by ${authors.joinToString(", ")}", style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }

            val summary = detail?.summary.orEmpty()
            if (summary.isNotBlank()) {
                var expanded by remember { mutableStateOf(false) }
                Column(Modifier.animateContentSize()) {
                    Text(
                        summary, style = MaterialTheme.typography.bodyMedium,
                        maxLines = if (expanded) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis,
                    )
                    TextButton(onClick = { expanded = !expanded }) { Text(if (expanded) "Show less" else "Read more") }
                }
            }

            val list = entries
            val err = error
            when {
                err != null -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Text(err, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Button(onClick = { attempt++ }) { Text("Try again") }
                }
                list == null -> Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                list.isEmpty() -> Text(
                    "This one can't be downloaded by the app (it isn't a single EPUB or PDF file).",
                    style = MaterialTheme.typography.bodyLarge,
                )
                else -> list.forEach { entry ->
                    val saved = downloaded.firstOrNull { it.chapterId == entry.chapterId }
                    BookRow(
                        entry = entry,
                        showTitle = list.size > 1,
                        saved = saved,
                        state = downloads[entry.chapterId],
                        onDownload = {
                            lib.clearFailed(entry.chapterId)
                            lib.startDownload(api, entry, item.libraryId, detail?.authors?.joinToString(", ").orEmpty())
                        },
                        onRead = { saved?.let(onRead) },
                    )
                }
            }
        }
    }
}

@Composable
private fun BookRow(
    entry: BookEntry,
    showTitle: Boolean,
    saved: DownloadedBook?,
    state: DlState?,
    onDownload: () -> Unit,
    onRead: () -> Unit,
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (showTitle) Text(entry.title, style = MaterialTheme.typography.titleMedium)
            val sizeMb = if (entry.bytes > 0) "%.1f MB".format(entry.bytes / 1_000_000.0) else ""
            Text(
                listOf(entry.format.uppercase(), sizeMb).filter { it.isNotBlank() }.joinToString("  ·  "),
                style = MaterialTheme.typography.bodySmall,
            )
            when {
                saved != null -> {
                    Button(onClick = onRead, modifier = Modifier.fillMaxWidth().height(60.dp)) {
                        Text(if (saved.lastOpened == 0L) "Read" else "Continue reading", fontSize = 22.sp)
                    }
                    Text("✓ Saved on this phone. Works without internet.", style = MaterialTheme.typography.bodySmall)
                }
                state is DlState.Running -> {
                    if (state.progress < 0f) {
                        LinearProgressIndicator(Modifier.fillMaxWidth().height(10.dp))
                        Text("Downloading…", style = MaterialTheme.typography.bodyLarge)
                    } else {
                        LinearProgressIndicator(progress = { state.progress }, modifier = Modifier.fillMaxWidth().height(10.dp))
                        Text("Downloading… ${(state.progress * 100).toInt()}%", style = MaterialTheme.typography.bodyLarge)
                    }
                }
                state is DlState.Failed -> {
                    Text(state.message, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyLarge)
                    OutlinedButton(onClick = onDownload, modifier = Modifier.fillMaxWidth().height(56.dp)) { Text("Try again") }
                }
                else -> Button(onClick = onDownload, modifier = Modifier.fillMaxWidth().height(60.dp)) {
                    Text("Download to phone", fontSize = 22.sp)
                }
            }
        }
    }
}
