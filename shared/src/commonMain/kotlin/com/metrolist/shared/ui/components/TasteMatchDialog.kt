/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.metrolist.shared.api.lastfm.LastFmHistoryCache
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.copied
import com.metrolist.shared.generated.resources.copy
import com.metrolist.shared.generated.resources.taste_match
import com.metrolist.shared.generated.resources.taste_match_contrast
import com.metrolist.shared.generated.resources.taste_match_description
import com.metrolist.shared.generated.resources.taste_match_invalid
import com.metrolist.shared.generated.resources.taste_match_no_history
import com.metrolist.shared.generated.resources.taste_match_nothing_shared
import com.metrolist.shared.generated.resources.taste_match_other_code
import com.metrolist.shared.generated.resources.taste_match_paste
import com.metrolist.shared.generated.resources.taste_match_playlist_name
import com.metrolist.shared.generated.resources.taste_match_qr
import com.metrolist.shared.generated.resources.taste_match_save
import com.metrolist.shared.generated.resources.taste_match_save_failed
import com.metrolist.shared.generated.resources.taste_match_saved
import com.metrolist.shared.generated.resources.taste_match_scan
import com.metrolist.shared.generated.resources.taste_match_score
import com.metrolist.shared.generated.resources.taste_match_shared_artists
import com.metrolist.shared.generated.resources.taste_match_shared_songs
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.taste.TasteComparison
import com.metrolist.shared.taste.TasteMatch
import com.metrolist.shared.taste.TasteSnapshot
import com.metrolist.shared.taste.saveTasteBlend
import com.metrolist.shared.taste.tasteSnapshot
import com.metrolist.shared.ui.utils.setText
import io.github.alexzhirkevich.qrose.rememberQrCodePainter
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock

private const val LISTED_ENTRIES = 8

