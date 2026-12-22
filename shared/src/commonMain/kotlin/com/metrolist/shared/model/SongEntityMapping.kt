package com.metrolist.shared.model

import com.metrolist.shared.db.entities.SongEntity

fun SongItem.toEntity() =
    SongEntity(
        id = id,
        title = canonicalTitle ?: title,
        customTitle = customTitle,
        customArtist = customArtist,
        duration = duration?.toInt() ?: -1,
        thumbnailUrl = thumbnail,
        albumId = album?.id,
        albumName = album?.name,
        explicit = isExplicit,
        explicitness = artworkExplicitness,
        libraryAddToken = libraryAddToken,
        libraryRemoveToken = libraryRemoveToken,
        isUploaded = isUploaded,
        isLocal = isLocal,
        uploadEntityId = uploadEntityId,
        isVideo = isVideoType(musicVideoType),
        isEpisode = musicVideoType == "MUSIC_VIDEO_TYPE_PODCAST_EPISODE",
    )
