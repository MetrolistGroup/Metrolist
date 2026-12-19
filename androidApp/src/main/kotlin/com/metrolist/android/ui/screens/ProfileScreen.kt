package com.metrolist.android.ui.screens

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import com.metrolist.shared.generated.resources.streak_days_unit
import com.metrolist.shared.generated.resources.streak_recover_button
import com.metrolist.shared.generated.resources.streak_recover_desc
import com.metrolist.shared.generated.resources.streak_recover_left
import com.metrolist.shared.generated.resources.streak_recover_listen
import com.metrolist.shared.generated.resources.streak_recover_none
import com.metrolist.shared.generated.resources.streak_recover_title
import com.metrolist.shared.generated.resources.streak_days_left
import com.metrolist.shared.generated.resources.streak_current_flame
import com.metrolist.shared.generated.resources.streak_music_days
import com.metrolist.shared.generated.resources.streak_longest
import com.metrolist.shared.generated.resources.streak_top_level
import com.metrolist.shared.generated.resources.streak_days_to_next
import com.metrolist.shared.generated.resources.streak_days_in_row
import com.metrolist.shared.generated.resources.streak_levels_subtitle
import com.metrolist.shared.generated.resources.streak_levels_title
import com.metrolist.shared.generated.resources.profile_top_empty
import com.metrolist.shared.generated.resources.profile_plays_count
import com.metrolist.shared.generated.resources.profile_period_all
import com.metrolist.shared.generated.resources.profile_period_month
import com.metrolist.shared.generated.resources.profile_period_week
import com.metrolist.shared.generated.resources.profile_top_songs
import com.metrolist.shared.generated.resources.profile_top_artists
import com.metrolist.shared.generated.resources.profile_play_favorite_on_open
import com.metrolist.shared.generated.resources.profile_mood_placeholder
import com.metrolist.shared.generated.resources.profile_mood
import com.metrolist.shared.ui.glass.iosMaterial
import androidx.compose.ui.unit.sp
import androidx.compose.ui.draw.alpha
import androidx.compose.material3.Switch
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.metrolist.android.LocalMiniPlayerBottomInset
import com.metrolist.android.data.HistoryEntry
import com.metrolist.android.data.PlayHistoryRepository
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.error_unknown
import com.metrolist.shared.generated.resources.profile_best_streak
import com.metrolist.shared.generated.resources.profile_bio
import com.metrolist.shared.generated.resources.profile_bio_placeholder
import com.metrolist.shared.generated.resources.profile_banner_drag_hint
import com.metrolist.shared.generated.resources.profile_change_banner
import com.metrolist.shared.generated.resources.profile_change_photo
import com.metrolist.shared.generated.resources.profile_display_name
import com.metrolist.shared.generated.resources.profile_duration_hours_minutes
import com.metrolist.shared.generated.resources.profile_edit
import com.metrolist.shared.generated.resources.profile_favorite_song
import com.metrolist.shared.generated.resources.profile_favorite_song_empty
import com.metrolist.shared.generated.resources.profile_name_placeholder
import com.metrolist.shared.generated.resources.profile_pick_favorite
import com.metrolist.shared.generated.resources.profile_recently_played
import com.metrolist.shared.generated.resources.profile_recently_played_empty
import com.metrolist.shared.generated.resources.profile_stat_listening_time
import com.metrolist.shared.generated.resources.profile_stat_plays
import com.metrolist.shared.generated.resources.profile_stat_top_artist
import com.metrolist.shared.generated.resources.profile_streak
import com.metrolist.shared.generated.resources.profile_streak_days
import com.metrolist.shared.generated.resources.profile_view_history
import com.metrolist.shared.generated.resources.remove
import com.metrolist.shared.generated.resources.save
import com.metrolist.shared.generated.resources.search_songs
import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle as JavaTextStyle
import java.time.temporal.TemporalAdjusters
import java.time.temporal.WeekFields
import java.util.Locale

private const val HISTORY_SCAN_LIMIT = 10000
private const val RECENT_SONG_COUNT = 10
private const val PICKER_SONG_COUNT = 60

