package net.homelab.library.data

import android.content.Context

/**
 * Small settings store. Lives in the app's private storage, which other apps cannot read.
 * The password is kept so the app can sign in again by itself if Kavita forgets the session.
 */
class Prefs(context: Context) {
    private val sp = context.applicationContext.getSharedPreferences("home_library", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = sp.getString("server", "") ?: ""
        set(v) = sp.edit().putString("server", v).apply()
    var username: String
        get() = sp.getString("username", "") ?: ""
        set(v) = sp.edit().putString("username", v).apply()
    var password: String
        get() = sp.getString("password", "") ?: ""
        set(v) = sp.edit().putString("password", v).apply()
    var apiKey: String
        get() = sp.getString("apiKey", "") ?: ""
        set(v) = sp.edit().putString("apiKey", v).apply()
    var token: String
        get() = sp.getString("token", "") ?: ""
        set(v) = sp.edit().putString("token", v).apply()

    val isSetUp: Boolean get() = serverUrl.isNotBlank() && (apiKey.isNotBlank() || token.isNotBlank())

    // Reader settings
    var textZoom: Int
        get() = sp.getInt("textZoom", 130)
        set(v) = sp.edit().putInt("textZoom", v).apply()
    var theme: String
        get() = sp.getString("theme", "day") ?: "day"
        set(v) = sp.edit().putString("theme", v).apply()
    var plainFont: Boolean
        get() = sp.getBoolean("plainFont", false)
        set(v) = sp.edit().putBoolean("plainFont", v).apply()

    fun signOut() {
        sp.edit().remove("password").remove("apiKey").remove("token").apply()
    }
}
