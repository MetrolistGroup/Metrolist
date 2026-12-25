package com.metrolist.android.playback

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.utils.WHITESPACE_REGEX
import com.metrolist.shared.utils.normalizeForSearch

internal object VoiceSearchMatcher {
    const val STRONG_MATCH_THRESHOLD = 0.60
    private val PUNCTUATION_REGEX = Regex("[^\\p{L}\\p{N}\\s]")
    const val FUZZY_THRESHOLD = 0.85
    private const val UNORDERED_MATCH_SCORE = 0.99
    private const val MAX_FUZZY_MATCH_SCORE = 0.98
    private const val TITLE_MATCH_SCORE = 0.95
    private const val MAX_CORE_TITLE_MATCH_SCORE = 0.94

    fun score(
        query: String,
        title: String,
        artists: List<String> = emptyList(),
        stripBrackets: Boolean = false,
    ): Double {
        val queryLower = normalizedLowercase(query).trim()
        val queryWords = tokenize(queryLower)
        if (queryWords.isEmpty()) return 0.0
        val queryTokens = queryWords.toSet()
        val remaining = stripArtistTokens(queryTokens, artists)
        val fullScore = scoreTitle(queryLower, queryWords, tokenize(normalizedLowercase(title)), remaining)
        if (!stripBrackets) return fullScore
        val core = coreTitle(title)
        if (core == title) return fullScore
        val coreScore = scoreTitle(queryLower, queryWords, tokenize(normalizedLowercase(core)), remaining)
        return maxOf(fullScore, coreScore.coerceAtMost(MAX_CORE_TITLE_MATCH_SCORE))
    }

    private fun scoreTitle(
        queryLower: String,
        queryWords: List<String>,
        titleWords: List<String>,
        remaining: Set<String>,
    ): Double {
        if (titleWords == queryWords) return 1.0

        val queryTokens = queryWords.toSet()
        val titleTokens = titleWords.toSet()
        if (titleTokens == queryTokens) return UNORDERED_MATCH_SCORE
        val isTooGeneric = (queryTokens.size == 1 && queryTokens.first().length < 4) || queryLower.length < 5

        if (remaining.isEmpty()) return 0.5
        if (titleTokens == remaining) return TITLE_MATCH_SCORE
        if (isTooGeneric) return 0.0

        return fuzzyScore(remaining, titleTokens).coerceAtMost(MAX_FUZZY_MATCH_SCORE)
    }

    private fun stripArtistTokens(
        queryTokens: Set<String>,
        artists: List<String>,
    ): Set<String> {
        val remaining = queryTokens.toMutableSet()
        artists.forEach { artist ->
            val artistTokens = tokenize(normalizedLowercase(artist))
            remaining.removeAll { queryToken ->
                if (queryToken.length < 4) {
                    artistTokens.contains(queryToken)
                } else {
                    artistTokens.any { artistToken -> jaroWinkler(queryToken, artistToken) >= 0.85 }
                }
            }
        }
        return remaining
    }

    private fun fuzzyScore(
        queryTokens: Set<String>,
        titleTokens: Set<String>,
    ): Double {
        if (queryTokens.isEmpty() || titleTokens.isEmpty()) return 0.0

        val matchedQuery =
            queryTokens.count { q ->
                titleTokens.any { t -> q == t || jaroWinkler(q, t) >= FUZZY_THRESHOLD }
            }
        val matchedTitle =
            titleTokens.count { t ->
                queryTokens.any { q -> q == t || jaroWinkler(q, t) >= FUZZY_THRESHOLD }
            }

        if (matchedQuery == 0 || matchedTitle == 0) return 0.0

        val titleCoverage = matchedTitle.toDouble() / titleTokens.size
        val queryCoverage = matchedQuery.toDouble() / queryTokens.size
        return if (titleCoverage + queryCoverage > 0) {
            (2.0 * titleCoverage * queryCoverage) / (titleCoverage + queryCoverage) // harmonic mean
        } else {
            0.0
        }
    }

    private fun normalizedLowercase(text: String): String = text.normalizeForSearch()

    private fun tokenize(text: String): List<String> =
        PUNCTUATION_REGEX
            .replace(text, " ")
            .split(WHITESPACE_REGEX)
            .filter { it.isNotBlank() }

    /** Uses Jaro-Winkler distance for token similarity. */
    internal fun jaroWinkler(
        s1: String,
        s2: String,
    ): Double {
        if (s1 == s2) return 1.0
        if (s1.isEmpty() || s2.isEmpty()) return 0.0

        val maxDist = (maxOf(s1.length, s2.length) / 2) - 1
        if (maxDist < 0) return 0.0

        var matches = 0
        val s1Matches = BooleanArray(s1.length)
        val s2Matches = BooleanArray(s2.length)

        for (i in s1.indices) {
            val start = maxOf(0, i - maxDist)
            val end = minOf(s2.length - 1, i + maxDist)
            for (j in start..end) {
                if (!s2Matches[j] && s1[i] == s2[j]) {
                    s1Matches[i] = true
                    s2Matches[j] = true
                    matches++
                    break
                }
            }
        }
        if (matches == 0) return 0.0

        var transpositions = 0
        var k = 0
        for (i in s1.indices) {
            if (s1Matches[i]) {
                while (!s2Matches[k]) k++
                if (s1[i] != s2[k]) transpositions++
                k++
            }
        }

        val jaro =
            (
                matches.toDouble() / s1.length +
                    matches.toDouble() / s2.length +
                    (matches - transpositions / 2.0) / matches
            ) / 3.0

        val prefix = s1.commonPrefixWith(s2).length.coerceAtMost(4)
        val p = 0.1
        val boostThreshold = 0.7
        return if (jaro > boostThreshold) jaro + (prefix * p * (1.0 - jaro)) else jaro
    }

