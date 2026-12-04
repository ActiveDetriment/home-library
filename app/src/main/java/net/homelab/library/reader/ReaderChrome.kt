package net.homelab.library.reader

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import net.homelab.library.data.Bookmark
import net.homelab.library.data.Prefs

/** Colours for the reading themes. */
data class ReaderColors(val bg: Color, val fg: Color, val link: Color, val bgCss: String, val fgCss: String, val linkCss: String)

fun readerColors(theme: String): ReaderColors = when (theme) {
    "sepia" -> ReaderColors(Color(0xFFF4ECD8), Color(0xFF3B2F1E), Color(0xFF6B4A1E), "#F4ECD8", "#3B2F1E", "#6B4A1E")
    "grey" -> ReaderColors(Color(0xFF2B2B2B), Color(0xFFE6E6E6), Color(0xFF9CC3FF), "#2B2B2B", "#E6E6E6", "#9CC3FF")
    "night" -> ReaderColors(Color(0xFF000000), Color(0xFFD8D8D8), Color(0xFF8AB4F8), "#000000", "#D8D8D8", "#8AB4F8")
    else -> ReaderColors(Color(0xFFFFFFFF), Color(0xFF1A1A1A), Color(0xFF1A4F8B), "#FFFFFF", "#1A1A1A", "#1A4F8B")
}

val ReaderFonts = listOf(
    "book" to "Book's own",
    "literata" to "Literata",
    "atkinson" to "Atkinson (extra clear)",
    "serif" to "Serif",
    "sans" to "Plain",
)

val LineSpacings = listOf(1.3f to "Tight", 1.55f to "Normal", 1.8f to "Relaxed", 2.1f to "Extra")
val Margins = listOf(12 to "Narrow", 22 to "Normal", 38 to "Wide")

private val barColor = Color(0xF02E4A3B)
private val Forest = Color(0xFF2E4A3B)

fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}

/** Keeps the screen awake and applies the reader's brightness while a book is open. */
@Composable
fun ReaderWindowEffects(prefs: Prefs) {
    val activity = LocalContext.current.findActivity() ?: return
    val keepOn = prefs.keepScreenOn
    val brightness = prefs.brightness
    DisposableEffect(keepOn) {
        if (keepOn) activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { activity.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }
    DisposableEffect(brightness) {
        val lp = activity.window.attributes
        lp.screenBrightness = if (brightness < 0f) WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE else brightness
        activity.window.attributes = lp
        onDispose {
            val back = activity.window.attributes
            back.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            activity.window.attributes = back
        }
    }
}

/** Volume buttons turn pages while a reader is open (MainActivity forwards the key presses). */
object ReaderKeys {
    /** Called with true for "next page", false for "previous page". */
    var handler: ((Boolean) -> Unit)? = null
}

@Composable
fun VolumeKeyPaging(onTurn: (Boolean) -> Unit) {
    DisposableEffect(onTurn) {
        ReaderKeys.handler = onTurn
        onDispose { if (ReaderKeys.handler === onTurn) ReaderKeys.handler = null }
    }
}

/** Top bar shown when the middle of the page is tapped. */
@Composable
fun ReaderTopBar(title: String, onBack: () -> Unit, modifier: Modifier = Modifier) {
    Row(
        modifier
            .fillMaxWidth()
            .background(barColor)
            .pointerInput(Unit) { detectTapGestures { } }
            .padding(horizontal = 8.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = onBack,
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Forest),
        ) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("Back", fontSize = 18.sp)
        }
        Spacer(Modifier.width(12.dp))
        Text(
            title, color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
    }
}

/**
 * The reader menu: text size, colours, font, spacing, margins, brightness, plus [actions]
 * (Contents, Bookmarks, Read aloud…). [epub] = false hides the options that only apply to text.
 */
