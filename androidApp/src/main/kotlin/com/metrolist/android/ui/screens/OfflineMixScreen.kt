/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.metrolist.android.LocalMiniPlayerBottomInset
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.android.playback.OfflineMixWorker
import com.metrolist.android.playback.SongDownloadManager
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.auto_download_offline_mix
import com.metrolist.shared.generated.resources.automatic_backup_weekly
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.hours
import com.metrolist.shared.generated.resources.offline_mix
import com.metrolist.shared.generated.resources.offline_mix_balance
import com.metrolist.shared.generated.resources.offline_mix_charging
import com.metrolist.shared.generated.resources.offline_mix_count
import com.metrolist.shared.generated.resources.offline_mix_discovery
import com.metrolist.shared.generated.resources.offline_mix_discovery_hint
import com.metrolist.shared.generated.resources.offline_mix_empty
import com.metrolist.shared.generated.resources.offline_mix_estimate
import com.metrolist.shared.generated.resources.offline_mix_estimate_pending
import com.metrolist.shared.generated.resources.offline_mix_failed
import com.metrolist.shared.generated.resources.offline_mix_frequency
import com.metrolist.shared.generated.resources.offline_mix_keep
import com.metrolist.shared.generated.resources.offline_mix_kept
import com.metrolist.shared.generated.resources.offline_mix_rotation
import com.metrolist.shared.generated.resources.offline_mix_size
import com.metrolist.shared.generated.resources.offline_mix_updating
import com.metrolist.shared.generated.resources.offline_mix_waiting
import com.metrolist.shared.generated.resources.offline_mix_waiting_charge
import com.metrolist.shared.generated.resources.percent_symbol
import com.metrolist.shared.generated.resources.play
import com.metrolist.shared.generated.resources.refresh
import com.metrolist.shared.generated.resources.save
import com.metrolist.shared.generated.resources.settings
import com.metrolist.shared.generated.resources.shuffle
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.utils.rememberFileSizeFormatter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import kotlin.math.roundToInt

internal const val OFFLINE_MIX = "offline_mix"

@Composable
internal fun OfflineMixCover(modifier: Modifier) {
    Canvas(modifier.clip(RoundedCornerShape(18))) {
        val width = size.minDimension
        drawRect(Brush.linearGradient(listOf(Color(0xFF271049), Color(0xFF8541D7), Color(0xFFFF865C))))
        val spindle = Offset(width * 0.63f, width * 0.39f)
        repeat(7) { index ->
            drawCircle(Color(0xFFFFE7B5), width * (0.12f + index * 0.075f), spindle, style = Stroke(width * 0.019f))
        }
        drawCircle(Color(0xFFFFE7B5), width * 0.06f, spindle)
        drawCircle(Color(0xFF16102C), width * 0.29f, Offset(width * 0.22f, width * 0.8f))
        val ink = Color(0xFF83F8D3)
        val stroke = width * 0.04f
        val point = Offset(width * 0.22f, width * 0.85f)
        drawLine(ink, Offset(point.x, width * 0.63f), point, stroke)
        drawLine(ink, point, point - Offset(width * 0.1f, width * 0.1f), stroke)
        drawLine(ink, point, point + Offset(width * 0.1f, -width * 0.1f), stroke)
        drawLine(ink, Offset(width * 0.09f, width * 0.93f), Offset(width * 0.35f, width * 0.93f), stroke)
    }
}

