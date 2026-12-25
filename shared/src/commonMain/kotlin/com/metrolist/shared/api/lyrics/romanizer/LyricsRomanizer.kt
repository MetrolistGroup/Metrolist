/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.api.lyrics.romanizer

import com.metrolist.shared.model.WordTimestamp
import com.metrolist.shared.network.bodyAsBytesLimited
import com.metrolist.shared.network.createHttpClient
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import meow.nyx.glyphmind.DictionaryPacks
import meow.nyx.glyphmind.LanguageDetector
import meow.nyx.glyphmind.containsJapaneseKanji
import meow.nyx.glyphmind.LyricsRomanizer as GlyphmindRomanizer
import meow.nyx.glyphmind.WordTimestamp as GlyphmindWord

internal expect fun glyphmindStorageDirectory(): String

internal expect fun removeLegacyJapaneseDictionary()

object LyricsRomanizer {
    private val rules = GlyphmindRomanizer()
    private val httpClient by lazy { createHttpClient() }
    private val dictionaries by lazy { createGlyphmindDictionaries(glyphmindStorageDirectory(), httpClient) }
    private val stored by lazy { GlyphmindRomanizer(dictionaries) }

    internal suspend fun prepareLanguageDetector(dictionaries: DictionaryPacks = this.dictionaries): Boolean =
        withContext(Dispatchers.Default) { LanguageDetector.prepare(dictionaries) }

    private fun engine(): GlyphmindRomanizer =
        try {
            stored
        } catch (_: Exception) {
            rules
        }

    internal suspend fun prepareDictionariesIfNeeded(
        fullText: String,
        enabledLanguages: Set<String>,
        prepare: suspend () -> Boolean = { prepareRomanizationDictionaries(fullText, enabledLanguages) },
    ): Boolean = if (rules.requiredDictionaries(fullText, enabledLanguages).isEmpty()) false else prepare()

    internal suspend fun prepare(
        fullText: String,
        enabledLanguages: Set<String>,
        romanizer: () -> GlyphmindRomanizer = { stored },
        removeLegacyDictionary: () -> Unit = ::removeLegacyJapaneseDictionary,
    ): Boolean =
        withContext(Dispatchers.Default) {
            try {
                romanizer().prepareDictionariesIfNeeded(fullText, enabledLanguages).also { ready ->
                    if (ready) removeLegacyDictionary()
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                PlaybackEventLog.error(PlaybackEventKind.NETWORK, "Glyphmind", "Dictionary preparation failed", error)
                false
            }
        }

    suspend fun romanize(
        fullText: String,
        line: String,
        enabledLanguages: Set<String>,
        cyrillicByLine: Boolean,
    ): String? = engine().romanize(fullText, line, enabledLanguages, cyrillicByLine)

    suspend fun romanizeWords(
        fullText: String,
        line: String,
        words: List<WordTimestamp>,
        enabledLanguages: Set<String>,
        cyrillicByLine: Boolean,
        dictionariesReady: Boolean,
    ): Pair<String, List<WordTimestamp>>? {
        val romanizer = engine()

        suspend fun romanizeVocal(
            source: String,
            vocal: List<WordTimestamp>,
        ) = romanizer
            .romanizeWords(fullText, source, vocal.map(WordTimestamp::toGlyphmind), enabledLanguages, cyrillicByLine)
            ?.let { (text, romanized) ->
                text to vocal.mapIndexed { index, word -> word.copy(text = romanized[index].text) }
            }

        if (words.none { it.isBackground } || words.all { it.isBackground }) return romanizeVocal(line, words)

        // Glyphmind joins all input words before aligning syllables, even across vocal boundaries.
        val (backing, lead) = words.partition(WordTimestamp::isBackground)
        val leadRoman = romanizeVocal(line, lead)
        val backingLine = backing.joinToString("") { it.text + if (it.hasTrailingSpace) " " else "" }.trim()
        val backingRoman = romanizeVocal(backingLine, backing)
        if (leadRoman == null && backingRoman == null) return null

        fun vocalWords(result: List<WordTimestamp>): List<WordTimestamp> {
            // A partial reading can shift syllables, so retry the whole vocal if Han characters remain.
            if (dictionariesReady || result.none { containsJapaneseKanji(it.text) }) return result
            return result.map { it.copy(romanizationPending = true) }
        }

        val leadWords = vocalWords(leadRoman?.second ?: lead).iterator()
        val backingWords = vocalWords(backingRoman?.second ?: backing).iterator()
        return (leadRoman?.first ?: line) to words.map { if (it.isBackground) backingWords.next() else leadWords.next() }
    }

    fun alignRomanizationAnchors(
        fullText: String,
        romanizedGuides: List<String>,
        words: List<WordTimestamp>,
    ): List<String> = rules.alignRomanizationAnchors(fullText, romanizedGuides, words.map(WordTimestamp::toGlyphmind))

    fun romanizeIsolatedWord(text: String): String = engine().romanizeIsolatedWord(text)

    fun stripAccents(text: String): String = rules.stripAccents(text)

    fun isPurelyLatinScript(text: String): Boolean = rules.isPurelyLatinScript(text)

    fun romanizeKana(text: String): String = rules.romanizeKana(text)
}

internal fun createGlyphmindDictionaries(
    storageDirectory: String,
    httpClient: HttpClient,
): DictionaryPacks =
    DictionaryPacks(storageDirectory) { pack, range ->
        // Glyphmind keeps completed ranges, so each request only needs to fit its own timeout on slow connections.
        httpClient
            .prepareGet(pack.url) {
                header(HttpHeaders.Range, "bytes=${range.first}-${range.last}")
                timeout {
                    requestTimeoutMillis = 60_000
                    socketTimeoutMillis = 30_000
                }
            }.execute { response ->
                val wholePack = range.first == 0L && range.last == pack.size - 1
                val matchesRange =
                    when (response.status) {
                        HttpStatusCode.PartialContent -> {
                            response.headers[HttpHeaders.ContentRange]?.startsWith("bytes ${range.first}-${range.last}/") == true
                        }

                        HttpStatusCode.OK -> {
                            wholePack
                        }

                        else -> {
                            false
                        }
                    }
                check(matchesRange) { "Dictionary range request failed: ${response.status}" }
                val length = (range.last - range.first + 1).toInt()
                checkNotNull(response.bodyAsBytesLimited(length)) { "Dictionary range exceeds its length" }
            }
    }

internal suspend fun prepareRomanizationDictionaries(
    fullText: String,
    enabledLanguages: Set<String>,
): Boolean = LyricsRomanizer.prepare(fullText, enabledLanguages)

private fun WordTimestamp.toGlyphmind() = GlyphmindWord(text, startTime, endTime, hasTrailingSpace, isBackground, isLineTimed)
