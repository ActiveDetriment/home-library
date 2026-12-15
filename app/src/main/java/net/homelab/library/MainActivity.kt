package net.homelab.library

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import net.homelab.library.data.KavitaApi
import net.homelab.library.data.LocalLibrary
import net.homelab.library.data.Prefs
import net.homelab.library.data.SeriesItem
import net.homelab.library.data.SeriesQuery
import net.homelab.library.reader.EpubReaderScreen
import net.homelab.library.reader.PdfReaderScreen
import net.homelab.library.reader.ReaderKeys
import net.homelab.library.ui.HomeLibraryTheme
import net.homelab.library.ui.HomeScreen
import net.homelab.library.ui.HomeState
import net.homelab.library.ui.SeriesListScreen
import net.homelab.library.ui.SeriesScreen
import net.homelab.library.ui.SettingsScreen
import net.homelab.library.ui.SetupScreen
import net.homelab.library.ui.WelcomeTour

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = Prefs.get(this)
        setContent {
            HomeLibraryTheme(uiScale = prefs.uiScale, appFont = prefs.appFont) { App() }
        }
        handleOpenWith(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpenWith(intent)
    }

    /** "Open with Home Library" from a file manager or download: add the file to Phone files. */
    private fun handleOpenWith(intent: Intent?) {
        if (intent?.action != Intent.ACTION_VIEW) return
        val uri: Uri = intent.data ?: return
        intent.action = null // don't import again on rotation
        Toast.makeText(this, "Adding the book to Phone files…", Toast.LENGTH_SHORT).show()
        LocalLibrary.get(this).importFiles(listOf(uri)) { msg ->
            Toast.makeText(this, "$msg Find it in My Books → Phone files.", Toast.LENGTH_LONG).show()
        }
    }

    /** Volume buttons turn pages while a book is open (if that setting is on). */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handler = ReaderKeys.handler
        val isVolume = event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN || event.keyCode == KeyEvent.KEYCODE_VOLUME_UP
        if (handler != null && isVolume) {
            if (event.action == KeyEvent.ACTION_DOWN) handler(event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStart() {
        super.onStart()
        // Send any reading positions that were saved while offline.
        val prefs = Prefs.get(this)
        if (prefs.isSetUp) LocalLibrary.get(this).flushPending(KavitaApi(prefs))
    }
}

sealed interface Screen {
    data object Setup : Screen
    data object Home : Screen
    data object Settings : Screen
    data class Series(val item: SeriesItem) : Screen
    data class SeriesList(val title: String, val query: SeriesQuery) : Screen
    data class Reader(val chapterId: Int) : Screen
}

@Composable
fun App() {
    val context = LocalContext.current
    val prefs = remember { Prefs.get(context) }
    val api = remember { KavitaApi(prefs) }
    val lib = remember { LocalLibrary.get(context) }
    val home = remember { HomeState(api, prefs) }
    val stack = remember { mutableStateListOf<Screen>(if (prefs.isSetUp) Screen.Home else Screen.Setup) }

    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun reset(s: Screen) { stack.clear(); stack.add(s) }

    BackHandler(enabled = stack.size > 1) { pop() }

    when (val screen = stack.last()) {
        Screen.Setup -> SetupScreen(api, prefs, onDone = { reset(Screen.Home) })
        Screen.Home -> if (!prefs.tourSeen) {
            WelcomeTour(onDone = { prefs.tourSeen = true })
        } else HomeScreen(
            api = api,
            lib = lib,
            prefs = prefs,
            state = home,
            onOpenBook = { push(Screen.Reader(it.chapterId)) },
            onOpenSeries = { push(Screen.Series(it)) },
            onOpenList = { title, q -> push(Screen.SeriesList(title, q)) },
            onSettings = { push(Screen.Settings) },
        )
        Screen.Settings -> SettingsScreen(
            prefs = prefs,
            api = api,
            lib = lib,
            onBack = { pop() },
            onSignedOut = { reset(Screen.Setup) },
            onShowTour = { prefs.tourSeen = false; reset(Screen.Home) },
        )
        is Screen.Series -> SeriesScreen(
            item = screen.item,
            api = api,
            lib = lib,
            onBack = { pop() },
            onRead = { push(Screen.Reader(it.chapterId)) },
            onOpenSeries = { push(Screen.Series(it)) },
            onOpenList = { title, q -> push(Screen.SeriesList(title, q)) },
        )
        is Screen.SeriesList -> SeriesListScreen(
            title = screen.title,
            query = screen.query,
            api = api,
            lib = lib,
            onBack = { pop() },
            onOpen = { push(Screen.Series(it)) },
        )
        is Screen.Reader -> {
            val book = lib.find(screen.chapterId)
            if (book == null) {
                LaunchedEffect(screen) { pop() }
            } else if (book.format == "pdf" || book.format == "cbz" || book.format == "cbr") {
                PdfReaderScreen(book, api, prefs, lib, onClose = { pop() })
            } else {
                EpubReaderScreen(book, api, prefs, lib, onClose = { pop() })
            }
        }
    }
}