@Composable
fun ProfileScreen(
    onNavigateToHistory: () -> Unit,
    onNavigateToStats: () -> Unit,
) {
    val repository = koinInject<PlayHistoryRepository>()
    val playerConnection = LocalPlayerConnection.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var history by remember { mutableStateOf<List<HistoryEntry>>(emptyList()) }
    LaunchedEffect(Unit) {
        history = runCatching { repository.getRecentPlays(limit = HISTORY_SCAN_LIMIT) }.getOrDefault(emptyList())
    }

    val recentSongs = remember(history) { history.distinctBy { it.songId }.take(PICKER_SONG_COUNT) }
    var recoveries by remember { mutableStateOf(parseStreakRecoveries(Settings.shared.streakRecoveries)) }
    val streak =
        remember(history, recoveries) {
            computeStreaks(history.map { it.playedAt }, recoveries.flatMapTo(mutableSetOf()) { it.restored })
        }
    val recovery = remember(history, recoveries) { computeStreakRecovery(history, recoveries) }
    val achievementStats = remember(history, streak, recoveries) { computeAchievementStats(history, streak, recoveries) }
    val listenedDays: Set<LocalDate> =
        remember(history, recoveries) {
            history.filter { it.playedAt > 0L }.mapTo(mutableSetOf()) { it.localDate() } +
                recoveries.flatMap { it.restored }
        }
    val stats = remember(history) { computeStats(history) }
    var showStreak by remember { mutableStateOf(false) }
    var period by remember { mutableStateOf(ProfilePeriod.MONTH) }
    val periodEntries =
        remember(history, period) {
            val days = period.days
            if (days == null) {
                history
            } else {
                val cutoff = System.currentTimeMillis() - days * 24L * 60L * 60L * 1000L
                history.filter { it.playedAt >= cutoff }
            }
        }
    val topArtists = remember(periodEntries) { rankArtists(periodEntries, 3) }
    val topSongs = remember(periodEntries) { rankSongs(periodEntries, 5) }

    var showEdit by remember { mutableStateOf(false) }
    var showPicker by remember { mutableStateOf(false) }

    val bannerPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val saved = saveProfileImage(context, uri, "banner", Settings.shared.profileBannerPath)
                if (saved != null) Settings.shared.profileBannerPath = saved
            }
        }
    val avatarPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                val saved = saveProfileImage(context, uri, "avatar", Settings.shared.profileAvatarPath)
                if (saved != null) Settings.shared.profileAvatarPath = saved
            }
        }

    val bannerPath = Settings.shared.profileBannerPath
    val avatarPath = Settings.shared.profileAvatarPath
    val name = Settings.shared.profileName.ifBlank { stringResource(Res.string.profile_name_placeholder) }
    val bio = Settings.shared.profileBio.ifBlank { stringResource(Res.string.profile_bio_placeholder) }
    val favoriteId = Settings.shared.profileFavoriteSongId

    fun playSongs(
        songs: List<SongItem>,
        index: Int,
        title: String,
    ) {
        playerConnection?.playQueue(
            songs = songs,
            startIndex = index,
            queueTitle = title,
            finite = true,
            shuffleModeEnabled = false,
        )
    }

    val recentTitle = stringResource(Res.string.profile_recently_played)
    val favoriteTitle = stringResource(Res.string.profile_favorite_song)
    val topRecent = remember(recentSongs) { recentSongs.take(RECENT_SONG_COUNT) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = LocalMiniPlayerBottomInset.current + 24.dp),
    ) {
        item {
            ProfileHeader(
                bannerPath = bannerPath,
                avatarPath = avatarPath,
                bannerFocusY = Settings.shared.profileBannerFocusY,
                onBannerFocusChange = { Settings.shared.profileBannerFocusY = it },
                mood = Settings.shared.profileMood,
                onEdit = { showEdit = true },
            )
        }
        item {
            Column(modifier = Modifier.padding(horizontal = 20.dp)) {
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    Spacer(Modifier.width(10.dp))
                    StreakChip(streak = streak, onClick = { showStreak = true })
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = bio,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(20.dp))
                SectionTitle(favoriteTitle)
                Spacer(Modifier.height(8.dp))
                FavoriteSongCard(
                    hasSong = favoriteId.isNotBlank(),
                    title = Settings.shared.profileFavoriteSongTitle,
                    artists = Settings.shared.profileFavoriteSongArtists,
                    thumbnail = Settings.shared.profileFavoriteSongThumbnail,
                    onClick = {
                        if (favoriteId.isBlank()) {
                            showPicker = true
                        } else {
                            playSongs(listOf(favoriteSongItem()), 0, favoriteTitle)
                        }
                    },
                )
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatCard(
                        modifier = Modifier.weight(1f),
                        label = stringResource(Res.string.profile_stat_plays),
                        value = stats.plays.toString(),
                        onClick = onNavigateToStats,
                    )
                    StatCard(
                        modifier = Modifier.weight(1f),
                        label = stringResource(Res.string.profile_stat_listening_time),
                        value =
                            stringResource(
                                Res.string.profile_duration_hours_minutes,
                                stats.totalMinutes / 60,
                                stats.totalMinutes % 60,
                            ),
                        onClick = onNavigateToStats,
                    )
                }
                Spacer(Modifier.height(24.dp))
                PeriodChips(selected = period, onSelect = { period = it })
                Spacer(Modifier.height(16.dp))
                SectionTitle(stringResource(Res.string.profile_top_artists))
                Spacer(Modifier.height(16.dp))
                if (topArtists.isEmpty()) {
                    EmptyHint(stringResource(Res.string.profile_top_empty))
                } else {
                    TopArtistsPodium(topArtists)
                }
                Spacer(Modifier.height(24.dp))
                SectionTitle(stringResource(Res.string.profile_top_songs))
                Spacer(Modifier.height(8.dp))
                if (topSongs.isEmpty()) {
                    EmptyHint(stringResource(Res.string.profile_top_empty))
                } else {
                    TopSongsList(topSongs)
                }
                Spacer(Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    SectionTitle(recentTitle)
                    TextButton(onClick = onNavigateToHistory) {
                        Text(stringResource(Res.string.profile_view_history))
                    }
                }
            }
        }
        if (topRecent.isEmpty()) {
            item {
                Text(
                    text = stringResource(Res.string.profile_recently_played_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
                )
            }
        } else {
            item {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(topRecent, key = { it.songId }) { entry ->
                        RecentSongCard(
                            entry = entry,
                            onClick = {
                                val songs = topRecent.map { it.toSongItem() }
                                playSongs(songs, topRecent.indexOf(entry), recentTitle)
                            },
                        )
                    }
                }
            }
        }
    }

    LaunchedEffect(Unit) {
        if (Settings.shared.profilePlayFavoriteOnOpen && Settings.shared.profileFavoriteSongId.isNotBlank()) {
            playSongs(listOf(favoriteSongItem()), 0, favoriteTitle)
        }
    }

    if (showStreak) {
        StreakSheet(
            streak = streak,
            achievements = achievementStats,
            playedDays = listenedDays,
            recovery = recovery,
            onRecover = {
                recoveries = recoveries + StreakRecovery(LocalDate.now(), recovery.missedDays)
                Settings.shared.streakRecoveries = encodeStreakRecoveries(recoveries)
            },
            onDismiss = { showStreak = false },
        )
    }

    if (showEdit) {
        EditProfileDialog(
            onDismiss = { showEdit = false },
            onPickBanner = { bannerPicker.launch("image/*") },
            onPickAvatar = { avatarPicker.launch("image/*") },
            onPickFavorite = {
                showEdit = false
                showPicker = true
            },
        )
    }

    if (showPicker) {
        FavoritePickerDialog(
            recent = recentSongs,
            onDismiss = { showPicker = false },
            onPick = { song ->
                Settings.shared.profileFavoriteSongId = song.id
                Settings.shared.profileFavoriteSongTitle = song.title
                Settings.shared.profileFavoriteSongArtists = song.artists
                Settings.shared.profileFavoriteSongThumbnail = song.thumbnail.orEmpty()
                showPicker = false
            },
        )
    }
}

