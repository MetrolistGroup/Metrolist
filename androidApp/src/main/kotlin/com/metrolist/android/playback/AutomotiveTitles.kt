/**
 * Ganda Som (fork of Metrolist) (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.playback

// Bracketed YouTube decorations that say nothing about the song, e.g. "(Official Video)", "[Lyrics]", "(Full Playlist)".
private val decorationRegex =
    Regex(
        """\s*[(\[][^)\]]*\b(official|video|videoclip|clip|lyrics?|letra|audio|áudio|visuali[sz]er|full playlist|hd|hq|4k|m/?v)\b[^)\]]*[)\]]""",
        RegexOption.IGNORE_CASE,
    )
private val trailingSeparatorRegex = Regex("""\s*[-|•:]+\s*$""")

/** A shorter title for the car screen; the original is kept for search and voice. */
internal fun String.cleanForCar(): String {
    val cleaned =
        replace(decorationRegex, "")
            .replace(trailingSeparatorRegex, "")
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
    return cleaned.ifEmpty { this }
}
