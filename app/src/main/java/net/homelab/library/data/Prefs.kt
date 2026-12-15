package net.homelab.library.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.mutableStateOf
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/**
 * All settings, saved in the app's private storage. Each value is also Compose state, so
 * changing a setting updates the screen straight away.
 *
 * The password is kept so the app can sign in again by itself if Kavita forgets the session.
 */
class Prefs private constructor(context: Context) {

    companion object {
        @Volatile private var instance: Prefs? = null
        fun get(context: Context): Prefs =
            instance ?: synchronized(this) { instance ?: Prefs(context).also { instance = it } }

        const val PREFS_NAME = "home_library"
    }

    private val sp: SharedPreferences = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    // ---- account
    var serverUrl by str("server", "")
    var username by str("username", "")
    var password by str("password", "")
    var apiKey by str("apiKey", "")
    var token by str("token", "")

    val isSetUp: Boolean get() = serverUrl.isNotBlank() && (apiKey.isNotBlank() || token.isNotBlank())

    // ---- whole app
    /** Multiplies every text size in the app (menus, lists, buttons). */
    var uiScale by float("uiScale", 1.0f)
    /** "standard" or "atkinson" (Atkinson Hyperlegible, designed for low vision). */
    var appFont by str("appFont", "standard")

    // ---- reading
    var textZoom by int("textZoom", 130)
    var theme by str("theme", "day")
    /** "book", "literata", "atkinson", "serif", "sans" */
    var readerFont by str("readerFont", if (sp.getBoolean("plainFont", false)) "sans" else "book")
    var lineSpacing by float("lineSpacing", 1.55f)
    /** Side margin in CSS pixels. */
    var margin by int("margin", 22)
    var justify by bool("justify", false)
    var keepScreenOn by bool("keepScreenOn", true)
    var volumeKeys by bool("volumeKeys", true)
    /** "zones" = left goes back; "forward" = tapping either side goes forward. */
    var tapMode by str("tapMode", "zones")
    /** Reader brightness 0.05..1, or -1 to follow the phone. */
    var brightness by float("brightness", -1f)
    /** "pages" = turn pages like a book; "scroll" = scroll up and down like a web page. */
    var pageMode by str("pageMode", "pages")
    /** Big Back / Menu / Next buttons along the bottom of the reader. */
    var pageButtons by bool("pageButtons", true)
    /** Swiping sideways turns pages (pages mode). */
    var swipe by bool("swipe", true)

    // ---- help
    var tourSeen by bool("tourSeen", false)
    var readerTipSeen by bool("readerTipSeen", false)

    // ---- books
    /** "ask", "keep" or "remove" when a book is finished. */
    var finishAction by str("finishAction", "ask")
    /** Folder that holds the "books" folder; blank = the app's private storage. */
    var storageRoot by str("storageRoot", "")
    var onlineCopies by int("onlineCopies", 5)
    var myBooksSort by str("myBooksSort", "recent")
    /** Kavita library ids the user has switched off in Settings (comma separated). */
    var hiddenLibrariesRaw by str("hiddenLibraries", "")
    val hiddenLibraries: List<Int> get() = hiddenLibrariesRaw.split(',').mapNotNull { it.trim().toIntOrNull() }
    fun setLibraryHidden(id: Int, hidden: Boolean) {
        val now = hiddenLibraries.toMutableSet()
        if (hidden) now += id else now -= id
        hiddenLibrariesRaw = now.sorted().joinToString(",")
    }

    fun signOut() {
        password = ""
        apiKey = ""
        token = ""
    }

    // ---------------------------------------------------------------- state-backed delegates

    private fun str(key: String, def: String) = object : ReadWriteProperty<Any?, String> {
        val state = mutableStateOf(sp.getString(key, def) ?: def)
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: String) {
            state.value = value
            sp.edit().putString(key, value).apply()
        }
    }

    private fun int(key: String, def: Int) = object : ReadWriteProperty<Any?, Int> {
        val state = mutableStateOf(sp.getInt(key, def))
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Int) {
            state.value = value
            sp.edit().putInt(key, value).apply()
        }
    }

    private fun float(key: String, def: Float) = object : ReadWriteProperty<Any?, Float> {
        val state = mutableStateOf(sp.getFloat(key, def))
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Float) {
            state.value = value
            sp.edit().putFloat(key, value).apply()
        }
    }

    private fun bool(key: String, def: Boolean) = object : ReadWriteProperty<Any?, Boolean> {
        val state = mutableStateOf(sp.getBoolean(key, def))
        override fun getValue(thisRef: Any?, property: KProperty<*>) = state.value
        override fun setValue(thisRef: Any?, property: KProperty<*>, value: Boolean) {
            state.value = value
            sp.edit().putBoolean(key, value).apply()
        }
    }
}