/** Shows this listener's code and compares it with a scanned or pasted one. Nothing leaves the device by itself. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun TasteMatchDialog(
    database: MusicDatabase,
    onScan: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    var mine by remember(database) { mutableStateOf<TasteSnapshot?>(null) }
    var pasted by remember { mutableStateOf("") }
    var theirs by remember { mutableStateOf<TasteSnapshot?>(null) }
    var invalid by remember { mutableStateOf(false) }
    val pending by TasteMatch.pendingLink.collectAsState()

    LaunchedEffect(database) {
        val local = database.tasteSnapshot()
        // Last.fm can take a while, so the local code shows first.
        if (!local.isEmpty) mine = local
        val lastFm = LastFmHistoryCache.listens(0L, Clock.System.now().toEpochMilliseconds())
        mine = if (lastFm.isEmpty()) local else database.tasteSnapshot(lastFm)
    }
    LaunchedEffect(pending) {
        val link = pending ?: return@LaunchedEffect
        val decoded = TasteMatch.decode(link)
        invalid = decoded == null
        theirs = decoded
        TasteMatch.pendingLink.value = null
    }

    fun close() {
        TasteMatch.pendingLink.value = null
        onDismiss()
    }

    AlertDialog(
        onDismissRequest = ::close,
        title = { Text(stringResource(Res.string.taste_match)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val own = mine
                val other = theirs
                when {
                    own == null -> LinearWavyProgressIndicator(Modifier.fillMaxWidth())
                    own.isEmpty -> Text(stringResource(Res.string.taste_match_no_history))
                    other == null -> OwnCode(own)
                    else -> Result(database, TasteMatch.compare(own, other))
                }
                if (own != null && !own.isEmpty) {
                    if (other == null) {
                        if (onScan != null) {
                            FilledTonalButton(onClick = onScan, shapes = ButtonDefaults.shapes()) {
                                Text(stringResource(Res.string.taste_match_scan))
                            }
                        }
                        OutlinedTextField(
                            value = pasted,
                            onValueChange = { text ->
                                pasted = text
                                val decoded = TasteMatch.decode(text)
                                invalid = text.isNotBlank() && decoded == null
                                theirs = decoded
                            },
                            label = { Text(stringResource(Res.string.taste_match_paste)) },
                            isError = invalid,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (invalid) {
                            Text(stringResource(Res.string.taste_match_invalid), color = MaterialTheme.colorScheme.error)
                        }
                    } else {
                        TextButton(
                            onClick = {
                                theirs = null
                                pasted = ""
                            },
                            shapes = ButtonDefaults.shapes(),
                        ) { Text(stringResource(Res.string.taste_match_other_code)) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = ::close, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.close)) }
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun OwnCode(snapshot: TasteSnapshot) {
    val link = remember(snapshot) { TasteMatch.encode(snapshot) }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember(link) { mutableStateOf(false) }
    Text(stringResource(Res.string.taste_match_description))
    // Scanners need dark modules on a light margin, whatever the app theme is.
    Box(
        Modifier
            .widthIn(max = 280.dp)
            .fillMaxWidth()
            .background(Color.White, RoundedCornerShape(16.dp))
            .padding(16.dp),
    ) {
        Image(
            painter = rememberQrCodePainter(link),
            contentDescription = stringResource(Res.string.taste_match_qr),
            modifier = Modifier.fillMaxWidth().aspectRatio(1f),
        )
    }
    FilledTonalButton(
        onClick = {
            scope.launch {
                clipboard.setText(link)
                copied = true
            }
        },
        shapes = ButtonDefaults.shapes(),
    ) { Text(stringResource(if (copied) Res.string.copied else Res.string.copy)) }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun Result(
    database: MusicDatabase,
    comparison: TasteComparison,
) {
    val scope = rememberCoroutineScope()
    var songs by remember(comparison) { mutableStateOf<List<SongItem>?>(null) }
    var saving by remember(comparison) { mutableStateOf(false) }
    var savedCount by remember(comparison) { mutableStateOf<Int?>(null) }
    var failed by remember(comparison) { mutableStateOf(false) }
    LaunchedEffect(comparison) {
        val byId = GlobalYouTubeRepository.instance.getSongsMetadata(comparison.blendTrackIds).associateBy { it.id }
        songs = comparison.blendTrackIds.mapNotNull(byId::get)
    }

    Text(
        stringResource(Res.string.taste_match_score, comparison.percentage, "%"),
        style = MaterialTheme.typography.headlineMedium,
    )
    val loaded = songs
    val sharedSongs =
        loaded
            .orEmpty()
            .filter { it.id in comparison.sharedTrackIds }
            .map { song -> "${song.title} - ${song.artists.joinToString { it.name }}" }
    Section(stringResource(Res.string.taste_match_shared_artists), comparison.sharedArtists)
    Section(stringResource(Res.string.taste_match_shared_songs), sharedSongs)
    Section(stringResource(Res.string.taste_match_contrast), comparison.contrastingArtists)
    if (comparison.sharedArtists.isEmpty() && comparison.sharedTrackIds.isEmpty()) {
        Text(stringResource(Res.string.taste_match_nothing_shared))
    }
    if (loaded == null || saving) LinearWavyProgressIndicator(Modifier.fillMaxWidth())
    val count = savedCount
    if (count != null) {
        Text(stringResource(Res.string.taste_match_saved, count))
    } else {
        FilledTonalButton(
            onClick = {
                saving = true
                failed = false
                scope.launch {
                    saveTasteBlend(
                        database,
                        GlobalYouTubeRepository.instance,
                        getString(Res.string.taste_match_playlist_name),
                        loaded.orEmpty(),
                    ).onSuccess { savedCount = it }
                        .onFailure { failed = true }
                    saving = false
                }
            },
            enabled = !loaded.isNullOrEmpty() && !saving,
            shapes = ButtonDefaults.shapes(),
        ) { Text(stringResource(Res.string.taste_match_save)) }
    }
    if (failed) Text(stringResource(Res.string.taste_match_save_failed), color = MaterialTheme.colorScheme.error)
}

@Composable
private fun Section(
    title: String,
    entries: List<String>,
) {
    if (entries.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
        entries.take(LISTED_ENTRIES).forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
    }
}
