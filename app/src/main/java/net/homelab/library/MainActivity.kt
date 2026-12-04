package net.homelab.library

import android.os.Bundle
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
import net.homelab.library.ui.HomeLibraryTheme
import net.homelab.library.ui.HomeScreen
import net.homelab.library.ui.HomeState
import net.homelab.library.ui.SeriesListScreen
import net.homelab.library.ui.SeriesScreen
import net.homelab.library.ui.SettingsScreen
import net.homelab.library.ui.SetupScreen

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            HomeLibraryTheme { App() }
        }
    }

    override fun onStart() {
        super.onStart()
        // Send any reading positions that were saved while offline.
        val prefs = Prefs(this)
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
    val prefs = remember { Prefs(context) }
    val api = remember { KavitaApi(prefs) }
    val lib = remember { LocalLibrary.get(context) }
    val home = remember { HomeState(api) }
    val stack = remember { mutableStateListOf<Screen>(if (prefs.isSetUp) Screen.Home else Screen.Setup) }

    fun push(s: Screen) { stack.add(s) }
    fun pop() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun reset(s: Screen) { stack.clear(); stack.add(s) }

    BackHandler(enabled = stack.size > 1) { pop() }

    when (val screen = stack.last()) {
        Screen.Setup -> SetupScreen(api, prefs, onDone = { reset(Screen.Home) })
        Screen.Home -> HomeScreen(
            api = api,
            lib = lib,
            state = home,
            onOpenBook = { push(Screen.Reader(it.chapterId)) },
            onOpenSeries = { push(Screen.Series(it)) },
            onOpenList = { title, q -> push(Screen.SeriesList(title, q)) },
            onSettings = { push(Screen.Settings) },
        )
        Screen.Settings -> SettingsScreen(
            prefs = prefs,
            lib = lib,
            onBack = { pop() },
            onSignedOut = { reset(Screen.Setup) },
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
            } else if (book.format == "pdf") {
                PdfReaderScreen(book, api, lib, onClose = { pop() })
            } else {
                EpubReaderScreen(book, api, prefs, lib, onClose = { pop() })
            }
        }
    }
}