internal data class MixLibrary(
    val songs: List<SongItem> = emptyList(),
    val averageBytes: Long = 0,
)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun OfflineMixScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val settings = Settings.shared
    val database: MusicDatabase = koinInject()
    val downloads: SongDownloadManager = koinInject()
    val player = LocalPlayerConnection.current
    val scope = rememberCoroutineScope()
    val inset = LocalMiniPlayerBottomInset.current
    val title = stringResource(Res.string.offline_mix)
    val library by remember(database) { offlineMixLibrary(database) }.collectAsState(initial = MixLibrary())
    val owned = remember(settings.offlineMixOwnedFiles) { downloads.ownedFiles() }
    val manager = remember(context) { WorkManager.getInstance(context) }
    val manual by remember(manager) { manager.getWorkInfosForUniqueWorkFlow(OfflineMixWorker.MANUAL) }.collectAsState(initial = emptyList())
    val periodic by remember(manager) {
        manager.getWorkInfosForUniqueWorkFlow(OfflineMixWorker.WORK_NAME)
    }.collectAsState(initial = emptyList())
    val running = (manual + periodic).any { it.state == WorkInfo.State.RUNNING }
    val pending = manual.any { !it.state.isFinished }
    var editing by rememberSaveable { mutableStateOf(false) }
    val songs = library.songs
    if (editing) MixSettingsDialog(library.averageBytes, pending) { editing = false }
    Scaffold(
        contentWindowInsets = WindowInsets(0),
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, stringResource(Res.string.back))
                    }
                },
                actions = {
                    TextButton(onClick = { editing = true }) { Text(stringResource(Res.string.settings)) }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.padding(padding),
            contentPadding = PaddingValues(bottom = inset + 16.dp),
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OfflineMixCover(Modifier.size(156.dp))
                    Text(
                        stringResource(Res.string.offline_mix_count, songs.size, settings.offlineMixSize),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    MixEstimate(library.averageBytes, settings.offlineMixSize)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            enabled = songs.isNotEmpty() && player != null,
                            onClick = { player?.playQueue(songs, 0, title, finite = true) },
                        ) {
                            Text(stringResource(Res.string.play))
                        }
                        FilledTonalButton(
                            enabled = songs.isNotEmpty() && player != null,
                            onClick = { player?.shuffleQueue(songs, title, finite = true) },
                        ) {
                            Text(stringResource(Res.string.shuffle))
                        }
                    }
                    TextButton(enabled = !running && !pending, onClick = { OfflineMixWorker.refresh(context) }) {
                        Text(stringResource(Res.string.refresh))
                    }
                    val status =
                        when {
                            running -> Res.string.offline_mix_updating
                            pending && settings.offlineMixChargingOnly -> Res.string.offline_mix_waiting_charge
                            pending -> Res.string.offline_mix_waiting
                            manual.any { it.state == WorkInfo.State.FAILED } -> Res.string.offline_mix_failed
                            songs.isEmpty() -> Res.string.offline_mix_empty
                            else -> null
                        }
                    if (status != null) Text(stringResource(status), style = MaterialTheme.typography.bodyMedium)
                }
            }
            itemsIndexed(songs, key = { _, song -> song.id }) { index, song ->
                ListItem(
                    modifier = Modifier.clickable { player?.playQueue(songs, index, title, finite = true) },
                    leadingContent = {
                        AsyncImage(
                            url = song.thumbnail,
                            modifier = Modifier.size(48.dp),
                            shape = RoundedCornerShape(8.dp),
                        )
                    },
                    supportingContent = { Text(song.artists.joinToString { it.name }, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    trailingContent = {
                        if (song.id in owned) {
                            TextButton(onClick = { scope.launch { downloads.keepDownloads(setOf(song.id)) } }) {
                                Text(stringResource(Res.string.offline_mix_keep))
                            }
                        } else {
                            Text(stringResource(Res.string.offline_mix_kept), style = MaterialTheme.typography.labelMedium)
                        }
                    },
                ) {
                    Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

internal fun offlineMixLibrary(database: MusicDatabase) =
    combine(
        database.dao().cachedAudioByKind(KIND_DOWNLOAD),
        snapshotFlow { Settings.shared.offlineMixDownloadIds },
    ) { entries, ids -> entries to ids }
        .conflate()
        .map { (entries, ids) ->
            val byId = entries.associateBy { it.songId }
            val mix = ids.split(',').distinct().mapNotNull { byId[it] }
            val stored = database.dao().getSongsByIds(mix.map { it.songId }).associateBy { it.id }
            val sizes = mix.ifEmpty { entries }.map { it.fileSize }.filter { it > 0 }
            MixLibrary(
                BlockedContent.filterPlayableSongs(mix.map { it.toSongItem(stored[it.songId]) }),
                if (sizes.isEmpty()) 0L else sizes.sum() / sizes.size,
            )
        }.flowOn(Dispatchers.IO)

@Composable
private fun MixEstimate(
    averageBytes: Long,
    count: Int,
) {
    val format = rememberFileSizeFormatter()
    Text(
        if (averageBytes > 0) {
            stringResource(Res.string.offline_mix_estimate, format(averageBytes * count))
        } else {
            stringResource(Res.string.offline_mix_estimate_pending)
        },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun MixSettingsDialog(
    averageBytes: Long,
    pending: Boolean,
    dismiss: () -> Unit,
) {
    val settings = Settings.shared
    val context = LocalContext.current
    var count by rememberSaveable { mutableIntStateOf(settings.offlineMixSize) }
    var discovery by rememberSaveable { mutableIntStateOf(settings.offlineMixDiscovery) }
    var hours by rememberSaveable { mutableIntStateOf(settings.offlineMixIntervalHours) }
    var charging by rememberSaveable { mutableStateOf(settings.offlineMixChargingOnly) }
    var enabled by rememberSaveable { mutableStateOf(settings.autoDownloadOfflineMix) }
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(Res.string.offline_mix)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.auto_download_offline_mix), Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = { enabled = it })
                }
                Text(stringResource(Res.string.offline_mix_size, count), style = MaterialTheme.typography.titleMedium)
                val sliderState = rememberSliderState(value = count.toFloat(), trackRange = 25f..500f, steps = 18)
                sliderState.value = count.toFloat()
                Slider(state = sliderState, onValueChange = { count = (it / 25).roundToInt() * 25 })
                MixEstimate(averageBytes, count)
                Text(
                    stringResource(Res.string.offline_mix_discovery, discovery, stringResource(Res.string.percent_symbol)),
                    style = MaterialTheme.typography.titleMedium,
                )
                val discoverySlider = rememberSliderState(value = discovery.toFloat(), trackRange = 0f..100f, steps = 9)
                discoverySlider.value = discovery.toFloat()
                Slider(state = discoverySlider, onValueChange = { discovery = (it / 10).roundToInt() * 10 })
                val discoveries = OfflineMixWorker.discoveryCount(count, discovery)
                Text(stringResource(Res.string.offline_mix_balance, discoveries, count - discoveries))
                Text(stringResource(Res.string.offline_mix_discovery_hint), style = MaterialTheme.typography.bodySmall)
                Text(stringResource(Res.string.offline_mix_frequency))
                listOf(24, 48, 168).forEach { interval ->
                    FilterChip(
                        selected = interval == hours,
                        onClick = { hours = interval },
                        label = {
                            Text(
                                if (interval == 168) {
                                    stringResource(Res.string.automatic_backup_weekly)
                                } else {
                                    pluralStringResource(Res.plurals.hours, interval, interval)
                                },
                            )
                        },
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(Res.string.offline_mix_charging), Modifier.weight(1f))
                    Switch(checked = charging, onCheckedChange = { charging = it })
                }
                Text(stringResource(Res.string.offline_mix_rotation), style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = {
            TextButton(onClick = {
                val mixChanged = settings.offlineMixSize != count || settings.offlineMixDiscovery != discovery
                val chargingChanged = settings.offlineMixChargingOnly != charging
                val wasEnabled = settings.autoDownloadOfflineMix
                settings.offlineMixSize = count
                settings.offlineMixDiscovery = discovery
                settings.offlineMixIntervalHours = hours
                settings.offlineMixChargingOnly = charging
                settings.autoDownloadOfflineMix = enabled
                if ((mixChanged && enabled && wasEnabled) || (pending && (mixChanged || chargingChanged))) {
                    OfflineMixWorker.refresh(context)
                }
                dismiss()
            }) { Text(stringResource(Res.string.save)) }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}
