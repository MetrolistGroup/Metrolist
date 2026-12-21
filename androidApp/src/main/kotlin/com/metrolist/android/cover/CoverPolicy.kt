package com.metrolist.android.cover

import android.content.Context
import androidx.core.content.edit
import com.metrolist.shared.utils.canonicalArtworkUrl
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

data class CoverLabel(
    val title: String,
    val artist: String,
)

data class CoverException(
    val url: String,
    val label: String,
)

/**
 * Decides which covers are shown as-is. Everything else is blurred by [CoverRenderer].
 * Until [ensure] has run nothing is allowed, so the safe default is a blurred cover.
 */
object CoverPolicy {
    private const val PREFS = "cover_policy"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_ALLOWED = "allowed"
    private const val LABEL_PREFIX = "label:"

    private var prefs: android.content.SharedPreferences? = null
    private val allowedUrls = HashSet<String>()
    private val labels =
        object : LinkedHashMap<String, CoverLabel>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CoverLabel>?): Boolean = size > 2_000
        }

    @Volatile
    var enabled: Boolean = true
        private set

    private val _version = MutableStateFlow(0)

    /** Increments whenever the settings change, so screens can refresh. */
    val version: StateFlow<Int> = _version

    @Synchronized
    fun ensure(context: Context) {
        if (prefs != null) return
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        enabled = p.getBoolean(KEY_ENABLED, true)
        allowedUrls.addAll(p.getStringSet(KEY_ALLOWED, emptySet()).orEmpty())
    }

    private fun key(url: String) = canonicalArtworkUrl(url)

    @Synchronized
    fun isAllowed(url: String): Boolean = !enabled || key(url) in allowedUrls

    @Synchronized
    fun isExplicitlyAllowed(url: String): Boolean = key(url) in allowedUrls

    /** Only web covers are blurred. Local files and built-in covers are left alone. */
    fun appliesTo(url: String): Boolean = url.startsWith("http://") || url.startsWith("https://")

    /** Remembers the song behind a cover so the blurred tile can carry its title and artist. */
    @Synchronized
    fun remember(
        url: String,
        title: String,
        artist: String,
    ) {
        if (title.isBlank() && artist.isBlank()) return
        labels[key(url)] = CoverLabel(title, artist)
    }

    @Synchronized
    fun label(url: String): CoverLabel? = labels[key(url)]

    fun setEnabled(
        context: Context,
        value: Boolean,
    ) {
        ensure(context)
        synchronized(this) {
            enabled = value
            prefs?.edit { putBoolean(KEY_ENABLED, value) }
        }
        _version.value++
    }

    fun setAllowed(
        context: Context,
        urls: List<String>,
        allowed: Boolean,
        title: String,
        artist: String,
    ) {
        ensure(context)
        synchronized(this) {
            val text = listOf(title, artist).filter { it.isNotBlank() }.joinToString(" – ")
            for (url in urls) {
                val k = key(url)
                if (allowed) allowedUrls += k else allowedUrls -= k
            }
            prefs?.edit {
                putStringSet(KEY_ALLOWED, allowedUrls.toSet())
                for (url in urls) {
                    val k = key(url)
                    if (allowed && text.isNotBlank()) putString(LABEL_PREFIX + k, text) else if (!allowed) remove(LABEL_PREFIX + k)
                }
            }
        }
        CoverRenderer.clearCache()
        _version.value++
    }

    fun removeAllowed(
        context: Context,
        url: String,
    ) = setAllowed(context, listOf(url), false, "", "")

    @Synchronized
    fun exceptions(): List<CoverException> =
        allowedUrls
            .map { url -> CoverException(url, prefs?.getString(LABEL_PREFIX + url, null) ?: url.substringAfterLast('/')) }
            .sortedBy { it.label.lowercase() }
}