    private const val ARTIST_TOKEN_SIMILARITY = 0.90
    private const val ARTIST_TOKEN_LENGTH_RATIO = 0.75
    private const val ARTIST_QUERY_MIN_RATIO = 0.50

    private fun strictArtistTokenMatch(
        queryToken: String,
        artistToken: String,
    ): Boolean {
        if (queryToken == artistToken) return true
        if (queryToken.length < 4 || artistToken.length < 4) return false
        val shorter = minOf(queryToken.length, artistToken.length).toDouble()
        val longer = maxOf(queryToken.length, artistToken.length).toDouble()
        if (shorter / longer < ARTIST_TOKEN_LENGTH_RATIO) return false
        return jaroWinkler(queryToken, artistToken) >= ARTIST_TOKEN_SIMILARITY
    }

    fun artistMatchesQuery(
        artistName: String,
        query: String,
    ): Boolean {
        val artistWords = tokenize(normalizedLowercase(artistName))
        val queryWords = tokenize(normalizedLowercase(query))
        if (artistWords.isEmpty() || queryWords.isEmpty()) return false
        if (artistWords.size != queryWords.size) return false
        val artistTokens = artistWords.toSet()
        val queryTokens = queryWords.toSet()
        if (artistTokens == queryTokens) return exactNameMatch(artistName, query)
        return matchesDistinctArtistTokens(queryWords, artistWords)
    }

    private fun matchesDistinctArtistTokens(
        queryTokens: List<String>,
        artistTokens: List<String>,
    ): Boolean {
        val matchedQueryForArtist = IntArray(artistTokens.size) { -1 }

        fun assign(
            queryIndex: Int,
            visited: BooleanArray,
        ): Boolean {
            for (artistIndex in artistTokens.indices) {
                if (visited[artistIndex] || !strictArtistTokenMatch(queryTokens[queryIndex], artistTokens[artistIndex])) continue
                visited[artistIndex] = true
                if (matchedQueryForArtist[artistIndex] == -1 || assign(matchedQueryForArtist[artistIndex], visited)) {
                    matchedQueryForArtist[artistIndex] = queryIndex
                    return true
                }
            }
            return false
        }

        return queryTokens.indices.all { queryIndex -> assign(queryIndex, BooleanArray(artistTokens.size)) }
    }

    fun matchingArtistAliases(
        names: List<String>,
        query: String,
    ): List<String> {
        val queryKey = artistAliasKey(query)
        return names
            .distinctBy(::artistAliasKey)
            .filter { !exactNameMatch(it, query) && artistMatchesQuery(it, query) }
            .sortedByDescending { jaroWinkler(artistAliasKey(it), queryKey) }
    }

    fun artistAliasKey(name: String): String = tokenize(normalizedLowercase(name)).sorted().joinToString(" ")

    fun exactNameMatch(
        name: String,
        query: String,
    ): Boolean {
        val nameTokens = tokenize(normalizedLowercase(name)).groupingBy { it }.eachCount()
        val queryTokens = tokenize(normalizedLowercase(query)).groupingBy { it }.eachCount()
        return nameTokens.isNotEmpty() && nameTokens == queryTokens
    }

    fun looksLikeArtistQuery(
        query: String,
        songs: List<SongItem>,
    ): Boolean {
        if (query.isBlank()) return false
        val unique = songs.distinctBy { it.id }
        if (unique.isEmpty()) return false
        val matches =
            unique.count { song ->
                (song.artists + song.canonicalArtists.orEmpty()).any { artistMatchesQuery(it.name, query) }
            }
        return matches.toDouble() / unique.size >= ARTIST_QUERY_MIN_RATIO
    }

    fun matchesExactTitleAndArtist(
        query: String,
        title: String,
        artists: List<String>,
    ): Boolean {
        val queryWords = tokenize(normalizedLowercase(query))
        val titleWords = tokenize(normalizedLowercase(title))
        if (titleWords.isEmpty() || queryWords.size <= titleWords.size) return false
        if (queryWords.take(titleWords.size) != titleWords) return false

        val artistWords = queryWords.drop(titleWords.size)
        return artists.any { artist ->
            tokenize(normalizedLowercase(artist)) == artistWords
        }
    }

    private val BRACKETED_SEGMENT_REGEX = Regex("""\([^()]*\)|\[[^\[\]]*]""")

    private fun coreTitle(title: String): String {
        var result = title
        while (true) {
            val stripped = BRACKETED_SEGMENT_REGEX.replace(result, " ")
            if (stripped == result) return result
            result = stripped
        }
    }
}