@Composable
fun ReaderSettingsPanel(
    prefs: Prefs,
    epub: Boolean,
    onChanged: () -> Unit,
    modifier: Modifier = Modifier,
    actions: @Composable ColumnScope.() -> Unit,
) {
    val maxH = (LocalConfiguration.current.screenHeightDp * 0.62f).dp
    Column(
        modifier
            .fillMaxWidth()
            .heightIn(max = maxH)
            .background(barColor)
            .pointerInput(Unit) { detectTapGestures { } }
            .verticalScroll(rememberScrollState())
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        actions()
        if (epub) {
            HorizontalDivider(color = Color.White.copy(alpha = 0.4f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Label("Text size")
                BigButton("A−", Modifier.weight(1f)) { prefs.textZoom = (prefs.textZoom - 15).coerceAtLeast(70); onChanged() }
                Spacer(Modifier.width(10.dp))
                Text("${prefs.textZoom}%", color = Color.White, fontSize = 18.sp)
                Spacer(Modifier.width(10.dp))
                BigButton("A+", Modifier.weight(1f)) { prefs.textZoom = (prefs.textZoom + 15).coerceAtMost(300); onChanged() }
            }
            ChoiceRow("Colours", listOf("day" to "Day", "sepia" to "Sepia", "grey" to "Grey", "night" to "Night"), prefs.theme) {
                prefs.theme = it; onChanged()
            }
            ChoiceRow("Font", ReaderFonts, prefs.readerFont) { prefs.readerFont = it; onChanged() }
            ChoiceRow("Spacing", LineSpacings, prefs.lineSpacing) { prefs.lineSpacing = it; onChanged() }
            ChoiceRow("Margins", Margins, prefs.margin) { prefs.margin = it; onChanged() }
            ChoiceRow("Align", listOf(false to "Left", true to "Justified"), prefs.justify) { prefs.justify = it; onChanged() }
        }
        HorizontalDivider(color = Color.White.copy(alpha = 0.4f))
        ChoiceRow("Pages", listOf("pages" to "Turn pages", "scroll" to "Scroll up/down"), prefs.pageMode) {
            prefs.pageMode = it; onChanged()
        }
        ChoiceRow("Buttons", listOf(true to "Show Back/Next", false to "Hide"), prefs.pageButtons) {
            prefs.pageButtons = it; onChanged()
        }
        BrightnessRow(prefs)
    }
}

/** Slim, always-visible buttons along the bottom, for people who'd rather not tap or swipe the page. */
@Composable
fun PageButtonsBar(status: String, scroll: Boolean, onBack: () -> Unit, onMenu: () -> Unit, onNext: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(Forest)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (status.isNotBlank()) {
            Text(status, color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp, maxLines = 1)
        }
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
        ) {
            BarButton(if (scroll) "▲ Up" else "◀ Back", Modifier.weight(1f), onBack)
            BarButton("Menu", Modifier.weight(1f), onMenu)
            BarButton(if (scroll) "Down ▼" else "Next ▶", Modifier.weight(1f), onNext)
        }
    }
}

@Composable
private fun BarButton(label: String, modifier: Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.height(44.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Forest),
    ) {
        Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = TextOverflow.Clip)
    }
}

/** First-time guide shown over the page: where to tap, and what the buttons do. */
@Composable
fun ReaderTip(scroll: Boolean, buttons: Boolean, leftGoesForward: Boolean, onDone: () -> Unit, pdf: Boolean = false) {
    val shade = Color(0xE6000000)
    // pointerInput swallows taps so they don't turn pages underneath the guide.
    Column(Modifier.fillMaxSize().background(shade).pointerInput(Unit) { detectTapGestures { } }) {
        Text(
            "How to read",
            color = Color.White, fontSize = 28.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(start = 20.dp, top = 24.dp, end = 20.dp),
        )
        if (scroll) {
            Column(Modifier.weight(1f).padding(20.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                TipLine("☝", "Slide your finger up the screen to read on, like a web page.")
                TipLine("⦿", "Tap the middle of the page to open the menu: text size, colours, contents and bookmarks.")
                if (!pdf) TipLine("▶", "At the end of a chapter a \"Next chapter\" button appears.")
                if (buttons) TipLine("⬇", "Or use the big Up and Down buttons at the bottom.")
                if (pdf) TipLine("🔍", "Pinch with two fingers to make a page bigger.")
            }
        } else {
            Row(Modifier.weight(1f).fillMaxWidth()) {
                TipZone(if (leftGoesForward) "Tap here for the next page" else "Tap here to go back a page", Color(0x553A7BD5), Modifier.weight(0.3f))
                TipZone("Tap the middle for the menu (text size, colours, contents, bookmarks)", Color(0x55E0A800), Modifier.weight(0.4f))
                TipZone("Tap here for the next page", Color(0x5536A36A), Modifier.weight(0.3f))
            }
            Text(
                buildString {
                    append(if (pdf) "Pinch with two fingers to zoom in." else "You can also swipe sideways with your finger.")
                    if (buttons) append(" Or use the big Back and Next buttons at the bottom.")
                },
                color = Color.White, fontSize = 19.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
            )
        }
        Text(
            "You can change any of this in the menu or in Settings, and see this guide again from \"How to use\" in the menu.",
            color = Color.White.copy(alpha = 0.85f), fontSize = 16.sp,
            modifier = Modifier.padding(horizontal = 20.dp),
        )
        Button(
            onClick = onDone,
            modifier = Modifier.fillMaxWidth().padding(20.dp).heightIn(min = 60.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Forest),
        ) { Text("Got it, start reading", fontSize = 22.sp, fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun TipZone(text: String, color: Color, modifier: Modifier) {
    Box(
        modifier.fillMaxSize().background(color).padding(8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

@Composable
private fun TipLine(symbol: String, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Text(symbol, color = Color.White, fontSize = 26.sp, modifier = Modifier.width(44.dp))
        Text(text, color = Color.White, fontSize = 21.sp)
    }
}

@Composable
private fun Label(text: String) {
    Text(text, color = Color.White, fontSize = 18.sp, modifier = Modifier.width(96.dp))
}

@Composable
private fun <T> ChoiceRow(label: String, options: List<Pair<T, String>>, selected: T, onPick: (T) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Label(label)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            options.forEach { (value, name) -> ChoiceButton(name, value == selected) { onPick(value) } }
        }
    }
}

@Composable
private fun BrightnessRow(prefs: Prefs) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Label("Brightness")
            ChoiceButton("Phone's", prefs.brightness < 0f) { prefs.brightness = -1f }
            Spacer(Modifier.width(8.dp))
            ChoiceButton("Choose", prefs.brightness >= 0f) { if (prefs.brightness < 0f) prefs.brightness = 0.5f }
        }
        if (prefs.brightness >= 0f) {
            Slider(
                value = prefs.brightness,
                onValueChange = { prefs.brightness = it.coerceIn(0.02f, 1f) },
                valueRange = 0.02f..1f,
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Color.White),
            )
        }
    }
}

@Composable
fun BigButton(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 52.dp),
        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Forest),
    ) { Text(label, fontSize = 19.sp, fontWeight = FontWeight.Bold) }
}

