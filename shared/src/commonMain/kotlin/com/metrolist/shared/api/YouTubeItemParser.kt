package com.metrolist.shared.api

import com.metrolist.shared.api.YouTubeResponseParser.asArray
import com.metrolist.shared.api.YouTubeResponseParser.asObject
import com.metrolist.shared.api.YouTubeResponseParser.browseId
import com.metrolist.shared.api.YouTubeResponseParser.browsePageType
import com.metrolist.shared.api.YouTubeResponseParser.browseParams
import com.metrolist.shared.api.YouTubeResponseParser.feedbackToken
import com.metrolist.shared.api.YouTubeResponseParser.findFirstObject
import com.metrolist.shared.api.YouTubeResponseParser.isMetadataSeparator
import com.metrolist.shared.api.YouTubeResponseParser.parseUploadedSongRenderer
import com.metrolist.shared.api.YouTubeResponseParser.textContent
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.BrowseItem
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PodcastItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.isUploadedType
import com.metrolist.shared.model.parseDisplayCount
import com.metrolist.shared.utils.WHITESPACE_REGEX
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal object YouTubeItemParser {
    private val localizedCountRegex = Regex("""^\p{N}+[.,]\p{N}+\s+.+""")
    private val audienceRegex = Regex("(?i)\\b(?:views|plays|listeners|audience)\\b")
    private val yearRegex = Regex("\\d{4}")
    private val podcastDateRegex =
        Regex(
            "(?i)^(?:today|yesterday|just now|\\d+\\s*(?:minutes?|hours?|days?|weeks?|months?|years?|mo|[smhdwy])\\s+ago|(?:jan(?:uary)?|feb(?:ruary)?|mar(?:ch)?|apr(?:il)?|may|jun(?:e)?|jul(?:y)?|aug(?:ust)?|sep(?:t(?:ember)?)?|oct(?:ober)?|nov(?:ember)?|dec(?:ember)?)\\.?\\s+\\d{1,2}(?:,\\s*\\d{4})?|\\d{1,2}[/-]\\d{1,2}[/-]\\d{2,4})$",
        )

    private val textDurationRegex =
        Regex(
            """^(?:(\d+)\s*(?:hr|hrs|h|hours?))?\s*(?:(\d+)\s*(?:min|mins|m|minutes?))?\s*(?:(\d+)\s*(?:s|secs?|seconds?))?$""",
            RegexOption.IGNORE_CASE,
        )

    private fun parseTextDuration(text: String): Long? {
        val match = textDurationRegex.matchEntire(text.trim()) ?: return null
        val hours = match.groupValues[1].toLongOrNull()
        val minutes = match.groupValues[2].toLongOrNull()
        val seconds = match.groupValues[3].toLongOrNull()
        if (hours == null && minutes == null && seconds == null) return null
        return (hours ?: 0L) * 3600L + (minutes ?: 0L) * 60L + (seconds ?: 0L)
    }

    /** Episode rows list "views • date" in `subtitle` and the duration in `playbackProgress`; classify each piece by shape. */
    private fun episodeStats(item: JsonObject): Triple<String?, String?, Long?> {
        var views: String? = null
        var date: String? = null
        var duration: Long? = null
        val sources =
            listOf(
                item["subtitle"],
                item["playbackProgress"]
                    ?.jsonObject
                    ?.get("musicPlaybackProgressRenderer")
                    ?.jsonObject
                    ?.get("durationText"),
            )
        sources.forEach { source ->
            source.textContent()?.split('•', '·')?.forEach { raw ->
                val text = raw.trim()
                when {
                    text.contains("views", true) || text.contains("plays", true) -> views = views ?: text
                    text.isPodcastDateText() && !text.matches(yearRegex) -> date = date ?: text
                    else -> parseTextDuration(text)?.let { duration = duration ?: it }
                }
            }
        }
        return Triple(views, date, duration)
    }

    private fun String.isPodcastDateText(): Boolean =
        trim().replace(WHITESPACE_REGEX, " ").matches(podcastDateRegex) ||
            trim().matches(yearRegex)

    fun parseItem(item: JsonObject?): YTItem? {
        if (item == null) return null
        return try {
            item["musicCategoryListItemRenderer"]?.jsonObject?.let(::parseCategoryItem)
                ?: item["musicNavigationButtonRenderer"]?.jsonObject?.let(::parseCategoryItem)
                ?: item["musicMultiRowListItemRenderer"]?.jsonObject?.let(::parseMultiRow)
                ?: parseRenderer(unwrapRenderer(item))
        } catch (_: Exception) {
            null
        }
    }

    private fun parseRenderer(item: JsonObject): YTItem? {
        parseNavigationButton(item)?.let { return it }
        if (item["onTap"].asObject()?.watchEndpoint()?.string("videoId") != null &&
            item["title"] != null
        ) {
            parseMultiRow(item)?.let { return it }
        }
        if (item.containsKey("playbackProgress")) parseMultiRow(item)?.let { return it }
        if (item["flexColumns"] != null || item["playlistItemData"] != null) return parseResponsiveItem(item)
        return parseTwoRowItem(item)
    }

    private fun unwrapRenderer(item: JsonObject): JsonObject =
        item["musicResponsiveListItemRenderer"]?.jsonObject?.let(::unwrapRenderer)
            ?: item["musicTwoRowItemRenderer"]?.jsonObject?.let(::unwrapRenderer)
            ?: item["musicNavigationButtonRenderer"]?.jsonObject?.let(::unwrapRenderer)
            ?: item["musicMultiRowListItemRenderer"]?.jsonObject?.let(::unwrapRenderer)
            ?: item

    private fun parseNavigationButton(item: JsonObject): BrowseItem? {
        val title = item["buttonText"]?.jsonObject.runText() ?: item["text"]?.jsonObject.runText() ?: return null
        val endpoint = item["clickCommand"]?.jsonObject ?: item["navigationEndpoint"]?.jsonObject
        val browseId = endpoint.browseId() ?: return null
        return BrowseItem(browseId, title, params = endpoint.browseParams())
    }

    private fun parseCategoryItem(item: JsonObject): BrowseItem? {
        val title =
            item["buttonText"]?.jsonObject.runText()
                ?: item["text"]?.jsonObject.runText()
                ?: item["title"]?.jsonObject.runText()
                ?: return null
        val endpoint = item["clickCommand"]?.jsonObject ?: item["navigationEndpoint"]?.jsonObject ?: item["onTap"]?.jsonObject
        val browseId = endpoint.browseId() ?: return null
        return BrowseItem(browseId, title, params = endpoint.browseParams())
    }

    private fun parseMultiRow(item: JsonObject): YTItem? {
        val title =
            item["title"].firstRunText()
                ?: item["secondTitle"].firstRunText()
                ?: return null
        val endpoint =
            item["onTap"]?.jsonObject
                ?: item["navigationEndpoint"]?.jsonObject
                ?: item["playNavigationEndpoint"]?.jsonObject
                ?: item["overlay"]
                    ?.jsonObject
                    ?.get("musicItemThumbnailOverlayRenderer")
                    ?.jsonObject
                    ?.get("content")
                    ?.jsonObject
                    ?.get("musicPlayButtonRenderer")
                    ?.jsonObject
                    ?.get("playNavigationEndpoint")
                    ?.jsonObject
        val watchEndpoint = endpoint?.watchEndpoint()
        val videoId = watchEndpoint?.string("videoId") ?: return null
        val playlistSetVideoId = watchEndpoint.string("playlistSetVideoId")
        val playbackProgress =
            item["playbackProgress"]
                ?.jsonObject
                ?.get("musicPlaybackProgressRenderer")
                ?.jsonObject
        val durationText = playbackProgress?.get("durationText")
        val durationDisplayText =
            durationText.textContent()?.trim { it.isWhitespace() || it == '•' || it == '·' }?.takeIf(
                String::isNotBlank,
            )
        val duration =
            durationText.runs()?.firstNotNullOfOrNull { parseDurationSeconds(it.jsonObject.string("text")) }
                ?: parseDurationSeconds(durationDisplayText)
                ?: item.fixedColumnDuration()
        val flags = item.rendererFlags()
        val isPodcastEpisode = flags.podcastEpisode || item.hasEpisodeBrowseEndpoint()
        val allowTextDuration = isPodcastEpisode && duration == null
        val secondSubtitleRuns =
            item["secondSubtitle"].runs()?.takeIf { it.isNotEmpty() }
                ?: item["secondarySubtitle"].runs()?.takeIf { it.isNotEmpty() }
        val secondTitleRuns = item["secondTitle"].runs()?.takeIf { it.isNotEmpty() }
        val metadata =
            extractMetadata(
                secondSubtitleRuns ?: secondTitleRuns,
                isPodcastEpisode = isPodcastEpisode,
                allowTextDuration = allowTextDuration,
            )
        val fallbackMetadata =
            if (metadata.artists.isEmpty() && secondSubtitleRuns != null && secondTitleRuns != null) {
                extractMetadata(
                    secondTitleRuns,
                    isPodcastEpisode = isPodcastEpisode,
                    allowTextDuration = allowTextDuration,
                )
            } else {
                null
            }
        val artists = metadata.artists.ifEmpty { fallbackMetadata?.artists.orEmpty() }
        val podcastId = metadata.podcastId ?: fallbackMetadata?.podcastId
        val thumbnail = item.musicThumbnail()
        return if (isPodcastEpisode) {
            val (views, date, textDuration) = episodeStats(item)
            val playedMenu = item.episodePlayedMenu()
            EpisodeItem(
                videoId,
                title,
                thumbnail,
                artists.firstOrNull(),
                podcastId = podcastId,
                publishDateText = date,
                duration = duration ?: textDuration ?: metadata.duration,
                viewCountText = views ?: metadata.playCountText,
                description = item["description"]?.jsonObject.runText()?.trim(),
                playlistSetVideoId = playlistSetVideoId,
                subtitle = item["subtitle"].textContent()?.trim()?.takeIf(String::isNotBlank),
                durationText = durationDisplayText,
                playbackProgressPercent = playbackProgress?.get("playbackProgressPercentage")?.jsonPrimitive?.intOrNull,
                playbackPositionMs = watchEndpoint["startTimeSeconds"]?.jsonPrimitive?.longOrNull?.times(1000L),
                markPlayedToken = playedMenu?.markPlayedToken,
                markUnplayedToken = playedMenu?.markUnplayedToken,
                markedPlayed = playedMenu?.markedPlayed == true,
                isUnavailable = isUnavailable(item, title, duration ?: textDuration ?: metadata.duration),
            )
        } else {
            val isExplicit = flags.explicit
            val songDuration = duration ?: metadata.duration
            SongItem(
                videoId,
                title,
                thumbnail,
                artists,
                album = metadata.album,
                duration = songDuration,
                isExplicit = isExplicit,
                playlistSetVideoId = playlistSetVideoId,
                explicitness = isExplicit,
                musicVideoType = resolveParsedMusicVideoType(primaryRenderer = item, title = title, duration = songDuration),
                playCountText = metadata.playCountText,
                isNew = flags.newRelease,
                isUnavailable = isUnavailable(item, title, songDuration),
            )
        }
    }

    private fun parseResponsiveItem(item: JsonObject): YTItem? {
        if (isUploadedType(item.musicVideoType()) || item.findFirstObject("musicDeletePrivatelyOwnedEntityCommand") != null) {
            return parseUploadedSongRenderer(item)
        }
        val flexColumns = item["flexColumns"].asArray().orEmpty()
        val title =
            flexColumns
                .getOrNull(0)
                .asObject()
                ?.get("musicResponsiveListItemFlexColumnRenderer")
                .asObject()
                ?.get("text")
                .firstRunText()
                ?: if (item["playlistItemData"] != null) "" else return null
        val endpoint = item["navigationEndpoint"].asObject() ?: item["onTap"].asObject()
        val browseId = endpoint.browseId()
        val pageType = endpoint.browsePageType()
        val videoId =
            item["playlistItemData"]?.jsonObject.string("videoId")
                ?: endpoint.watchEndpoint()?.string("videoId")
                ?: item["overlay"]
                    ?.jsonObject
                    ?.get("musicItemThumbnailOverlayRenderer")
                    ?.jsonObject
                    ?.get("content")
                    ?.jsonObject
                    ?.get("musicPlayButtonRenderer")
                    ?.jsonObject
                    ?.get("playNavigationEndpoint")
                    ?.jsonObject
                    .watchEndpoint()
                    ?.string("videoId")
                ?: flexColumns
                    .getOrNull(0)
                    .flexColumnRuns()
                    ?.firstOrNull()
                    ?.jsonObject
                    ?.get("navigationEndpoint")
                    ?.jsonObject
                    .watchEndpoint()
                    ?.string("videoId")
        val playlistSetVideoId =
            item["playlistItemData"]?.jsonObject.string("playlistSetVideoId")
                ?: item.string("playlistSetVideoId")
                ?: endpoint.watchEndpoint()?.string("playlistSetVideoId")
        val thumbnail = item.musicThumbnail()

        val isAlbum = browseId != null && (pageType.isAlbumPageType() || browseId.isAlbumBrowseId())
        if (videoId != null && !isAlbum) {
            val metadataRuns = flexColumns.drop(1).flatMap { it.flexColumnRuns().orEmpty() }
            val fixedDuration = item.fixedColumnDuration()
            val flags = item.rendererFlags()
            val isPodcastEpisode =
                flags.podcastEpisode ||
                    isEpisodeBrowse(browseId, pageType) ||
                    item.hasEpisodeBrowseEndpoint()
            val metadata =
                extractMetadata(
                    JsonArray(metadataRuns),
                    isPodcastEpisode = isPodcastEpisode,
                    allowTextDuration = isPodcastEpisode && fixedDuration == null,
                )
            val artists = metadata.artists
            val album = metadata.album
            val duration = metadata.duration ?: fixedDuration
            return playableItem(
                item,
                flags,
                videoId,
                title,
                thumbnail,
                artists,
                album,
                duration,
                playlistSetVideoId,
                metadata.playCountText,
                metadata.podcastId,
                isPodcastEpisode = isPodcastEpisode,
            )
        }

        if (browseId != null) {
            val subtitleRuns =
                item["subtitle"].runs()?.takeIf { it.isNotEmpty() }
                    ?: flexColumns.getOrNull(1).flexColumnRuns()
            val isEpisode = isEpisodeBrowse(browseId, pageType)
            val isPodcastShow = !isEpisode && isPodcastShowBrowse(browseId, pageType)
            val metadata =
                extractMetadata(
                    subtitleRuns,
                    isPodcastEpisode = isEpisode,
                    isPodcastShow = isPodcastShow,
                    allowTextDuration = isEpisode,
                )
            val subtitle = subtitleRuns.subtitleText()
            val flags = item.rendererFlags()
            return browseItem(
                browseId,
                title,
                thumbnail,
                pageType,
                endpoint.browseParams(),
                metadata.artists,
                subtitle,
                flags.editable,
                subtitleRuns.extractYear(),
                metadata.type,
                isExplicit = flags.explicit,
                isNew = flags.newRelease,
                countText = subtitleRuns.collectionCountText(requirePriorContent = isPodcastShow),
                duration = metadata.duration,
                isUnavailable = isUnavailable(item, title, metadata.duration),
                podcastId = metadata.podcastId,
            )
        }
        return null
    }

    private fun parseTwoRowItem(item: JsonObject): YTItem? {
        val title =
            item["title"].firstRunText()
                ?: (item["title"] as? JsonPrimitive)?.contentOrNull
                ?: return null
        val endpoint =
            item["navigationEndpoint"]?.jsonObject
                ?: item["onTap"]?.jsonObject
                ?: item["playNavigationEndpoint"]?.jsonObject
        val browseId = endpoint.browseId()
        val pageType = endpoint.browsePageType()
        val videoId = endpoint.watchEndpoint()?.string("videoId")
        val playlistSetVideoId = endpoint.watchEndpoint()?.string("playlistSetVideoId")
        val subtitleRuns = item["subtitle"].runs()
        val flags = item.rendererFlags()
        val isPodcastEpisode =
            flags.podcastEpisode ||
                isEpisodeBrowse(browseId, pageType) ||
                item.hasEpisodeBrowseEndpoint()
        val isPodcastShow = !isPodcastEpisode && isPodcastShowBrowse(browseId, pageType)
        val metadata =
            extractMetadata(
                subtitleRuns,
                isPodcastEpisode = isPodcastEpisode,
                isPodcastShow = isPodcastShow,
                allowTextDuration = isPodcastEpisode,
            )
        val thumbnail = item.musicThumbnail()
        if (videoId != null) {
            return playableItem(
                item,
                flags,
                videoId,
                title,
                thumbnail,
                metadata.artists,
                metadata.album,
                metadata.duration,
                playlistSetVideoId,
                metadata.playCountText,
                metadata.podcastId,
                isPodcastEpisode = isPodcastEpisode,
            )
        }
        return browseId?.let {
            browseItem(
                it,
                title,
                thumbnail,
                pageType,
                endpoint.browseParams(),
                metadata.artists,
                subtitleRuns.subtitleText(),
                flags.editable,
                subtitleRuns.extractYear(),
                metadata.type,
                isExplicit = flags.explicit,
                isNew = flags.newRelease,
                countText = subtitleRuns.collectionCountText(requirePriorContent = isPodcastShow),
                duration = metadata.duration,
                isUnavailable = isUnavailable(item, title, metadata.duration),
                podcastId = metadata.podcastId,
            )
        }
    }

    private fun playableItem(
        renderer: JsonObject,
        flags: RendererFlags,
        videoId: String,
        title: String,
        thumbnail: String?,
        artists: List<ArtistTiny>,
        album: AlbumTiny?,
        duration: Long?,
        playlistSetVideoId: String?,
        playCountText: String?,
        podcastId: String?,
        isPodcastEpisode: Boolean,
    ): YTItem {
        if (isPodcastEpisode) {
            val playedMenu = renderer.episodePlayedMenu()
            return EpisodeItem(
                videoId,
                title,
                thumbnail,
                artists.firstOrNull(),
                duration = duration,
                viewCountText = playCountText,
                podcastId = podcastId,
                isUnavailable = isUnavailable(renderer, title, duration),
                playlistSetVideoId = playlistSetVideoId,
                playbackPositionMs =
                    (renderer["onTap"]?.jsonObject ?: renderer["navigationEndpoint"]?.jsonObject)
                        .watchEndpoint()
                        ?.get("startTimeSeconds")
                        ?.jsonPrimitive
                        ?.longOrNull
                        ?.times(1000L),
                playbackProgressPercent =
                    renderer["playbackProgress"]
                        ?.jsonObject
                        ?.get("musicPlaybackProgressRenderer")
                        ?.jsonObject
                        ?.get("playbackProgressPercentage")
                        ?.jsonPrimitive
                        ?.intOrNull,
                markPlayedToken = playedMenu?.markPlayedToken,
                markUnplayedToken = playedMenu?.markUnplayedToken,
                markedPlayed = playedMenu?.markedPlayed == true,
            )
        }
        val isExplicit = flags.explicit
        return SongItem(
            videoId,
            title,
            thumbnail,
            artists,
            album,
            duration,
            isExplicit = isExplicit,
            playlistSetVideoId = playlistSetVideoId,
            explicitness = isExplicit,
            musicVideoType = resolveParsedMusicVideoType(primaryRenderer = renderer, title = title, duration = duration),
            playCountText = playCountText,
            isNew = flags.newRelease,
            isUnavailable = isUnavailable(renderer, title, duration),
        )
    }

    internal fun isUnavailable(
        renderer: JsonObject,
        title: String,
        duration: Long?,
    ): Boolean {
        if (renderer.string("musicItemRendererDisplayPolicy") != "MUSIC_ITEM_RENDERER_DISPLAY_POLICY_GREY_OUT") return false
        if (title.isBlank()) return true
        // Browse restrictions belong to that client; playback may succeed with another one.
        if ((duration ?: 0L) > 0L) return false
        val titleEndpoint =
            renderer["flexColumns"]
                .asArray()
                ?.getOrNull(0)
                .flexColumnRuns()
                ?.firstOrNull()
                .asObject()
                ?.get("navigationEndpoint")
        val endpoints =
            listOf(
                renderer["onTap"],
                renderer["navigationEndpoint"],
                renderer["playNavigationEndpoint"],
                renderer["overlay"].asObject()?.findFirstObject("musicPlayButtonRenderer"),
                titleEndpoint,
            )
        return endpoints.none {
            !it
                .asObject()
                .watchEndpoint()
                ?.string("videoId")
                .isNullOrBlank()
        }
    }

    private fun browseItem(
        browseId: String,
        title: String,
        thumbnail: String?,
        pageType: String?,
        params: String?,
        artists: List<ArtistTiny>,
        subtitle: String?,
        isEditable: Boolean,
        year: String?,
        type: String? = null,
        isExplicit: Boolean = false,
        isNew: Boolean = false,
        countText: String? = null,
        duration: Long? = null,
        isUnavailable: Boolean = false,
        podcastId: String? = null,
    ): YTItem =
        when {
            isEpisodeBrowse(browseId, pageType) -> {
                EpisodeItem(
                    id = browseId.removePrefix("MPED"),
                    title = title,
                    thumbnail = thumbnail,
                    author = artists.firstOrNull(),
                    podcastId = podcastId,
                    duration = duration,
                    isUnavailable = isUnavailable,
                )
            }

            pageType.isPodcastPageType() || browseId.startsWith("MPSP") -> {
                PodcastItem(
                    browseId,
                    title,
                    thumbnail,
                    author = artists.firstOrNull { artist -> artist.id != null || artist.name != countText }?.name,
                    episodeCount = countText,
                    channelId = artists.firstOrNull { it.id?.startsWith("UC") == true }?.id,
                )
            }

            pageType.isArtistPageType() || browseId.startsWith("UC") -> {
                ArtistItem(browseId, title, thumbnail)
            }

            pageType.isAlbumPageType() || browseId.startsWith("MPREb") || browseId.contains("release_detail") -> {
                AlbumItem(
                    browseId,
                    title,
                    thumbnail,
                    artists,
                    year = year,
                    type = type,
                    songCount = parseDisplayCount(countText),
                    isExplicit = isExplicit,
                    isNew = isNew,
                )
            }

            pageType.isPlaylistPageType() || browseId.isPlaylistBrowseId() -> {
                PlaylistItem(
                    browseId,
                    title,
                    thumbnail,
                    author = artists.firstOrNull()?.name?.takeUnless { browseId.isMixPlaylistId() },
                    songCount = countText,
                    isEditable = isEditable,
                    subtitle = subtitle,
                )
            }

            else -> {
                BrowseItem(browseId, title, thumbnail, params, subtitle)
            }
        }

    private class MetadataCollector(
        private val isPodcastEpisode: Boolean,
        private val isPodcastShow: Boolean,
        private val allowTextDuration: Boolean,
        private val hasMultipleTokens: Boolean,
    ) {
        val artists = mutableListOf<ArtistTiny>()
        val ambiguousLinks = mutableListOf<Pair<String, String>>()
        val unlinked = mutableListOf<String>()
        var album: AlbumTiny? = null
        var duration: Long? = null
        var playCountText: String? = null
        var type: String? = null
        private var hasSeenToken = false
        private var hasSeenDate = false

        fun markDateSeen() {
            hasSeenToken = true
            hasSeenDate = true
        }

        fun classify(
            text: String,
            endpoint: JsonObject?,
        ) {
            if (text.isBlank()) return
            val isLeadingToken = !hasSeenToken
            hasSeenToken = true
            val browseId = endpoint.browseId()
            if (browseId != null && (endpoint.browsePageType().isAlbumPageType() || browseId.isAlbumBrowseId())) {
                album = AlbumTiny(browseId, text)
                return
            }
            if (browseId != null && (endpoint.browsePageType().isArtistPageType() || browseId.startsWith("UC"))) {
                artists += ArtistTiny(browseId, text)
                return
            }
            if (browseId != null) {
                ambiguousLinks += browseId to text
                return
            }
            val lower = text.lowercase()
            val hasPriorContent =
                type != null || hasSeenDate || artists.isNotEmpty() || ambiguousLinks.isNotEmpty() ||
                    unlinked.isNotEmpty() || album != null || playCountText != null
            when {
                lower in setOf("song", "video", "album", "single", "ep", "playlist") ||
                    (isLeadingToken && isPodcastShow && lower == "podcast") ||
                    (isLeadingToken && isPodcastEpisode && hasMultipleTokens && lower == "episode") -> type = text

                lower.contains("views") ||
                    lower.contains("plays") ||
                    lower.contains("listeners") ||
                    lower.contains("audience") -> playCountText = text

                parseDurationSeconds(text) != null -> duration = parseDurationSeconds(text)

                allowTextDuration &&
                    hasPriorContent &&
                    text.any(Char::isWhitespace) &&
                    parseTextDuration(text) != null -> duration = parseTextDuration(text)

                text.firstOrNull()?.isDigit() == true &&
                    (
                        artists.isNotEmpty() || ambiguousLinks.isNotEmpty() || unlinked.isNotEmpty() ||
                            localizedCountRegex.matches(text)
                    ) -> playCountText = text

                else -> unlinked += text
            }
        }
    }

    internal fun extractMetadata(
        runs: JsonArray?,
        isPodcastEpisode: Boolean = false,
        isPodcastShow: Boolean = false,
        allowTextDuration: Boolean = false,
    ): Metadata {
        val isPodcastOrEpisode = isPodcastEpisode || isPodcastShow
        val tokens =
            buildList {
                runs?.forEach { element ->
                    val run = element.jsonObject
                    val text = run.string("text")?.trim().orEmpty()
                    if (text.isMetadataSeparator() || (isPodcastOrEpisode && (text == "·" || text == "|"))) return@forEach
                    val endpoint = run["navigationEndpoint"]?.jsonObject
                    if (endpoint.browseId() == null && (" • " in text || (isPodcastOrEpisode && " · " in text))) {
                        val parts = if (isPodcastOrEpisode) text.split(" • ", " · ") else text.split(" • ")
                        parts.forEach { rawPart ->
                            val part = rawPart.trim()
                            if (part.isNotBlank() && !part.isMetadataSeparator()) {
                                add(Triple(part, null, true))
                            }
                        }
                    } else {
                        add(Triple(text, endpoint, false))
                    }
                }
            }
        val collector =
            MetadataCollector(
                isPodcastEpisode = isPodcastEpisode,
                isPodcastShow = isPodcastShow,
                allowTextDuration = allowTextDuration,
                hasMultipleTokens = tokens.size > 1,
            )
        tokens.forEach { (text, endpoint, fromSplit) ->
            if (endpoint.browseId() == null && (!fromSplit || isPodcastOrEpisode) && text.isPodcastDateText()) {
                collector.markDateSeen()
            } else {
                collector.classify(text, endpoint)
            }
        }
        val artists = collector.artists
        val ambiguousLinks = collector.ambiguousLinks
        val unlinked = collector.unlinked
        var album = collector.album
        val duration = collector.duration
        val playCountText = collector.playCountText
        val type = collector.type
        val names =
            unlinked.filterNot {
                it.matches(yearRegex)
            }
        val podcastId =
            runs?.firstNotNullOfOrNull { element ->
                val endpoint = element.jsonObject["navigationEndpoint"]?.jsonObject
                endpoint.browseId()?.takeIf { id ->
                    id.startsWith("MPSP") || endpoint.browsePageType() == "MUSIC_PAGE_TYPE_PODCAST_SHOW_DETAIL_PAGE"
                }
            }

        var artistLinkIndex: Int? = null
        if (artists.isEmpty()) {
            val linkedCreatorIndex =
                ambiguousLinks.indexOfFirst { (id, _) ->
                    id.startsWith("UC") ||
                        id.startsWith("FEmusic_library_privately_owned_artist")
                }
            if (linkedCreatorIndex >= 0) {
                val linkedCreator = ambiguousLinks[linkedCreatorIndex]
                artistLinkIndex = linkedCreatorIndex
                artists += ArtistTiny(linkedCreator.first, linkedCreator.second)
            } else if (names.isNotEmpty()) {
                // A localized type label can precede an unlinked podcast creator.
                artists += ArtistTiny(null, if (isPodcastOrEpisode) names.last() else names.first())
            } else if (ambiguousLinks.isNotEmpty()) {
                val candidateIndex =
                    ambiguousLinks.indexOfFirst { (id, _) -> id.startsWith("MPSP") || id == podcastId }.takeIf { it >= 0 } ?: 0
                val candidate = ambiguousLinks[candidateIndex]
                val artistId = candidate.first.takeUnless { it.isAlbumBrowseId() || it.startsWith("MPSP") || it == podcastId }
                artistLinkIndex = candidateIndex
                artists += ArtistTiny(artistId, candidate.second)
            }
        }

        if (album == null) {
            val albumCandidate =
                ambiguousLinks
                    .withIndex()
                    .firstOrNull { (index, _) -> index != artistLinkIndex }
                    ?.value
            if (albumCandidate != null) {
                album = AlbumTiny(albumCandidate.first, albumCandidate.second)
            } else {
                // Digit-prefixed unlinked album candidates are often localized play counts, unlike linked artists such as 2Pac.
                names
                    .filterNot { name -> name.firstOrNull()?.isDigit() == true || artists.any { it.name == name } }
                    .firstOrNull()
                    ?.let { album = AlbumTiny(null, it) }
            }
        }

        return Metadata(artists, album, duration, playCountText, type, podcastId)
    }

    private fun JsonObject.musicThumbnail(): String? {
        val thumbnailContainer = this["thumbnailRenderer"].asObject() ?: this["thumbnail"].asObject()
        return thumbnailContainer
            ?.get("musicThumbnailRenderer")
            .asObject()
            ?.get("thumbnail")
            .asObject()
            ?.get("thumbnails")
            .asArray()
            .largestThumbnailUrl()
            ?.withThumbnailSize("s0")
    }

    private fun JsonArray?.largestThumbnailUrl(): String? {
        var largestUrl: String? = null
        var largestSize = -1L
        this?.forEach { thumbnail ->
            val value = thumbnail.jsonObject
            val url = value.string("url") ?: return@forEach
            val width = value.string("width")?.toLongOrNull() ?: 0L
            val height = value.string("height")?.toLongOrNull() ?: 0L
            val size = if (width > 0L && height > 0L) width * height else maxOf(width, height)
            if (size >= largestSize) {
                largestUrl = url
                largestSize = size
            }
        }
        return largestUrl
    }

    private data class EpisodePlayedMenu(
        val markPlayedToken: String,
        val markUnplayedToken: String,
        val markedPlayed: Boolean,
    )

    private fun JsonObject.episodePlayedMenu(): EpisodePlayedMenu? {
        val items =
            this["menu"]
                ?.jsonObject
                ?.get("menuRenderer")
                ?.jsonObject
                ?.get("items")
                ?.jsonArray
                ?: return null
        for (item in items) {
            val renderer = item.jsonObject["toggleMenuServiceItemRenderer"]?.jsonObject ?: continue
            val defaultIcon = renderer["defaultIcon"]?.jsonObject.string("iconType")
            val toggledIcon = renderer["toggledIcon"]?.jsonObject.string("iconType")
            if (defaultIcon != "CHECK" || toggledIcon != "ARROW_UNDO") continue
            val markPlayedToken = renderer["defaultServiceEndpoint"]?.jsonObject.feedbackToken() ?: continue
            val markUnplayedToken = renderer["toggledServiceEndpoint"]?.jsonObject.feedbackToken() ?: continue
            return EpisodePlayedMenu(
                markPlayedToken = markPlayedToken,
                markUnplayedToken = markUnplayedToken,
                markedPlayed = renderer["isToggled"]?.jsonPrimitive?.booleanOrNull == true,
            )
        }
        return null
    }

    private fun JsonObject?.watchEndpoint(): JsonObject? {
        val value = this ?: return null
        value["watchEndpoint"]?.jsonObject?.let { return it }
        listOf("innertubeCommand", "playNavigationEndpoint", "navigationEndpoint", "command")
            .firstNotNullOfOrNull { key -> value[key]?.jsonObject?.watchEndpoint() }
            ?.let { return it }
        return null
    }

    private fun JsonObject?.string(key: String): String? = this?.get(key)?.jsonPrimitive?.contentOrNull

    private fun JsonElement?.runs(): JsonArray? = asObject()?.get("runs").asArray()

    private fun JsonObject.fixedColumnDuration(): Long? =
        parseDurationSeconds(
            this["fixedColumns"]
                .asArray()
                ?.getOrNull(0)
                .asObject()
                ?.get("musicResponsiveListItemFixedColumnRenderer")
                .asObject()
                ?.get("text")
                .textContent(),
        )

    private fun JsonElement?.firstRunText(): String? = runs().firstText() ?: (this as? JsonObject)?.string("simpleText")

    private fun JsonElement?.flexColumnRuns(): JsonArray? =
        asObject()
            ?.get("musicResponsiveListItemFlexColumnRenderer")
            .asObject()
            ?.get("text")
            .asObject()
            ?.get("runs")
            .asArray()

    private fun JsonArray?.firstText(): String? = this?.getOrNull(0)?.jsonObject?.string("text")

    private fun JsonArray?.subtitleText(): String? =
        this
            ?.joinToString("") { it.jsonObject.string("text").orEmpty() }
            ?.trim()
            ?.replace(" • ", " •\u00a0")
            ?.replace(" · ", " ·\u00a0")
            ?.takeIf(String::isNotEmpty)

    private fun JsonArray?.collectionCountText(requirePriorContent: Boolean = false): String? {
        val runs = this ?: return null
        val last = runs.lastOrNull()?.jsonObject ?: return null
        if (last["navigationEndpoint"] != null) return null
        val lastText = last.string("text") ?: return null
        val text =
            lastText
                .substringAfterLast(" • ")
                .substringAfterLast(" · ")
                .trim()
        // A sole subtitle run is the creator, even when it starts with a number.
        if (requirePriorContent && text == lastText.trim()) {
            val hasPriorRun =
                runs.dropLast(1).any { run ->
                    run.jsonObject
                        .string("text")
                        ?.trim()
                        ?.let { prior -> !prior.isMetadataSeparator() && prior != "·" && prior != "|" } == true
                }
            if (!hasPriorRun) return null
        }
        return text.takeIf {
            text.firstOrNull()?.isDigit() == true && text.any(Char::isWhitespace) && text.any(Char::isLetter) &&
                !text.contains(audienceRegex)
        }
    }

    private fun JsonArray?.extractYear(): String? =
        this?.firstNotNullOfOrNull {
            it.jsonObject
                .string("text")
                ?.trim()
                ?.takeIf(yearRegex::matches)
        }

    private fun JsonObject?.runText(): String? =
        this
            ?.get("runs")
            ?.jsonArray
            ?.joinToString("") { it.jsonObject.string("text").orEmpty() }
            ?.takeIf(String::isNotBlank)

    private fun String?.isPlaylistPageType(): Boolean = this?.contains("PLAYLIST") == true

    private fun String?.isAlbumPageType(): Boolean = this?.contains("ALBUM") == true

    private fun String?.isArtistPageType(): Boolean = this?.contains("ARTIST") == true || this?.contains("USER_CHANNEL") == true

    private fun String?.isPodcastPageType(): Boolean = this?.contains("PODCAST") == true

    private fun isEpisodeBrowse(
        browseId: String?,
        pageType: String?,
    ): Boolean =
        browseId?.startsWith("MPED") == true ||
            pageType == "MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE" ||
            pageType?.contains("PODCAST_EPISODE") == true

    private fun JsonObject.hasEpisodeBrowseEndpoint(): Boolean {
        val titleEndpoint =
            this["title"]
                .runs()
                ?.firstOrNull()
                .asObject()
                ?.get("navigationEndpoint")
                .asObject()
        val firstFlexEndpoint =
            this["flexColumns"]
                .asArray()
                ?.getOrNull(0)
                .flexColumnRuns()
                ?.firstOrNull()
                .asObject()
                ?.get("navigationEndpoint")
                .asObject()
        return listOfNotNull(
            this["navigationEndpoint"].asObject(),
            this["onTap"].asObject(),
            titleEndpoint,
            firstFlexEndpoint,
        ).any { endpoint ->
            isEpisodeBrowse(endpoint.browseId(), endpoint.browsePageType())
        }
    }

    private fun isPodcastShowBrowse(
        browseId: String?,
        pageType: String?,
    ): Boolean =
        browseId?.startsWith("MPSP") == true ||
            (pageType.isPodcastPageType() && !isEpisodeBrowse(browseId, pageType))

    private fun String.isAlbumBrowseId(): Boolean =
        startsWith("MPREb") || contains("release_detail") || startsWith("FEmusic_release_detail")

    private fun String.isPlaylistBrowseId(): Boolean =
        startsWith("FEmusic_library_") || startsWith("VL") || startsWith("PL") || startsWith("RD") || startsWith("LM:")

    internal data class Metadata(
        val artists: List<ArtistTiny>,
        val album: AlbumTiny?,
        val duration: Long?,
        val playCountText: String? = null,
        val type: String? = null,
        val podcastId: String? = null,
    )
}
