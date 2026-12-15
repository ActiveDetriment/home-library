package net.homelab.library.ui

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.homelab.library.data.KavitaApi
import net.homelab.library.data.Library
import net.homelab.library.data.LocalLibrary
import net.homelab.library.data.Prefs
import net.homelab.library.data.StorageOption
import net.homelab.library.reader.LineSpacings
import net.homelab.library.reader.Margins
import net.homelab.library.reader.ReaderFonts
import net.homelab.library.reader.readerColors

private fun mb(bytes: Long): String = when {
    bytes >= 1_000_000_000 -> "%.1f GB".format(bytes / 1e9)
    else -> "${bytes / 1_000_000} MB"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(prefs: Prefs, api: KavitaApi, lib: LocalLibrary, onBack: () -> Unit, onSignedOut: () -> Unit, onShowTour: () -> Unit) {
    val context = LocalContext.current
    var confirmSignOut by remember { mutableStateOf(false) }
    var moveTo by remember { mutableStateOf<StorageOption?>(null) }
    var moving by remember { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    val books by lib.books.collectAsState()
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "?"
    }
    val options = remember(refresh) { lib.storageOptions() }
    // null = still loading, empty = couldn't reach the library
    val libraries by produceState<List<Library>?>(null) {
        value = runCatching { api.libraries() }.getOrDefault(emptyList())
    }
    val savedCount = books.count { it.saved }
    val savedBytes = remember(books, refresh) { lib.savedBytes() }
    val onlineBytes = remember(books, refresh) { lib.onlineBytes() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Settings") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back", tint = Color.White) }
                },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Forest, titleContentColor = Color.White),
            )
        },
    ) { pad ->
        Column(
            Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            // ------------------------------------------------ whole app
            Section("Text in the app")
            Choices(
                "Text size (menus, lists, buttons)",
                listOf(1.0f to "Normal", 1.15f to "Large", 1.3f to "Larger", 1.45f to "Largest"),
                prefs.uiScale,
            ) { prefs.uiScale = it }
            Choices("Font", listOf("standard" to "Standard", "atkinson" to "Extra clear (Atkinson)"), prefs.appFont) { prefs.appFont = it }
            Text(
                "Atkinson Hyperlegible was designed by the Braille Institute so letters like I, l and 1 are easy to tell apart.",
                style = MaterialTheme.typography.bodySmall,
            )

            HorizontalDivider()
            // ------------------------------------------------ libraries
            Section("Libraries")
            Text(
                "Every library is shown in Find, Favorites and History. Switch one off to hide its books in this app.",
                style = MaterialTheme.typography.bodySmall,
            )
            val libs = libraries
            when {
                libs == null -> Text("Loading…", style = MaterialTheme.typography.bodyLarge)
                libs.isEmpty() -> Text("Couldn't reach the library to list them. Try again later.", style = MaterialTheme.typography.bodyLarge)
                else -> {
                    val hidden = prefs.hiddenLibraries
                    val shownCount = libs.count { it.id !in hidden }
                    libs.forEach { l ->
                        val shown = l.id !in hidden
                        SwitchRow(
                            title = l.name,
                            description = if (shown) "Shown" else "Hidden",
                            checked = shown,
                            // Keep at least one library switched on.
                            enabled = !(shown && shownCount <= 1),
                        ) { on -> prefs.setLibraryHidden(l.id, !on) }
                    }
                }
            }

            HorizontalDivider()
            // ------------------------------------------------ reading
            Section("Reading")
            ReadingPreview(prefs)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Text size in books", style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                OutlinedButton(onClick = { prefs.textZoom = (prefs.textZoom - 15).coerceAtLeast(70) }) { Text("A−") }
                Text("  ${prefs.textZoom}%  ", style = MaterialTheme.typography.bodyLarge)
                OutlinedButton(onClick = { prefs.textZoom = (prefs.textZoom + 15).coerceAtMost(300) }) { Text("A+") }
            }
            Choices("Book font", ReaderFonts, prefs.readerFont) { prefs.readerFont = it }
            Choices(
                "Colours",
                listOf("day" to "Day", "sepia" to "Sepia", "grey" to "Grey", "night" to "Night"),
                prefs.theme,
            ) { prefs.theme = it }
            Choices("Line spacing", LineSpacings, prefs.lineSpacing) { prefs.lineSpacing = it }
            Choices("Margins", Margins, prefs.margin) { prefs.margin = it }
            SwitchRow("Justify text", "Straight right edge, like a printed book.", prefs.justify) { prefs.justify = it }
            SwitchRow("Keep the screen on", "The screen won't switch off while a book is open.", prefs.keepScreenOn) { prefs.keepScreenOn = it }

            HorizontalDivider()
            // ------------------------------------------------ moving through a book
            Section("Moving through a book")
            Choices(
                "How pages move",
                listOf("pages" to "Turn pages, like a book", "scroll" to "Scroll up and down, like a web page"),
                prefs.pageMode,
            ) { prefs.pageMode = it }
            SwitchRow(
                "Big Back and Next buttons",
                "Always-visible buttons at the bottom of the page. The easiest way to move around.",
                prefs.pageButtons,
            ) { prefs.pageButtons = it }
            SwitchRow("Swipe to turn pages", "Slide a finger sideways to turn the page (page mode only).", prefs.swipe) { prefs.swipe = it }
            Choices(
                "Tapping the left side of the page",
                listOf("zones" to "Goes back a page", "forward" to "Goes forward too"),
                prefs.tapMode,
            ) { prefs.tapMode = it }
            Text(
                "\"Goes forward too\" means a tap anywhere on the sides turns to the next page, so there's nothing to remember.",
                style = MaterialTheme.typography.bodySmall,
            )
            SwitchRow("Volume buttons turn pages", "Volume down = next page, volume up = previous.", prefs.volumeKeys) { prefs.volumeKeys = it }

            HorizontalDivider()
            // ------------------------------------------------ finishing
            Section("When I finish a book")
            Choices(
                "",
                listOf("ask" to "Ask me", "keep" to "Keep it", "remove" to "Remove it from the phone"),
                prefs.finishAction,
            ) { prefs.finishAction = it }
            Text("Only affects the phone. The book always stays in the library.", style = MaterialTheme.typography.bodySmall)

            HorizontalDivider()
            // ------------------------------------------------ storage
            Section("Storage")
            Text("$savedCount downloaded books use ${mb(savedBytes)}.", style = MaterialTheme.typography.bodyLarge)
            Text("Where to save downloaded books", style = MaterialTheme.typography.titleSmall)
            options.forEach { o ->
                val selected = o.root == prefs.storageRoot || (prefs.storageRoot.isBlank() && o.root.isBlank())
                Row(
                    Modifier.fillMaxWidth().clickable(enabled = !moving && !selected) { moveTo = o }.padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = selected, onClick = { if (!moving && !selected) moveTo = o })
                    Column(Modifier.weight(1f)) {
                        Text(o.label, style = MaterialTheme.typography.bodyLarge)
                        Text("${mb(o.freeBytes)} free", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            if (moving) Text("Moving books… please wait.", style = MaterialTheme.typography.bodyLarge, color = Forest)
            Text(
                "\"SD card\" only appears if the phone has one. Books on the SD card can only be read while the card is in the phone.",
                style = MaterialTheme.typography.bodySmall,
            )

            Spacer(Modifier.height(4.dp))
            Text("Books read online (not downloaded) use ${mb(onlineBytes)}.", style = MaterialTheme.typography.bodyLarge)
            Choices("Keep this many online books ready", listOf(3 to "3", 5 to "5", 10 to "10", 20 to "20"), prefs.onlineCopies) {
                prefs.onlineCopies = it
            }
            OutlinedButton(
                onClick = {
                    lib.clearOnline()
                    refresh++
                    Toast.makeText(context, "Online copies cleared.", Toast.LENGTH_SHORT).show()
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("Clear online copies now") }

            HorizontalDivider()
            // ------------------------------------------------ help
            Section("Help")
            OutlinedButton(onClick = onShowTour, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Text("Show the welcome guide again")
            }
            OutlinedButton(
                onClick = {
                    prefs.readerTipSeen = false
                    Toast.makeText(context, "The reading guide will show next time you open a book.", Toast.LENGTH_LONG).show()
                },
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("Show the reading guide again") }

            HorizontalDivider()
            // ------------------------------------------------ account
            Section("Library")
            Text(prefs.serverUrl, style = MaterialTheme.typography.bodyLarge)
            Text("Signed in as ${prefs.username}", style = MaterialTheme.typography.bodyLarge)
            OutlinedButton(onClick = { confirmSignOut = true }, modifier = Modifier.fillMaxWidth().height(56.dp)) {
                Text("Sign out")
            }

            HorizontalDivider()
            Text("Home Library version $version", style = MaterialTheme.typography.bodySmall)
            Text(
                "Fonts: Literata and Atkinson Hyperlegible, both under the SIL Open Font License.",
                style = MaterialTheme.typography.bodySmall,
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    moveTo?.let { target ->
        AlertDialog(
            onDismissRequest = { moveTo = null },
            title = { Text("Move books?") },
            text = { Text("Move your $savedCount downloaded books (${mb(savedBytes)}) to \"${target.label}\"? This can take a minute.") },
            confirmButton = {
                Button(onClick = {
                    moveTo = null
                    moving = true
                    lib.moveStorage(target.root) { msg ->
                        moving = false
                        refresh++
                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                    }
                }) { Text("Move them") }
            },
            dismissButton = { TextButton(onClick = { moveTo = null }) { Text("Cancel") } },
        )
    }

    if (confirmSignOut) {
        AlertDialog(
            onDismissRequest = { confirmSignOut = false },
            title = { Text("Sign out?") },
            text = { Text("Your downloaded books stay on the phone. You'll need the password to sign back in.") },
            confirmButton = {
                Button(onClick = { confirmSignOut = false; prefs.signOut(); onSignedOut() }) { Text("Sign out") }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Section(title: String) {
    Text(title, style = MaterialTheme.typography.titleLarge, color = Forest)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(label: String, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.titleSmall)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            options.forEach { (value, name) ->
                FilterChip(
                    selected = value == selected,
                    onClick = { onPick(value) },
                    label = { Text(name, fontSize = 17.sp) },
                    modifier = Modifier.height(44.dp),
                )
            }
        }
    }
}

@Composable
private fun SwitchRow(title: String, description: String, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(description, style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.width(12.dp))
        Switch(checked = checked, onCheckedChange = onChange, enabled = enabled)
    }
}

/** A small sample of how book pages will look with the current colours and spacing. */
@Composable
private fun ReadingPreview(prefs: Prefs) {
    val c = readerColors(prefs.theme)
    val family = when (prefs.readerFont) {
        "atkinson" -> Atkinson
        "serif", "literata", "book" -> FontFamily.Serif
        else -> FontFamily.SansSerif
    }
    val size = (18 * prefs.textZoom / 130f)
    Text(
        "The rain had stopped by the time Margaret reached the library steps, and the lamps along the street were just coming on. (Sample text)",
        color = c.fg, fontFamily = family, fontSize = size.sp, lineHeight = (size * prefs.lineSpacing).sp,
        modifier = Modifier
            .fillMaxWidth()
            .background(c.bg, RoundedCornerShape(10.dp))
            .padding(horizontal = (prefs.margin * 0.7f).dp, vertical = 14.dp),
    )
}