@Composable
fun ChoiceButton(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    if (selected) {
        Button(
            onClick = onClick, modifier = modifier.height(50.dp),
            colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Forest),
        ) { Text(label, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
    } else {
        OutlinedButton(
            onClick = onClick, modifier = modifier.height(50.dp),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
        ) { Text(label, fontSize = 17.sp, maxLines = 1) }
    }
}

/** Full-screen list with two tabs: the book's contents and its bookmarks. */
@Composable
fun ContentsOverlay(
    toc: List<TocItem>,
    currentSpine: Int,
    bookmarks: List<Bookmark>,
    startOnBookmarks: Boolean,
    onPickToc: (TocItem) -> Unit,
    onPickBookmark: (Bookmark) -> Unit,
    onDeleteBookmark: (Bookmark) -> Unit,
    onClose: () -> Unit,
) {
    var tab by remember { mutableIntStateOf(if (startOnBookmarks || toc.isEmpty()) 1 else 0) }
    Column(Modifier.fillMaxSize().background(Color.White).pointerInput(Unit) { detectTapGestures { } }) {
        Row(
            Modifier.fillMaxWidth().background(Forest).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (toc.isNotEmpty()) ChoiceButton("Contents", tab == 0) { tab = 0 }
            ChoiceButton("Bookmarks (${bookmarks.size})", tab == 1) { tab = 1 }
            Spacer(Modifier.weight(1f))
            BigButton("Close") { onClose() }
        }
        if (tab == 0) {
            val current = toc.indexOfLast { it.spineIndex <= currentSpine }.coerceAtLeast(0)
            val listState = rememberLazyListState(initialFirstVisibleItemIndex = (current - 2).coerceAtLeast(0))
            LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
                itemsIndexed(toc) { i, item ->
                    val isCurrent = i == current
                    Text(
                        item.title,
                        fontSize = 20.sp,
                        fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.Normal,
                        color = if (isCurrent) Forest else Color(0xFF1A1A1A),
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (isCurrent) Color(0xFFE6EFE9) else Color.Transparent)
                            .clickable { onPickToc(item) }
                            .padding(start = (16 + item.depth * 20).dp, end = 16.dp, top = 16.dp, bottom = 16.dp),
                    )
                    HorizontalDivider()
                }
            }
        } else if (bookmarks.isEmpty()) {
            Text(
                "No bookmarks yet.\n\nWhile reading, tap the middle of the page, then \"Bookmark this page\".",
                fontSize = 20.sp, modifier = Modifier.padding(24.dp),
            )
        } else {
            LazyColumn(Modifier.fillMaxSize()) {
                itemsIndexed(bookmarks.sortedWith(compareBy({ it.spine }, { it.fraction }))) { _, b ->
                    Row(
                        Modifier.fillMaxWidth().clickable { onPickBookmark(b) }.padding(start = 16.dp, top = 6.dp, bottom = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(b.label, fontSize = 20.sp, modifier = Modifier.weight(1f))
                        IconButton(onClick = { onDeleteBookmark(b) }) { Icon(Icons.Filled.Delete, "Delete bookmark", tint = Color.Gray) }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}