@Composable
private fun ProfileHeader(
    bannerPath: String,
    avatarPath: String,
    bannerFocusY: Float,
    onBannerFocusChange: (Float) -> Unit,
    mood: String,
    onEdit: () -> Unit,
) {
    val avatarSize = 96.dp
    var focus by remember(bannerFocusY) { mutableFloatStateOf(bannerFocusY) }
    val hasBanner = bannerPath.isNotBlank() && File(bannerPath).exists()
    Box(modifier = Modifier.fillMaxWidth().height(180.dp + avatarSize / 2)) {
        Box(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(180.dp)
                    .then(
                        if (hasBanner) {
                            Modifier.pointerInput(Unit) {
                                detectVerticalDragGestures(
                                    onDragEnd = { onBannerFocusChange(focus) },
                                    onDragCancel = { onBannerFocusChange(focus) },
                                ) { _, dragAmount ->
                                    focus = (focus - dragAmount / size.height).coerceIn(0f, 1f)
                                }
                            }
                        } else {
                            Modifier
                        },
                    ),
        ) {
            if (hasBanner) {
                AsyncImage(
                    model = File(bannerPath),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    alignment = BiasAlignment(0f, focus * 2f - 1f),
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Box(
                    modifier =
                        Modifier.fillMaxSize().background(
                            Brush.linearGradient(
                                listOf(
                                    MaterialTheme.colorScheme.primaryContainer,
                                    MaterialTheme.colorScheme.tertiaryContainer,
                                ),
                            ),
                        ),
                )
            }
            Box(
                modifier =
                    Modifier.fillMaxSize().background(
                        Brush.verticalGradient(
                            listOf(Color.Transparent, MaterialTheme.colorScheme.surface.copy(alpha = 0.85f)),
                        ),
                    ),
            )
            IconButton(
                onClick = onEdit,
                colors =
                    IconButtonDefaults.iconButtonColors(
                        containerColor = Color.Black.copy(alpha = 0.4f),
                        contentColor = Color.White,
                    ),
                modifier =
                    Modifier
                        .align(Alignment.TopEnd)
                        .windowInsetsPadding(WindowInsets.statusBars)
                        .padding(12.dp),
            ) {
                Icon(MetrolistIcons.Outlined.Edit, contentDescription = stringResource(Res.string.profile_edit))
            }
        }
        if (mood.isNotBlank()) {
            MoodBubble(
                text = mood,
                modifier =
                    Modifier
                        .align(Alignment.BottomStart)
                        .padding(start = 20.dp + avatarSize - 14.dp, bottom = avatarSize - 6.dp),
            )
        }
        Box(
            modifier =
                Modifier
                    .align(Alignment.BottomStart)
                    .padding(start = 20.dp)
                    .size(avatarSize)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            if (avatarPath.isNotBlank() && File(avatarPath).exists()) {
                AsyncImage(
                    model = File(avatarPath),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    MetrolistIcons.Filled.Person,
                    contentDescription = null,
                    modifier = Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text = text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun StatCard(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    Column(
        modifier =
            modifier
                .iosMaterial(RoundedCornerShape(20.dp))
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(16.dp),
    ) {
        Text(text = value, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

enum class ProfilePeriod(
    val days: Int?,
) {
    WEEK(7),
    MONTH(30),
    ALL(null),
}

@Composable
private fun PeriodChips(
    selected: ProfilePeriod,
    onSelect: (ProfilePeriod) -> Unit,
) {
    val items =
        listOf(
            ProfilePeriod.WEEK to stringResource(Res.string.profile_period_week),
            ProfilePeriod.MONTH to stringResource(Res.string.profile_period_month),
            ProfilePeriod.ALL to stringResource(Res.string.profile_period_all),
        )
    Row(modifier = Modifier.fillMaxWidth().iosMaterial(CircleShape).padding(4.dp)) {
        items.forEach { (value, label) ->
            val isSelected = value == selected
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .clip(CircleShape)
                        .background(if (isSelected) Color.White.copy(alpha = 0.22f) else Color.Transparent)
                        .clickable { onSelect(value) }
                        .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(text = label, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
    }
}

@Composable
private fun EmptyHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 8.dp),
    )
}

@Composable
private fun StreakChip(
    streak: ListeningStreak,
    onClick: () -> Unit,
) {
    val tier = FlameTier.forStreak(streak.current)
    val next = FlameTier.nextAfter(streak.current)
    val shown = tier ?: FlameTier.CANDLE
    val transition = rememberInfiniteTransition(label = "flame")
    val stretch by transition.animateFloat(
        initialValue = 0.9f,
        targetValue = 1.08f,
        animationSpec = infiniteRepeatable(tween(650, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "flameStretch",
    )
    val sway by transition.animateFloat(
        initialValue = -4f,
        targetValue = 4f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "flameSway",
    )
    val active = tier != null
    Row(
        modifier =
            Modifier
                .iosMaterial(CircleShape)
                .clickable(onClick = onClick)
                .padding(start = 10.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        FlameIcon(
            top = shown.top,
            bottom = shown.bottom,
            modifier =
                Modifier
                    .size(width = 16.dp, height = 20.dp)
                    .alpha(if (active) 1f else 0.4f)
                    .graphicsLayer {
                        if (active) {
                            transformOrigin = TransformOrigin(0.5f, 1f)
                            scaleY = stretch
                            scaleX = 2f - stretch
                            rotationZ = sway
                        }
                    },
        )
        Spacer(Modifier.width(6.dp))
        Column {
            Text(
                text = if (next != null) "${streak.current}/${next.days}" else streak.current.toString(),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
            if (next != null) {
                val base = tier?.days ?: 0
                val fraction = ((streak.current - base).toFloat() / (next.days - base).coerceAtLeast(1)).coerceIn(0f, 1f)
                Spacer(Modifier.height(3.dp))
                Box(
                    modifier =
                        Modifier
                            .width(34.dp)
                            .height(3.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.18f)),
                ) {
                    Box(
                        modifier =
                            Modifier
                                .fillMaxWidth(fraction)
                                .height(3.dp)
                                .clip(CircleShape)
                                .background(next.top),
                    )
                }
            }
        }
    }
}

@Composable
private fun MoodBubble(
    text: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.Start) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier =
                Modifier
                    .widthIn(max = 200.dp)
                    .iosMaterial(RoundedCornerShape(20.dp))
                    .padding(horizontal = 14.dp, vertical = 9.dp),
        )
        // thought-bubble tail, like Instagram notes
        Box(modifier = Modifier.padding(start = 4.dp, top = 2.dp).size(10.dp).iosMaterial(CircleShape))
        Box(modifier = Modifier.padding(start = 0.dp, top = 1.dp).size(6.dp).iosMaterial(CircleShape))
    }
}

private val PodiumGold = Color(0xFFFFD54F)
private val PodiumSilver = Color(0xFFCFD8DC)
private val PodiumBronze = Color(0xFFD9915B)

@Composable
private fun TopArtistsPodium(artists: List<RankedItem>) {
    // visual order: 2nd, 1st, 3rd so the winner sits in the middle
    val order = listOf(1, 0, 2)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        order.forEach { rankIndex ->
            val artist = artists.getOrNull(rankIndex)
            if (artist == null) {
                Spacer(Modifier.weight(1f))
            } else {
                PodiumArtist(rank = rankIndex + 1, artist = artist, modifier = Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun PodiumArtist(
    rank: Int,
    artist: RankedItem,
    modifier: Modifier = Modifier,
) {
    val first = rank == 1
    val avatar = if (first) 104.dp else 80.dp
    val ring =
        when (rank) {
            1 -> PodiumGold
            2 -> PodiumSilver
            else -> PodiumBronze
        }
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        if (first) {
            Text(text = "\uD83D\uDC51", fontSize = 22.sp)
            Spacer(Modifier.height(2.dp))
        }
        Box(contentAlignment = Alignment.BottomCenter) {
            Box(
                modifier =
                    Modifier
                        .size(avatar)
                        .border(if (first) 3.dp else 2.dp, ring, CircleShape)
                        .padding(4.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceVariant),
            ) {
                if (artist.thumbnail != null) {
                    AsyncImage(model = artist.thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
            }
            Box(
                modifier =
                    Modifier
                        .offset(y = 10.dp)
                        .size(if (first) 26.dp else 22.dp)
                        .clip(CircleShape)
                        .background(ring),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = rank.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1C1C1E),
                )
            }
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = artist.title,
            style = if (first) MaterialTheme.typography.titleSmall else MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = stringResource(Res.string.profile_plays_count, artist.plays),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun TopSongRow(
    rank: Int,
    song: RankedItem,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = rank.toString(),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(22.dp),
        )
        Artwork(url = song.thumbnail, size = 48.dp)
        Column(modifier = Modifier.weight(1f)) {
            Text(text = song.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = song.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = stringResource(Res.string.profile_plays_count, song.plays),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StreakSheet(
    streak: ListeningStreak,
    achievements: AchievementStats,
    playedDays: Set<LocalDate>,
    recovery: StreakRecoveryState,
    onRecover: () -> Unit,
    onDismiss: () -> Unit,
) {
    val current = FlameTier.forStreak(streak.current)
    val next = FlameTier.nextAfter(streak.current)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF1C1C1E),
    ) {
        Column(
            modifier =
                Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val shown = current ?: FlameTier.CANDLE
                FlameIcon(
                    top = shown.top,
                    bottom = shown.bottom,
                    modifier = Modifier.size(width = 96.dp, height = 112.dp).alpha(if (current == null) 0.35f else 1f),
                )
                Spacer(Modifier.width(20.dp))
                Column {
                    if (current != null) {
                        Text(
                            text = stringResource(current.nameRes),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(text = streak.current.toString(), fontSize = 56.sp, fontWeight = FontWeight.Bold)
                    Text(
                        text = stringResource(Res.string.streak_days_in_row),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
            Spacer(Modifier.height(20.dp))
            if (recovery.available) {
                StreakRecoveryCard(recovery = recovery, onRecover = onRecover)
                Spacer(Modifier.height(20.dp))
            }
            WeekStrip(playedDays)
            Spacer(Modifier.height(20.dp))
            if (next != null) {
                val base = current?.days ?: 0
                val fraction = ((streak.current - base).toFloat() / (next.days - base).coerceAtLeast(1)).coerceIn(0f, 1f)
                Text(
                    text = stringResource(Res.string.streak_days_to_next, next.days - streak.current, stringResource(next.nameRes)),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
                    color = next.top,
                    trackColor = Color.White.copy(alpha = 0.12f),
                )
                Spacer(Modifier.height(6.dp))
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(
                        text = if (current != null) stringResource(current.nameRes) else "0",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = stringResource(next.nameRes),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = next.top,
                    )
                }
            } else {
                Text(
                    text = stringResource(Res.string.streak_top_level),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(
                modifier = Modifier.fillMaxWidth().iosMaterial(RoundedCornerShape(20.dp)).padding(vertical = 16.dp),
            ) {
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text = streak.longest.toString(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        text = stringResource(Res.string.streak_longest),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(text = streak.musicDays.toString(), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text(
                        text = stringResource(Res.string.streak_music_days),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (streak.current > 0) {
                Spacer(Modifier.height(12.dp))
                StreakShareButton(days = streak.current)
            }
            Spacer(Modifier.height(24.dp))
            AchievementsSection(achievements)
            Spacer(Modifier.height(12.dp))
            Text(
                text = stringResource(Res.string.streak_levels_title),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = stringResource(Res.string.streak_levels_subtitle),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(12.dp))
            FlameTier.entries.chunked(2).forEach { pair ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    pair.forEach { tier ->
                        FlameTierCard(
                            tier = tier,
                            streakDays = streak.current,
                            isCurrent = tier == current,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StreakRecoveryCard(
    recovery: StreakRecoveryState,
    onRecover: () -> Unit,
) {
    val listenedMinutes = (recovery.listenedTodayMs / 60_000L).toInt()
    val requiredMinutes = (STREAK_RECOVERY_MIN_LISTEN_MS / 60_000L).toInt()
    Column(
        modifier = Modifier.fillMaxWidth().iosMaterial(RoundedCornerShape(20.dp)).padding(16.dp),
    ) {
        Text(
            text = stringResource(Res.string.streak_recover_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = stringResource(Res.string.streak_recover_desc, recovery.missedDays.size),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        LinearProgressIndicator(
            progress = { (recovery.listenedTodayMs.toFloat() / STREAK_RECOVERY_MIN_LISTEN_MS).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
            trackColor = Color.White.copy(alpha = 0.12f),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = stringResource(Res.string.streak_recover_listen, listenedMinutes.coerceAtMost(requiredMinutes), requiredMinutes),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            text =
                if (recovery.remaining > 0) {
                    stringResource(Res.string.streak_recover_left, recovery.remaining, STREAK_RECOVERY_LIMIT_PER_MONTH)
                } else {
                    stringResource(Res.string.streak_recover_none)
                },
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(12.dp))
        Button(onClick = onRecover, enabled = recovery.canRecover, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(Res.string.streak_recover_button))
        }
    }
}

@Composable
private fun FlameTierCard(
    tier: FlameTier,
    streakDays: Int,
    isCurrent: Boolean,
    modifier: Modifier = Modifier,
) {
    val unlocked = streakDays >= tier.days
    val shape = RoundedCornerShape(24.dp)
    Column(
        modifier =
            modifier
                .iosMaterial(shape)
                .then(if (isCurrent) Modifier.border(2.dp, Color.White, shape) else Modifier)
                .padding(vertical = 20.dp, horizontal = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FlameIcon(
            top = tier.top,
            bottom = tier.bottom,
            modifier = Modifier.size(width = 64.dp, height = 76.dp).alpha(if (unlocked) 1f else 0.4f),
        )
        Spacer(Modifier.height(8.dp))
        Text(text = stringResource(tier.nameRes), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            text = stringResource(Res.string.streak_days_unit, tier.days),
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        when {
            isCurrent ->
                Text(
                    text = "\u2713 " + stringResource(Res.string.streak_current_flame),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                )
            !unlocked ->
                Text(
                    text = "\uD83D\uDD12 " + stringResource(Res.string.streak_days_left, tier.days - streakDays),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            else -> Spacer(Modifier.height(0.dp))
        }
    }
}

@Composable
private fun FavoriteSongCard(
    hasSong: Boolean,
    title: String,
    artists: String,
    thumbnail: String,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier.fillMaxWidth().iosMaterial(RoundedCornerShape(20.dp)).clickable(onClick = onClick),
    ) {
        Row(
            modifier = Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Artwork(url = thumbnail.takeIf { hasSong && it.isNotBlank() }, size = 64.dp)
            Column(modifier = Modifier.weight(1f)) {
                if (hasSong) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = artists,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    Text(
                        text = stringResource(Res.string.profile_favorite_song_empty),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
            if (hasSong) {
                Icon(MetrolistIcons.Outlined.PlayArrow, contentDescription = null)
            }
        }
    }
}

@Composable
private fun Artwork(
    url: String?,
    size: Dp,
) {
    Box(
        modifier = Modifier.size(size).clip(RoundedCornerShape(10.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
        contentAlignment = Alignment.Center,
    ) {
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Icon(MetrolistIcons.Outlined.MusicNote, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun RecentSongCard(
    entry: HistoryEntry,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier.width(124.dp).clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick),
    ) {
        Box(modifier = Modifier.size(124.dp).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
            if (entry.thumbnailUrl != null) {
                AsyncImage(
                    model = entry.thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                Icon(
                    MetrolistIcons.Outlined.MusicNote,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            text = entry.title,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = entry.artists,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun TopSongsList(songs: List<RankedItem>) {
    val first = songs.first()
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().iosMaterial(RoundedCornerShape(24.dp)).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Artwork(url = first.thumbnail, size = 88.dp)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = "#1",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF1C1C1E),
                    modifier = Modifier.clip(CircleShape).background(PodiumGold).padding(horizontal = 10.dp, vertical = 2.dp),
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = first.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = first.subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(Res.string.profile_plays_count, first.plays),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (songs.size > 1) {
            Column(
                modifier = Modifier.fillMaxWidth().iosMaterial(RoundedCornerShape(20.dp)).padding(horizontal = 14.dp, vertical = 6.dp),
            ) {
                songs.drop(1).forEachIndexed { index, song -> TopSongRow(rank = index + 2, song = song) }
            }
        }
    }
}

@Composable
private fun WeekStrip(playedDays: Set<LocalDate>) {
    val today = LocalDate.now()
    val firstDay = WeekFields.of(Locale.getDefault()).firstDayOfWeek
    val start = today.with(TemporalAdjusters.previousOrSame(firstDay))
    Row(
        modifier = Modifier.fillMaxWidth().iosMaterial(RoundedCornerShape(20.dp)).padding(vertical = 14.dp, horizontal = 8.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
    ) {
        for (i in 0..6) {
            val day = start.plusDays(i.toLong())
            val played = day in playedDays
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = day.dayOfWeek.getDisplayName(JavaTextStyle.NARROW, Locale.getDefault()),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(6.dp))
                Box(
                    modifier =
                        Modifier
                            .size(32.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = if (played) 0.16f else 0.07f))
                            .then(if (day == today) Modifier.border(1.5.dp, Color.White.copy(alpha = 0.8f), CircleShape) else Modifier),
                    contentAlignment = Alignment.Center,
                ) {
                    if (played) {
                        FlameIcon(
                            top = Color(0xFFFFC107),
                            bottom = Color(0xFFFF8F00),
                            modifier = Modifier.size(width = 14.dp, height = 18.dp),
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditProfileDialog(
    onDismiss: () -> Unit,
    onPickBanner: () -> Unit,
    onPickAvatar: () -> Unit,
    onPickFavorite: () -> Unit,
) {
    var name by remember { mutableStateOf(Settings.shared.profileName) }
    var bio by remember { mutableStateOf(Settings.shared.profileBio) }
    var mood by remember { mutableStateOf(Settings.shared.profileMood) }
    var playOnOpen by remember { mutableStateOf(Settings.shared.profilePlayFavoriteOnOpen) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xFF1C1C1E),
    ) {
        Column(
            modifier =
                Modifier
                    .imePadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(Res.string.profile_edit),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = { Text(stringResource(Res.string.profile_display_name)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words),
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = bio,
                onValueChange = { bio = it.take(160) },
                label = { Text(stringResource(Res.string.profile_bio)) },
                minLines = 2,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = mood,
                onValueChange = { mood = it.take(50) },
                label = { Text(stringResource(Res.string.profile_mood)) },
                placeholder = { Text(stringResource(Res.string.profile_mood_placeholder)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(onClick = onPickAvatar, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.profile_change_photo))
            }
            OutlinedButton(onClick = onPickBanner, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.profile_change_banner))
            }
            Text(
                text = stringResource(Res.string.profile_banner_drag_hint),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = onPickFavorite, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.profile_pick_favorite))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = stringResource(Res.string.profile_play_favorite_on_open),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                Switch(checked = playOnOpen, onCheckedChange = { playOnOpen = it })
            }
            if (Settings.shared.profileBannerPath.isNotBlank() || Settings.shared.profileAvatarPath.isNotBlank()) {
                TextButton(
                    onClick = {
                        deleteProfileFile(Settings.shared.profileBannerPath)
                        deleteProfileFile(Settings.shared.profileAvatarPath)
                        Settings.shared.profileBannerPath = ""
                        Settings.shared.profileAvatarPath = ""
                    },
                ) {
                    Text(stringResource(Res.string.remove))
                }
            }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                    Text(stringResource(Res.string.cancel))
                }
                Button(
                    onClick = {
                        Settings.shared.profileName = name.trim()
                        Settings.shared.profileBio = bio.trim()
                        Settings.shared.profileMood = mood.trim()
                        Settings.shared.profilePlayFavoriteOnOpen = playOnOpen
                        onDismiss()
                    },
                    modifier = Modifier.weight(1f),
                ) {
                    Text(stringResource(Res.string.save))
                }
            }
        }
    }
}

private data class PickerSong(
    val id: String,
    val title: String,
    val artists: String,
    val thumbnail: String?,
)

@Composable
private fun FavoritePickerDialog(
    recent: List<HistoryEntry>,
    onDismiss: () -> Unit,
    onPick: (PickerSong) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<PickerSong>?>(null) }
    var searchJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()
    val recentSongs = remember(recent) { recent.map { PickerSong(it.songId, it.title, it.artists, it.thumbnailUrl) } }
    val shown = results ?: recentSongs

    fun runSearch() {
        val submitted = query.trim()
        if (submitted.isEmpty()) return
        searchJob?.cancel()
        searchJob =
            scope.launch {
                searching = true
                failed = false
                try {
                    results =
                        GlobalYouTubeRepository.instance
                            .searchFiltered(submitted, SearchFilter.SONG, recordSearchHistory = false)
                            .items
                            .filterIsInstance<SongItem>()
                            .map { PickerSong(it.id, it.title, it.artists.joinToString(", ") { artist -> artist.name }, it.thumbnail) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failed = true
                } finally {
                    searching = false
                }
            }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.profile_pick_favorite)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = {
                        query = it
                        if (it.isBlank()) {
                            searchJob?.cancel()
                            searching = false
                            results = null
                        }
                    },
                    label = { Text(stringResource(Res.string.search_songs)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { runSearch() }),
                    modifier = Modifier.fillMaxWidth(),
                )
                if (searching) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                if (failed) {
                    Text(
                        text = stringResource(Res.string.error_unknown),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                if (shown.isEmpty()) {
                    Text(stringResource(Res.string.profile_recently_played_empty))
                } else {
                    LazyColumn(modifier = Modifier.height(340.dp)) {
                        items(shown) { song ->
                            Row(
                                modifier = Modifier.fillMaxWidth().clickable { onPick(song) }.padding(vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Artwork(url = song.thumbnail, size = 44.dp)
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(song.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(
                                        song.artists,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(Res.string.cancel)) } },
    )
}

private fun HistoryEntry.toSongItem(): SongItem =
    SongItem(
        id = songId,
        title = title,
        artists = artists.split(", ").filter(String::isNotBlank).map { ArtistTiny(null, it) },
        album = album?.let { AlbumTiny(null, it) },
        thumbnail = thumbnailUrl,
    )

private fun favoriteSongItem(): SongItem =
    SongItem(
        id = Settings.shared.profileFavoriteSongId,
        title = Settings.shared.profileFavoriteSongTitle,
        artists =
            Settings.shared.profileFavoriteSongArtists
                .split(", ")
                .filter(String::isNotBlank)
                .map { ArtistTiny(null, it) },
        album = null,
        thumbnail = Settings.shared.profileFavoriteSongThumbnail.ifBlank { null },
    )

private data class ListeningStats(
    val plays: Int,
    val totalMinutes: Long,
    val topArtist: String,
)

private fun computeStats(history: List<HistoryEntry>): ListeningStats {
    val totalMs = history.sumOf { it.playTimeMs ?: 0L }
    val topArtist =
        history
            .mapNotNull { entry -> entry.artists.split(", ").firstOrNull { it.isNotBlank() } }
            .groupingBy { it }
            .eachCount()
            .maxByOrNull { it.value }
            ?.key
            .orEmpty()
    return ListeningStats(history.size, totalMs / 60_000L, topArtist)
}

private suspend fun saveProfileImage(
    context: Context,
    uri: Uri,
    prefix: String,
    previousPath: String,
): String? =
    withContext(Dispatchers.IO) {
        val dir = File(context.filesDir, "profile").apply { mkdirs() }
        val target = File(dir, "${prefix}_${System.currentTimeMillis()}")
        val copied =
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                    true
                } ?: false
            }.getOrDefault(false)
        if (!copied) {
            target.delete()
            return@withContext null
        }
        deleteProfileFile(previousPath)
        target.absolutePath
    }

private fun deleteProfileFile(path: String) {
    if (path.isNotBlank()) runCatching { File(path).delete() }
}
