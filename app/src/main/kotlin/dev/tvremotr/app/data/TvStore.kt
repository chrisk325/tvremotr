package dev.tvremotr.app.data

import android.content.Context
import androidx.core.content.edit
import dev.tvremotr.protocol.REMOTE_PORT
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Paired TVs, app shortcuts and settings, kept in shared preferences. */
class TvStore(context: Context) {
    private val prefs = context.getSharedPreferences("tvremotr", Context.MODE_PRIVATE)

    private val _tvs = MutableStateFlow(readTvs())
    val tvs: StateFlow<List<SavedTv>> = _tvs.asStateFlow()

    private val _apps = MutableStateFlow(readApps())
    val apps: StateFlow<List<AppShortcut>> = _apps.asStateFlow()

    /** Packages seen in front on a TV, newest first; the best guess for TVs that can't list their apps. */
    private val _seenApps = MutableStateFlow(prefs.getString(KEY_SEEN, null)?.split('\n').orEmpty())
    val seenApps: StateFlow<List<String>> = _seenApps.asStateFlow()

    private val _settings = MutableStateFlow(readSettings())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    var lastTvId: String?
        get() = prefs.getString(KEY_LAST_TV, null)
        set(value) = prefs.edit { putString(KEY_LAST_TV, value) }

    /** Adds [tv], or replaces the entry with the same id. */
    fun saveTv(tv: SavedTv) {
        val current = _tvs.value
        writeTvs(if (current.any { it.id == tv.id }) current.map { if (it.id == tv.id) tv else it } else current + tv)
    }

    /** Applies [change] to a TV if it's still saved. */
    fun updateTv(id: String, change: (SavedTv) -> SavedTv) {
        if (_tvs.value.any { it.id == id }) writeTvs(_tvs.value.map { if (it.id == id) change(it) else it })
    }

    fun removeTv(id: String) {
        writeTvs(_tvs.value.filterNot { it.id == id })
        if (lastTvId == id) lastTvId = null
    }

    fun setApps(apps: List<AppShortcut>) {
        _apps.value = apps
        val json = JSONArray()
        apps.forEach { json.put(JSONObject().put("name", it.name).put("link", it.link)) }
        prefs.edit { putString(KEY_APPS, json.toString()) }
    }

    fun noteAppSeen(packageName: String) {
        if (packageName.isEmpty() || packageName in _seenApps.value) return
        _seenApps.value = (listOf(packageName) + _seenApps.value).take(MAX_SEEN)
        prefs.edit { putString(KEY_SEEN, _seenApps.value.joinToString("\n")) }
    }

    fun updateSettings(change: (Settings) -> Settings) {
        val new = change(_settings.value)
        _settings.value = new
        prefs.edit {
            putString("theme", new.theme.name)
            putBoolean("wallpaperColors", new.wallpaperColors)
            putBoolean("haptics", new.haptics)
            putBoolean("volumeKeys", new.volumeKeys)
            putBoolean("keepScreenOn", new.keepScreenOn)
            putBoolean("autoKeyboard", new.autoKeyboard)
            putString("typingMode", new.typingMode.name)
        }
    }

    private fun writeTvs(tvs: List<SavedTv>) {
        _tvs.value = tvs
        val json = JSONArray()
        tvs.forEach {
            json.put(
                JSONObject().put("id", it.id).put("name", it.name).put("host", it.host)
                    .put("port", it.port).putOpt("fingerprint", it.fingerprint),
            )
        }
        prefs.edit { putString(KEY_TVS, json.toString()) }
    }

    private fun readTvs(): List<SavedTv> = readArray(KEY_TVS) {
        SavedTv(
            id = it.getString("id"),
            name = it.getString("name"),
            host = it.getString("host"),
            fingerprint = it.optString("fingerprint").ifEmpty { null },
            port = it.optInt("port", REMOTE_PORT),
        )
    } ?: emptyList()

    private fun readApps(): List<AppShortcut> =
        readArray(KEY_APPS) { AppShortcut(it.getString("name"), it.getString("link")) } ?: DefaultApps

    private fun <T> readArray(key: String, read: (JSONObject) -> T): List<T>? {
        val json = prefs.getString(key, null) ?: return null
        return runCatching {
            val array = JSONArray(json)
            List(array.length()) { read(array.getJSONObject(it)) }
        }.getOrNull()
    }

    private fun readSettings(): Settings {
        val defaults = Settings()
        return Settings(
            theme = readEnum("theme", defaults.theme),
            wallpaperColors = prefs.getBoolean("wallpaperColors", defaults.wallpaperColors),
            haptics = prefs.getBoolean("haptics", defaults.haptics),
            volumeKeys = prefs.getBoolean("volumeKeys", defaults.volumeKeys),
            keepScreenOn = prefs.getBoolean("keepScreenOn", defaults.keepScreenOn),
            autoKeyboard = prefs.getBoolean("autoKeyboard", defaults.autoKeyboard),
            typingMode = readEnum("typingMode", defaults.typingMode),
        )
    }

    private inline fun <reified E : Enum<E>> readEnum(key: String, default: E): E =
        enumValues<E>().firstOrNull { it.name == prefs.getString(key, null) } ?: default

    private companion object {
        const val KEY_TVS = "tvs"
        const val KEY_APPS = "apps"
        const val KEY_SEEN = "seenApps"
        const val MAX_SEEN = 50
        const val KEY_LAST_TV = "lastTv"
    }
}
