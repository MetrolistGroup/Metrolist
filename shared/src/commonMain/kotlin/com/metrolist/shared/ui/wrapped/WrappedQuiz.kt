@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.wrapped

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.api.lyrics.lyricsTimingKind
import com.metrolist.shared.db.HistoryStatGroup
import com.metrolist.shared.db.HistoryStatisticsSnapshot
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.youtube.extraction.models.toContentHints
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.wrapped_quiz_answer_correct
import com.metrolist.shared.generated.resources.wrapped_quiz_answer_wrong
import com.metrolist.shared.generated.resources.wrapped_quiz_breakdown_audio
import com.metrolist.shared.generated.resources.wrapped_quiz_breakdown_bonus
import com.metrolist.shared.generated.resources.wrapped_quiz_breakdown_duel
import com.metrolist.shared.generated.resources.wrapped_quiz_breakdown_lyrics
import com.metrolist.shared.generated.resources.wrapped_quiz_duel_prompt
import com.metrolist.shared.generated.resources.wrapped_quiz_eyebrow
import com.metrolist.shared.generated.resources.wrapped_quiz_exit
import com.metrolist.shared.generated.resources.wrapped_quiz_insufficient_body
import com.metrolist.shared.generated.resources.wrapped_quiz_insufficient_title
import com.metrolist.shared.generated.resources.wrapped_quiz_loading
import com.metrolist.shared.generated.resources.wrapped_quiz_loading_detail
import com.metrolist.shared.generated.resources.wrapped_quiz_loading_lyrics
import com.metrolist.shared.generated.resources.wrapped_quiz_loading_snippet
import com.metrolist.shared.generated.resources.wrapped_quiz_lyrics_hidden
import com.metrolist.shared.generated.resources.wrapped_quiz_next
import com.metrolist.shared.generated.resources.wrapped_quiz_play_again
import com.metrolist.shared.generated.resources.wrapped_quiz_play_snippet
import com.metrolist.shared.generated.resources.wrapped_quiz_played_snippet
import com.metrolist.shared.generated.resources.wrapped_quiz_playing_snippet
import com.metrolist.shared.generated.resources.wrapped_quiz_pts
import com.metrolist.shared.generated.resources.wrapped_quiz_question_progress
import com.metrolist.shared.generated.resources.wrapped_quiz_relisten_snippet
import com.metrolist.shared.generated.resources.wrapped_quiz_results_good
import com.metrolist.shared.generated.resources.wrapped_quiz_results_great
import com.metrolist.shared.generated.resources.wrapped_quiz_results_low
import com.metrolist.shared.generated.resources.wrapped_quiz_results_perfect
import com.metrolist.shared.generated.resources.wrapped_quiz_results_title
import com.metrolist.shared.generated.resources.wrapped_quiz_reveal_lyrics
import com.metrolist.shared.generated.resources.wrapped_quiz_round_1_subtitle
import com.metrolist.shared.generated.resources.wrapped_quiz_round_1_title
import com.metrolist.shared.generated.resources.wrapped_quiz_round_2_subtitle
import com.metrolist.shared.generated.resources.wrapped_quiz_round_2_title
import com.metrolist.shared.generated.resources.wrapped_quiz_round_3_intro_body
import com.metrolist.shared.generated.resources.wrapped_quiz_round_3_intro_title
import com.metrolist.shared.generated.resources.wrapped_quiz_rule_audio
import com.metrolist.shared.generated.resources.wrapped_quiz_rule_duel
import com.metrolist.shared.generated.resources.wrapped_quiz_rule_lyrics
import com.metrolist.shared.generated.resources.wrapped_quiz_score_label
import com.metrolist.shared.generated.resources.wrapped_quiz_skip_to_options
import com.metrolist.shared.generated.resources.wrapped_quiz_snippet_failed
import com.metrolist.shared.generated.resources.wrapped_quiz_start
import com.metrolist.shared.generated.resources.wrapped_quiz_start_round
import com.metrolist.shared.generated.resources.wrapped_quiz_subtitle
import com.metrolist.shared.generated.resources.wrapped_quiz_times_up
import com.metrolist.shared.generated.resources.wrapped_quiz_title
import com.metrolist.shared.model.LyricsTimingKind
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.repository.LyricsRepository
import com.metrolist.shared.ui.components.images.AsyncImage
import com.metrolist.shared.ui.haptics.HapticEvent
import com.metrolist.shared.ui.haptics.rememberMetrolistHaptics
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.ui.screens.statisticsPlayCountDuration
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToLong
import kotlin.time.TimeSource

private const val QUIZ_QUESTIONS_PER_ROUND = 3
private const val QUIZ_SNIPPET_MS = 3_000L
private const val QUIZ_LYRICS_VISIBLE_MS = 3_000L
private const val QUIZ_DUEL_LIMIT_MS = 5_000L
private const val QUIZ_DUEL_FEEDBACK_MS = 1_300L
private const val QUIZ_AUDIO_CANDIDATE_TIMEOUT_MS = 8_000L
private const val QUIZ_LYRICS_CANDIDATE_TIMEOUT_MS = 5_000L
private const val QUIZ_LYRICS_NETWORK_BUDGET = 20

private enum class QuizStage {
    IDLE,
    LOADING,
    LOADING_LYRICS,
    INSUFFICIENT_STATS,
    ROUND_1_AUDIO,
    ROUND_2_LYRICS,
    ROUND_3_INTRO,
    ROUND_3_DUEL,
    RESULTS,
}

private data class RankedWrappedSong(
    val song: SongItem,
    val stat: HistoryStatGroup,
)

private data class QuizAudioQuestion(
    val song: SongItem,
    val streamUrl: String,
    val streamHeaders: Map<String, String>,
    val contentLengthBytes: Long?,
    val requireBoundedRange: Boolean,
    val useRangeChunks: Boolean,
    val rangeChunkSizeBytes: Long,
    val startPositionMs: Long,
    val options: List<SongItem>,
)

private data class QuizLyricsQuestion(
    val song: SongItem,
    val lines: List<String>,
    val options: List<SongItem>,
)

private data class QuizDuelSide(
    val id: String,
    val title: String,
    val subtitle: String,
    val thumbnailUrl: String?,
    val playCount: Int,
    val playTimeMs: Long,
)

private data class QuizDuelQuestion(
    val sideA: QuizDuelSide,
    val sideB: QuizDuelSide,
) {
    val winnerId: String
        get() = if (sideA.playTimeMs > sideB.playTimeMs) sideA.id else sideB.id
}

@Composable
internal fun WrappedQuizChapter(
    snapshot: HistoryStatisticsSnapshot,
    playbackController: PlaybackController,
    lyricsRepository: LyricsRepository?,
    soundtrack: WrappedSoundtrack,
    palette: WrappedPalette,
    visible: Boolean,
    motionEnabled: Boolean,
    onQuizActiveChanged: (Boolean) -> Unit,
    onExitWrapped: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    var stage by remember { mutableStateOf(QuizStage.IDLE) }

    var quizLibrary by remember { mutableStateOf<WrappedAudioLibrary?>(null) }
    var audioQuestions by remember { mutableStateOf<List<QuizAudioQuestion>>(emptyList()) }
    var lyricsQuestions by remember { mutableStateOf<List<QuizLyricsQuestion>>(emptyList()) }
    var duelQuestions by remember { mutableStateOf<List<QuizDuelQuestion>>(emptyList()) }
    var lyricsDeferred by remember { mutableStateOf<Deferred<List<QuizLyricsQuestion>>?>(null) }
    var startJob by remember { mutableStateOf<Job?>(null) }
    var lyricsWaitJob by remember { mutableStateOf<Job?>(null) }

    var round1Index by remember { mutableIntStateOf(0) }
    var round1Score by remember { mutableIntStateOf(0) }
    var round1Total by remember { mutableIntStateOf(0) }
    var round1SelectedId by remember { mutableStateOf<String?>(null) }
    var snippetPlaysRemaining by remember { mutableIntStateOf(2) }
    var snippetBuffering by remember { mutableStateOf(false) }
    var snippetPlaying by remember { mutableStateOf(false) }
    var snippetFailed by remember { mutableStateOf(false) }
    var snippetSkipped by remember { mutableStateOf(false) }
    val snippetProgress = remember { Animatable(0f) }
    var activeSnippetJob by remember { mutableStateOf<Job?>(null) }
    var activeSnippetPlayer by remember { mutableStateOf<WrappedAudioPlayer?>(null) }

    var round2Index by remember { mutableIntStateOf(0) }
    var round2Score by remember { mutableIntStateOf(0) }
    var round2Total by remember { mutableIntStateOf(0) }
    var round2SelectedId by remember { mutableStateOf<String?>(null) }
    var lyricsRevealed by remember { mutableStateOf(false) }
    var lyricsVisible by remember { mutableStateOf(false) }
    val lyricsCountdown = remember { Animatable(1f) }

    var round3Index by remember { mutableIntStateOf(0) }
    var round3Score by remember { mutableIntStateOf(0) }
    var round3Total by remember { mutableIntStateOf(0) }
    var round3SelectedId by remember { mutableStateOf<String?>(null) }
    var round3TimedOut by remember { mutableStateOf(false) }
    val duelCountdown = remember { Animatable(1f) }

    fun stopSnippetPlayer() {
        activeSnippetJob?.cancel()
        activeSnippetJob = null
        runCatching { activeSnippetPlayer?.close() }
        activeSnippetPlayer = null
        runCatching { quizLibrary?.releaseFocus() }
        snippetBuffering = false
        snippetPlaying = false
    }

    fun releaseQuizResources() {
        lyricsWaitJob?.cancel()
        lyricsWaitJob = null
        startJob?.cancel()
        startJob = null
        lyricsDeferred?.cancel()
        lyricsDeferred = null
        stopSnippetPlayer()
        runCatching { quizLibrary?.close() }
        quizLibrary = null
        audioQuestions = emptyList()
        lyricsQuestions = emptyList()
        duelQuestions = emptyList()
    }

    fun resetStateForNewQuiz() {
        releaseQuizResources()
        round1Index = 0
        round1Score = 0
        round1Total = 0
        round1SelectedId = null
        snippetPlaysRemaining = 2
        snippetBuffering = false
        snippetPlaying = false
        snippetFailed = false
        snippetSkipped = false
        round2Index = 0
        round2Score = 0
        round2Total = 0
        round2SelectedId = null
        lyricsRevealed = false
        lyricsVisible = false
        round3Index = 0
        round3Score = 0
        round3Total = 0
        round3SelectedId = null
        round3TimedOut = false
    }

    fun proceedToRound2OrLater(loadedLyrics: List<QuizLyricsQuestion>) {
        lyricsQuestions = loadedLyrics
        round2Total = loadedLyrics.size
        stage =
            when {
                loadedLyrics.isNotEmpty() -> QuizStage.ROUND_2_LYRICS
                duelQuestions.isNotEmpty() -> QuizStage.ROUND_3_INTRO
                audioQuestions.isNotEmpty() -> QuizStage.RESULTS
                else -> {
                    soundtrack.restoreAfterQuiz()
                    QuizStage.INSUFFICIENT_STATS
                }
            }
    }

    fun startQuiz() {
        if (stage == QuizStage.LOADING || stage == QuizStage.LOADING_LYRICS) return
        if (!soundtrack.canStartQuiz) return
        resetStateForNewQuiz()
        stage = QuizStage.LOADING

        startJob =
            scope.launch {
                if (!soundtrack.suspendForQuiz()) {
                    stage = QuizStage.IDLE
                    return@launch
                }
                val playableSongs = extractPlayableSongs(snapshot)
                duelQuestions = prepareDuelRound(snapshot, playableSongs)
                round3Total = duelQuestions.size

                val library =
                    runCatching {
                        createWrappedAudioLibrary(transientFocus = true) {
                            if (snippetBuffering || snippetPlaying) snippetFailed = true
                            stopSnippetPlayer()
                        }
                    }.getOrNull()
                quizLibrary = library

                // Pipeline Round 2 lyrics in the background while Round 1 loads & plays.
                val bgLyrics =
                    async(Dispatchers.Default) {
                        if (playableSongs.size >= 3) {
                            prepareLyricsRound(playableSongs, lyricsRepository)
                        } else {
                            emptyList()
                        }
                    }
                lyricsDeferred = bgLyrics

                val loadedAudio =
                    if (library != null && playableSongs.size >= 3) {
                        prepareAudioRound(playableSongs)
                    } else {
                        emptyList()
                    }
                audioQuestions = loadedAudio
                round1Total = loadedAudio.size

                if (loadedAudio.isNotEmpty()) {
                    stage = QuizStage.ROUND_1_AUDIO
                } else {
                    runCatching { quizLibrary?.close() }
                    quizLibrary = null
                    val loadedLyrics = bgLyrics.await()
                    proceedToRound2OrLater(loadedLyrics)
                }
            }
    }

    LaunchedEffect(stage) {
        onQuizActiveChanged(stage != QuizStage.IDLE && stage != QuizStage.INSUFFICIENT_STATS)
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        releaseQuizResources()
        soundtrack.restoreAfterQuiz()
        if (stage != QuizStage.IDLE && stage != QuizStage.RESULTS && stage != QuizStage.INSUFFICIENT_STATS) {
            stage = QuizStage.IDLE
        }
        onQuizActiveChanged(false)
    }

    DisposableEffect(Unit) {
        onDispose {
            releaseQuizResources()
            soundtrack.restoreAfterQuiz()
            onQuizActiveChanged(false)
        }
    }

    // Real-time 3-second lyric reveal timer (independent of system animator scale)
    LaunchedEffect(stage, round2Index, lyricsRevealed) {
        if (stage == QuizStage.ROUND_2_LYRICS && lyricsRevealed) {
            lyricsVisible = true
            runRealTimeCountdown(QUIZ_LYRICS_VISIBLE_MS, countDown = true, lyricsCountdown)
            lyricsVisible = false
        }
    }

    // Real-time 5-second continuous duel timer + auto-advance
    LaunchedEffect(stage, round3Index, round3SelectedId, round3TimedOut) {
        if (stage != QuizStage.ROUND_3_DUEL) return@LaunchedEffect
        val answered = round3SelectedId != null || round3TimedOut
        if (!answered) {
            runRealTimeCountdown(QUIZ_DUEL_LIMIT_MS, countDown = false, duelCountdown)
            round3TimedOut = true
        } else {
            delay(QUIZ_DUEL_FEEDBACK_MS)
            val totalDuels = duelQuestions.size
            if (round3Index + 1 < totalDuels) {
                round3Index++
                round3SelectedId = null
                round3TimedOut = false
            } else {
                stage = QuizStage.RESULTS
            }
        }
    }

    val stageSpatial = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    val stageEffects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(20.dp),
        horizontalAlignment = Alignment.Start,
    ) {
        AnimatedContent(
            targetState = stage,
            transitionSpec = {
                (slideInHorizontally(stageSpatial) { it / 4 } + fadeIn(stageEffects) + scaleIn(initialScale = 0.96f)) togetherWith
                    (slideOutHorizontally(stageSpatial) { -it / 4 } + fadeOut(stageEffects) + scaleOut(targetScale = 0.96f))
            },
            label = "wrapped_quiz_stage",
        ) { currentStage ->
            when (currentStage) {
                QuizStage.IDLE -> {
                    QuizIdleContent(
                        palette = palette,
                        visible = visible,
                        motionEnabled = motionEnabled,
                        startEnabled = soundtrack.canStartQuiz,
                        onStart = ::startQuiz,
                        onExit = onExitWrapped,
                    )
                }

                QuizStage.LOADING -> {
                    QuizLoadingContent(
                        title = stringResource(Res.string.wrapped_quiz_loading),
                        detail = stringResource(Res.string.wrapped_quiz_loading_detail),
                        palette = palette,
                    )
                }

                QuizStage.LOADING_LYRICS -> {
                    QuizLoadingContent(
                        title = stringResource(Res.string.wrapped_quiz_loading_lyrics),
                        detail = null,
                        palette = palette,
                    )
                }

                QuizStage.INSUFFICIENT_STATS -> {
                    QuizInsufficientContent(palette = palette, onExit = onExitWrapped)
                }

                QuizStage.ROUND_1_AUDIO -> {
                    AnimatedContent(
                        targetState = round1Index,
                        transitionSpec = {
                            (slideInHorizontally(stageSpatial) { it / 3 } + fadeIn(stageEffects)) togetherWith
                                (slideOutHorizontally(stageSpatial) { -it / 3 } + fadeOut(stageEffects))
                        },
                        label = "wrapped_quiz_r1_question",
                    ) { qIndex ->
                        val question = audioQuestions.getOrNull(qIndex) ?: return@AnimatedContent
                        QuizRound1Content(
                            question = question,
                            index = qIndex,
                            total = audioQuestions.size,
                            selectedId = round1SelectedId,
                            playsRemaining = snippetPlaysRemaining,
                            snippetBuffering = snippetBuffering,
                            snippetPlaying = snippetPlaying,
                            snippetFailed = snippetFailed,
                            snippetSkipped = snippetSkipped,
                            snippetProgress = snippetProgress.value,
                            palette = palette,
                            onPlaySnippet = {
                                if (qIndex != round1Index || snippetPlaysRemaining <= 0 || snippetBuffering || snippetPlaying) {
                                    return@QuizRound1Content
                                }
                                snippetPlaysRemaining--
                                snippetFailed = false
                                stopSnippetPlayer()
                                snippetBuffering = true
                                activeSnippetJob =
                                    scope.launch {
                                        var player: WrappedAudioPlayer? = null
                                        try {
                                            val volume = playbackController.playbackVolume?.value ?: 1f
                                            player =
                                                createWrappedAudioPlayer(
                                                    onEnded = {},
                                                    onFailure = {
                                                        snippetFailed = true
                                                        stopSnippetPlayer()
                                                    },
                                                    onInterrupted = {
                                                        if (snippetBuffering || snippetPlaying) snippetFailed = true
                                                        stopSnippetPlayer()
                                                    },
                                                    volume = volume,
                                                )
                                            activeSnippetPlayer = player
                                            player.prepareStream(
                                                url = question.streamUrl,
                                                headers = question.streamHeaders,
                                                startPositionMs = question.startPositionMs,
                                                contentLengthBytes = question.contentLengthBytes,
                                                requireBoundedRange = question.requireBoundedRange,
                                                useRangeChunks = question.useRangeChunks,
                                                rangeChunkSizeBytes = question.rangeChunkSizeBytes,
                                            )
                                            quizLibrary?.activate()
                                            player.playAndAwaitStart()
                                            snippetBuffering = false
                                            snippetPlaying = true
                                            val completed =
                                                runSnippetPlaybackWindow(
                                                    durationMs = QUIZ_SNIPPET_MS,
                                                    maxWallClockMs = 8_000L,
                                                    startPositionMs = question.startPositionMs,
                                                    player = player,
                                                    progress = snippetProgress,
                                                )
                                            if (!completed) {
                                                snippetFailed = true
                                            }
                                        } catch (e: CancellationException) {
                                            throw e
                                        } catch (_: Throwable) {
                                            snippetFailed = true
                                        } finally {
                                            runCatching { player?.close() }
                                            if (activeSnippetPlayer === player) activeSnippetPlayer = null
                                            runCatching { quizLibrary?.releaseFocus() }
                                            snippetBuffering = false
                                            snippetPlaying = false
                                        }
                                    }
                            },
                            onSkipToOptions = {
                                if (qIndex == round1Index) snippetSkipped = true
                            },
                            onSelectOption = { picked ->
                                if (qIndex != round1Index || round1SelectedId != null) return@QuizRound1Content
                                stopSnippetPlayer()
                                round1SelectedId = picked.id
                                if (picked.id == question.song.id) round1Score++
                            },
                            onNext = {
                                if (qIndex != round1Index || round1SelectedId == null) return@QuizRound1Content
                                stopSnippetPlayer()
                                if (round1Index + 1 < audioQuestions.size) {
                                    round1Index++
                                    round1SelectedId = null
                                    snippetPlaysRemaining = 2
                                    snippetFailed = false
                                    snippetSkipped = false
                                } else {
                                    runCatching { quizLibrary?.close() }
                                    quizLibrary = null
                                    val bgLyrics = lyricsDeferred
                                    if (bgLyrics == null) {
                                        proceedToRound2OrLater(emptyList())
                                    } else if (bgLyrics.isCompleted) {
                                        proceedToRound2OrLater(runCatching { bgLyrics.getCompleted() }.getOrDefault(emptyList()))
                                    } else {
                                        stage = QuizStage.LOADING_LYRICS
                                        lyricsWaitJob?.cancel()
                                        lyricsWaitJob =
                                            scope.launch {
                                                val loaded =
                                                    try {
                                                        bgLyrics.await()
                                                    } catch (e: CancellationException) {
                                                        throw e
                                                    } catch (_: Throwable) {
                                                        emptyList()
                                                    }
                                                proceedToRound2OrLater(loaded)
                                            }
                                    }
                                }
                            },
                        )
                    }
                }

                QuizStage.ROUND_2_LYRICS -> {
                    AnimatedContent(
                        targetState = round2Index,
                        transitionSpec = {
                            (slideInHorizontally(stageSpatial) { it / 3 } + fadeIn(stageEffects)) togetherWith
                                (slideOutHorizontally(stageSpatial) { -it / 3 } + fadeOut(stageEffects))
                        },
                        label = "wrapped_quiz_r2_question",
                    ) { qIndex ->
                        val question = lyricsQuestions.getOrNull(qIndex) ?: return@AnimatedContent
                        QuizRound2Content(
                            question = question,
                            index = qIndex,
                            total = lyricsQuestions.size,
                            selectedId = round2SelectedId,
                            lyricsRevealed = lyricsRevealed,
                            lyricsVisible = lyricsVisible,
                            countdown = lyricsCountdown.value,
                            palette = palette,
                            onRevealLyrics = {
                                if (qIndex == round2Index && !lyricsRevealed) lyricsRevealed = true
                            },
                            onSelectOption = { picked ->
                                if (qIndex != round2Index || round2SelectedId != null) return@QuizRound2Content
                                lyricsVisible = false
                                round2SelectedId = picked.id
                                if (picked.id == question.song.id) round2Score++
                            },
                            onNext = {
                                if (qIndex != round2Index || round2SelectedId == null) return@QuizRound2Content
                                if (round2Index + 1 < lyricsQuestions.size) {
                                    round2Index++
                                    round2SelectedId = null
                                    lyricsRevealed = false
                                    lyricsVisible = false
                                } else {
                                    stage =
                                        if (duelQuestions.isNotEmpty()) {
                                            QuizStage.ROUND_3_INTRO
                                        } else {
                                            QuizStage.RESULTS
                                        }
                                }
                            },
                        )
                    }
                }

                QuizStage.ROUND_3_INTRO -> {
                    QuizRound3IntroContent(
                        palette = palette,
                        onStartRound = {
                            round3Index = 0
                            round3SelectedId = null
                            round3TimedOut = false
                            stage = QuizStage.ROUND_3_DUEL
                        },
                    )
                }

                QuizStage.ROUND_3_DUEL -> {
                    AnimatedContent(
                        targetState = round3Index,
                        transitionSpec = {
                            (slideInHorizontally(stageSpatial) { it / 3 } + fadeIn(stageEffects)) togetherWith
                                (slideOutHorizontally(stageSpatial) { -it / 3 } + fadeOut(stageEffects))
                        },
                        label = "wrapped_quiz_r3_duel",
                    ) { qIndex ->
                        val duel = duelQuestions.getOrNull(qIndex) ?: return@AnimatedContent
                        QuizRound3DuelContent(
                            duel = duel,
                            index = qIndex,
                            total = duelQuestions.size,
                            selectedId = round3SelectedId,
                            timedOut = round3TimedOut,
                            countdown = duelCountdown.value,
                            palette = palette,
                            onPickSong = { pickedId ->
                                if (qIndex != round3Index || round3SelectedId != null || round3TimedOut) return@QuizRound3DuelContent
                                round3SelectedId = pickedId
                                if (pickedId == duel.winnerId) round3Score++
                            },
                        )
                    }
                }

                QuizStage.RESULTS -> {
                    QuizResultsContent(
                        round1Score = round1Score,
                        round1Total = round1Total,
                        round2Score = round2Score,
                        round2Total = round2Total,
                        round3Score = round3Score,
                        round3Total = round3Total,
                        palette = palette,
                        onPlayAgain = ::startQuiz,
                        onExit = onExitWrapped,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuizIdleContent(
    palette: WrappedPalette,
    visible: Boolean,
    motionEnabled: Boolean,
    startEnabled: Boolean,
    onStart: () -> Unit,
    onExit: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
        Text(
            stringResource(Res.string.wrapped_quiz_eyebrow),
            style = wrappedLabelStyle(),
            color = palette.sticker,
        )
        WrappedHeadline(
            text = stringResource(Res.string.wrapped_quiz_title),
            palette = palette,
            maxFontSize = 44.sp,
            minFontSize = 28.sp,
            maxLines = 3,
            visible = visible,
            motionEnabled = motionEnabled,
        )
        Text(
            stringResource(Res.string.wrapped_quiz_subtitle),
            style = MaterialTheme.typography.bodyLarge,
            color = palette.ink.copy(alpha = 0.78f),
        )
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            QuizRuleRow(MetrolistIcons.Outlined.MusicNote, stringResource(Res.string.wrapped_quiz_rule_audio), palette)
            QuizRuleRow(MetrolistIcons.Outlined.Lyrics, stringResource(Res.string.wrapped_quiz_rule_lyrics), palette)
            QuizRuleRow(MetrolistIcons.Outlined.PlayArrow, stringResource(Res.string.wrapped_quiz_rule_duel), palette)
        }
        Spacer(Modifier.height(4.dp))
        Button(
            onClick = onStart,
            enabled = startEnabled,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.background),
        ) {
            Text(stringResource(Res.string.wrapped_quiz_start), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        OutlinedButton(
            onClick = onExit,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = CircleShape,
            border = BorderStroke(1.dp, palette.ink.copy(alpha = 0.3f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.ink),
        ) {
            Text(stringResource(Res.string.wrapped_quiz_exit), fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun QuizRuleRow(
    icon: ImageVector,
    label: String,
    palette: WrappedPalette,
) {
    Surface(
        color = palette.ink.copy(alpha = 0.08f),
        contentColor = palette.ink,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(icon, null, modifier = Modifier.size(20.dp), tint = palette.sticker)
            Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun QuizLoadingContent(
    title: String,
    detail: String?,
    palette: WrappedPalette,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        LoadingIndicator(color = palette.sticker, modifier = Modifier.size(48.dp))
        Text(
            title,
            style = wrappedTitleStyle().copy(fontSize = 24.sp),
            color = palette.ink,
            textAlign = TextAlign.Center,
        )
        if (detail != null) {
            Text(
                detail,
                style = MaterialTheme.typography.bodyMedium,
                color = palette.ink.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun QuizInsufficientContent(
    palette: WrappedPalette,
    onExit: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            stringResource(Res.string.wrapped_quiz_eyebrow),
            style = wrappedLabelStyle(),
            color = palette.sticker,
        )
        Text(
            stringResource(Res.string.wrapped_quiz_insufficient_title),
            style = wrappedTitleStyle().copy(fontSize = 30.sp, lineHeight = 34.sp),
            color = palette.ink,
        )
        Text(
            stringResource(Res.string.wrapped_quiz_insufficient_body),
            style = MaterialTheme.typography.bodyLarge,
            color = palette.ink.copy(alpha = 0.78f),
        )
        Spacer(Modifier.height(8.dp))
        OutlinedButton(
            onClick = onExit,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = CircleShape,
            border = BorderStroke(1.dp, palette.ink.copy(alpha = 0.3f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.ink),
        ) {
            Text(stringResource(Res.string.wrapped_quiz_exit), fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun QuizRound1Content(
    question: QuizAudioQuestion,
    index: Int,
    total: Int,
    selectedId: String?,
    playsRemaining: Int,
    snippetBuffering: Boolean,
    snippetPlaying: Boolean,
    snippetFailed: Boolean,
    snippetSkipped: Boolean,
    snippetProgress: Float,
    palette: WrappedPalette,
    onPlaySnippet: () -> Unit,
    onSkipToOptions: () -> Unit,
    onSelectOption: (SongItem) -> Unit,
    onNext: () -> Unit,
) {
    val hasListenedOnce = playsRemaining < 2 && !snippetBuffering && !snippetPlaying && !snippetFailed
    val canPlay = playsRemaining > 0 && !snippetBuffering && !snippetPlaying && selectedId == null
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            stringResource(Res.string.wrapped_quiz_question_progress, index + 1, total),
            style = wrappedLabelStyle(),
            color = palette.sticker,
        )
        Text(
            stringResource(Res.string.wrapped_quiz_round_1_title),
            style = wrappedTitleStyle().copy(fontSize = 26.sp, lineHeight = 30.sp),
            color = palette.ink,
        )
        Text(
            stringResource(Res.string.wrapped_quiz_round_1_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink.copy(alpha = 0.75f),
        )

        Surface(
            color = palette.ink.copy(alpha = 0.08f),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                FilledTonalButton(
                    onClick = onPlaySnippet,
                    enabled = canPlay,
                    shape = CircleShape,
                    colors =
                        ButtonDefaults.filledTonalButtonColors(
                            containerColor = palette.sticker,
                            contentColor = palette.onSticker,
                            disabledContainerColor = palette.ink.copy(alpha = 0.14f),
                            disabledContentColor = palette.ink.copy(alpha = 0.5f),
                        ),
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                ) {
                    Icon(MetrolistIcons.Filled.PlayArrow, null, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    val buttonText =
                        when {
                            snippetBuffering -> stringResource(Res.string.wrapped_quiz_loading_snippet)
                            snippetPlaying -> stringResource(Res.string.wrapped_quiz_playing_snippet)
                            playsRemaining == 1 -> stringResource(Res.string.wrapped_quiz_relisten_snippet)
                            playsRemaining <= 0 -> stringResource(Res.string.wrapped_quiz_played_snippet)
                            else -> stringResource(Res.string.wrapped_quiz_play_snippet)
                        }
                    Text(buttonText, fontWeight = FontWeight.SemiBold)
                }
                if (snippetBuffering) {
                    LinearWavyProgressIndicator(
                        modifier = Modifier.fillMaxWidth().height(6.dp),
                        color = palette.sticker,
                        trackColor = palette.ink.copy(alpha = 0.16f),
                    )
                } else if (snippetPlaying) {
                    LinearWavyProgressIndicator(
                        progress = { snippetProgress },
                        modifier = Modifier.fillMaxWidth().height(6.dp),
                        color = palette.sticker,
                        trackColor = palette.ink.copy(alpha = 0.16f),
                    )
                }
                if (snippetFailed) {
                    Text(
                        stringResource(Res.string.wrapped_quiz_snippet_failed),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        textAlign = TextAlign.Center,
                    )
                    if (!snippetSkipped && selectedId == null) {
                        OutlinedButton(
                            onClick = onSkipToOptions,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, palette.ink.copy(alpha = 0.3f)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.ink),
                        ) {
                            Text(stringResource(Res.string.wrapped_quiz_skip_to_options))
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = hasListenedOnce || snippetSkipped || selectedId != null,
            enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) +
                expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) +
                slideInVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) { it / 4 },
            exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) + shrinkVertically(),
        ) {
            QuizOptionsList(
                options = question.options,
                correctId = question.song.id,
                selectedId = selectedId,
                palette = palette,
                onSelect = onSelectOption,
            )
        }

        AnimatedVisibility(
            visible = selectedId != null,
            enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) +
                expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()),
        ) {
            Button(
                onClick = onNext,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.background),
            ) {
                Text(stringResource(Res.string.wrapped_quiz_next), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun QuizRound2Content(
    question: QuizLyricsQuestion,
    index: Int,
    total: Int,
    selectedId: String?,
    lyricsRevealed: Boolean,
    lyricsVisible: Boolean,
    countdown: Float,
    palette: WrappedPalette,
    onRevealLyrics: () -> Unit,
    onSelectOption: (SongItem) -> Unit,
    onNext: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            stringResource(Res.string.wrapped_quiz_question_progress, index + 1, total),
            style = wrappedLabelStyle(),
            color = palette.sticker,
        )
        Text(
            stringResource(Res.string.wrapped_quiz_round_2_title),
            style = wrappedTitleStyle().copy(fontSize = 26.sp, lineHeight = 30.sp),
            color = palette.ink,
        )
        Text(
            stringResource(Res.string.wrapped_quiz_round_2_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = palette.ink.copy(alpha = 0.75f),
        )

        Surface(
            color = palette.ink.copy(alpha = 0.08f),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            val lyricState =
                when {
                    !lyricsRevealed -> 0
                    lyricsVisible -> 1
                    else -> 2
                }
            val lyricEnterEffects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
            val lyricExitEffects = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
            AnimatedContent(
                targetState = lyricState,
                transitionSpec = {
                    (fadeIn(lyricEnterEffects) + scaleIn(initialScale = 0.94f)) togetherWith
                        (fadeOut(lyricExitEffects) + scaleOut(targetScale = 0.94f))
                },
                label = "wrapped_quiz_lyrics_box",
            ) { boxState ->
                Column(
                    modifier = Modifier.fillMaxWidth().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    when (boxState) {
                        0 -> {
                            FilledTonalButton(
                                onClick = onRevealLyrics,
                                shape = CircleShape,
                                colors = ButtonDefaults.filledTonalButtonColors(containerColor = palette.sticker, contentColor = palette.onSticker),
                                modifier = Modifier.fillMaxWidth().height(48.dp),
                            ) {
                                Icon(MetrolistIcons.Filled.Visibility, null, modifier = Modifier.size(20.dp))
                                Spacer(Modifier.width(8.dp))
                                Text(stringResource(Res.string.wrapped_quiz_reveal_lyrics), fontWeight = FontWeight.SemiBold)
                            }
                        }

                        1 -> {
                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                            ) {
                                question.lines.forEach { line ->
                                    Text(
                                        line,
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = palette.ink,
                                        textAlign = TextAlign.Center,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                LinearWavyProgressIndicator(
                                    progress = { countdown },
                                    modifier = Modifier.fillMaxWidth().height(6.dp),
                                    color = palette.sticker,
                                    trackColor = palette.ink.copy(alpha = 0.16f),
                                )
                            }
                        }

                        else -> {
                            Text(
                                stringResource(Res.string.wrapped_quiz_lyrics_hidden),
                                style = MaterialTheme.typography.bodyMedium,
                                color = palette.ink.copy(alpha = 0.6f),
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = lyricsRevealed && !lyricsVisible,
            enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) +
                expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) +
                slideInVertically(MaterialTheme.motionScheme.defaultSpatialSpec()) { it / 4 },
            exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()) + shrinkVertically(),
        ) {
            QuizOptionsList(
                options = question.options,
                correctId = question.song.id,
                selectedId = selectedId,
                palette = palette,
                onSelect = onSelectOption,
            )
        }

        AnimatedVisibility(
            visible = selectedId != null,
            enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()) +
                expandVertically(MaterialTheme.motionScheme.defaultSpatialSpec()),
        ) {
            Button(
                onClick = onNext,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.background),
            ) {
                Text(stringResource(Res.string.wrapped_quiz_next), fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun QuizOptionsList(
    options: List<SongItem>,
    correctId: String,
    selectedId: String?,
    palette: WrappedPalette,
    onSelect: (SongItem) -> Unit,
) {
    val haptics = rememberMetrolistHaptics()
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { option ->
            val answered = selectedId != null
            val isCorrect = option.id == correctId
            val isSelected = option.id == selectedId
            val targetContainerColor =
                when {
                    !answered -> palette.ink.copy(alpha = 0.08f)
                    isCorrect -> Color(0xFF2E7D32).copy(alpha = 0.28f)
                    isSelected -> MaterialTheme.colorScheme.error.copy(alpha = 0.28f)
                    else -> palette.ink.copy(alpha = 0.04f)
                }
            val targetBorderColor =
                when {
                    !answered -> Color.Transparent
                    isCorrect -> Color(0xFF4CAF50)
                    isSelected -> MaterialTheme.colorScheme.error
                    else -> Color.Transparent
                }
            val containerColor by animateColorAsState(
                targetValue = targetContainerColor,
                animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                label = "option_bg",
            )
            val borderColor by animateColorAsState(
                targetValue = targetBorderColor,
                animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                label = "option_border",
            )
            val scale by animateFloatAsState(
                targetValue =
                    when {
                        !answered -> 1f
                        isCorrect -> 1.02f
                        isSelected -> 0.97f
                        else -> 0.98f
                    },
                animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                label = "option_scale",
            )
            val contentAlpha by animateFloatAsState(
                targetValue = if (!answered || isCorrect || isSelected) 1f else 0.55f,
                animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
                label = "option_alpha",
            )
            val correctLabel = stringResource(Res.string.wrapped_quiz_answer_correct)
            val wrongLabel = stringResource(Res.string.wrapped_quiz_answer_wrong)
            val feedbackState =
                when {
                    !answered -> null
                    isCorrect -> correctLabel
                    isSelected -> wrongLabel
                    else -> null
                }
            Surface(
                color = containerColor,
                shape = RoundedCornerShape(16.dp),
                border = if (borderColor != Color.Transparent) BorderStroke(1.5.dp, borderColor) else null,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .semantics {
                            if (answered) selected = isSelected
                            if (feedbackState != null) stateDescription = feedbackState
                        }.graphicsLayer {
                            scaleX = scale
                            scaleY = scale
                            alpha = contentAlpha
                        }.clip(RoundedCornerShape(16.dp))
                        .clickable(enabled = !answered) {
                            haptics.perform(if (option.id == correctId) HapticEvent.CONFIRM else HapticEvent.REJECT)
                            onSelect(option)
                        },
            ) {
                Row(
                    modifier = Modifier.padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    QuizSongThumbnail(
                        url = option.thumbnail,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.size(44.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            option.title,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = palette.ink,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val artistsText = option.artists.joinToString(", ") { it.name }
                        if (artistsText.isNotBlank()) {
                            Text(
                                artistsText,
                                style = MaterialTheme.typography.bodySmall,
                                color = palette.ink.copy(alpha = 0.7f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                    AnimatedVisibility(
                        visible = answered && (isCorrect || isSelected),
                        enter = scaleIn(MaterialTheme.motionScheme.fastSpatialSpec()) + fadeIn(),
                    ) {
                        Icon(
                            if (isCorrect) MetrolistIcons.Filled.Check else MetrolistIcons.Filled.Close,
                            contentDescription = feedbackState,
                            tint = if (isCorrect) Color(0xFF4CAF50) else MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(20.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun QuizRound3IntroContent(
    palette: WrappedPalette,
    onStartRound: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            stringResource(Res.string.wrapped_quiz_eyebrow),
            style = wrappedLabelStyle(),
            color = palette.sticker,
        )
        Text(
            stringResource(Res.string.wrapped_quiz_round_3_intro_title),
            style = wrappedTitleStyle().copy(fontSize = 30.sp, lineHeight = 34.sp),
            color = palette.ink,
        )
        Text(
            stringResource(Res.string.wrapped_quiz_round_3_intro_body),
            style = MaterialTheme.typography.bodyLarge,
            color = palette.ink.copy(alpha = 0.78f),
        )
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = onStartRound,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.background),
        ) {
            Text(stringResource(Res.string.wrapped_quiz_start_round), fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun QuizRound3DuelContent(
    duel: QuizDuelQuestion,
    index: Int,
    total: Int,
    selectedId: String?,
    timedOut: Boolean,
    countdown: Float,
    palette: WrappedPalette,
    onPickSong: (String) -> Unit,
) {
    val answered = selectedId != null || timedOut
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(Res.string.wrapped_quiz_question_progress, index + 1, total),
                style = wrappedLabelStyle(),
                color = palette.sticker,
            )
            if (timedOut) {
                Text(
                    stringResource(Res.string.wrapped_quiz_times_up),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error,
                    fontWeight = FontWeight.Bold,
                )
            }
        }
        Text(
            stringResource(Res.string.wrapped_quiz_duel_prompt),
            style = wrappedTitleStyle().copy(fontSize = 26.sp, lineHeight = 30.sp),
            color = palette.ink,
        )
        LinearProgressIndicator(
            progress = { if (answered) 0f else countdown },
            modifier = Modifier.fillMaxWidth().height(8.dp).clip(CircleShape),
            color = palette.sticker,
            trackColor = palette.ink.copy(alpha = 0.16f),
        )
        QuizDuelCard(
            side = duel.sideA,
            isWinner = duel.winnerId == duel.sideA.id,
            isSelected = selectedId == duel.sideA.id,
            revealed = answered,
            palette = palette,
            onClick = { onPickSong(duel.sideA.id) },
        )
        QuizDuelCard(
            side = duel.sideB,
            isWinner = duel.winnerId == duel.sideB.id,
            isSelected = selectedId == duel.sideB.id,
            revealed = answered,
            palette = palette,
            onClick = { onPickSong(duel.sideB.id) },
        )
    }
}

@Composable
private fun QuizDuelCard(
    side: QuizDuelSide,
    isWinner: Boolean,
    isSelected: Boolean,
    revealed: Boolean,
    palette: WrappedPalette,
    onClick: () -> Unit,
) {
    val haptics = rememberMetrolistHaptics()
    val targetContainerColor =
        when {
            !revealed -> palette.ink.copy(alpha = 0.08f)
            isWinner -> Color(0xFF2E7D32).copy(alpha = 0.28f)
            isSelected -> MaterialTheme.colorScheme.error.copy(alpha = 0.28f)
            else -> palette.ink.copy(alpha = 0.04f)
        }
    val targetBorderColor =
        when {
            !revealed -> Color.Transparent
            isWinner -> Color(0xFF4CAF50)
            isSelected -> MaterialTheme.colorScheme.error
            else -> Color.Transparent
        }
    val containerColor by animateColorAsState(
        targetValue = targetContainerColor,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "duel_bg",
    )
    val borderColor by animateColorAsState(
        targetValue = targetBorderColor,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "duel_border",
    )
    val scale by animateFloatAsState(
        targetValue =
            when {
                !revealed -> 1f
                isWinner -> 1.02f
                isSelected -> 0.97f
                else -> 0.98f
            },
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "duel_scale",
    )
    val duelFeedbackState =
        when {
            !revealed -> null
            isWinner -> stringResource(Res.string.wrapped_quiz_answer_correct)
            isSelected -> stringResource(Res.string.wrapped_quiz_answer_wrong)
            else -> null
        }
    Surface(
        color = containerColor,
        shape = RoundedCornerShape(20.dp),
        border = if (borderColor != Color.Transparent) BorderStroke(1.5.dp, borderColor) else null,
        modifier =
            Modifier
                .fillMaxWidth()
                .semantics {
                    if (revealed) selected = isSelected
                    if (duelFeedbackState != null) stateDescription = duelFeedbackState
                }.graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }.clip(RoundedCornerShape(20.dp))
                .clickable(enabled = !revealed) {
                    haptics.perform(if (isWinner) HapticEvent.CONFIRM else HapticEvent.REJECT)
                    onClick()
                },
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            QuizSongThumbnail(
                url = side.thumbnailUrl,
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.size(56.dp),
            )
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    side.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = palette.ink,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (side.subtitle.isNotBlank()) {
                    Text(
                        side.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = palette.ink.copy(alpha = 0.72f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (revealed) {
                    Text(
                        statisticsPlayCountDuration(side.playCount, side.playTimeMs),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = palette.sticker,
                    )
                }
            }
        }
    }
}

@Composable
private fun QuizResultsContent(
    round1Score: Int,
    round1Total: Int,
    round2Score: Int,
    round2Total: Int,
    round3Score: Int,
    round3Total: Int,
    palette: WrappedPalette,
    onPlayAgain: () -> Unit,
    onExit: () -> Unit,
) {
    val rawScore = round1Score + round2Score + round3Score
    val maxBase = round1Total + round2Total + round3Total
    val bonus = if (maxBase > 0 && rawScore == maxBase) 1 else 0
    val totalScore = rawScore + bonus
    val maxScore = maxBase + 1
    val animatedScore by animateIntAsState(
        targetValue = totalScore,
        animationSpec = tween(durationMillis = 650),
        label = "quiz_score_count",
    )
    val ratio = if (maxScore > 0) totalScore.toFloat() / maxScore else 0f
    val verdict =
        when {
            totalScore == maxScore -> stringResource(Res.string.wrapped_quiz_results_perfect)
            ratio >= 0.7f -> stringResource(Res.string.wrapped_quiz_results_great)
            ratio >= 0.4f -> stringResource(Res.string.wrapped_quiz_results_good)
            else -> stringResource(Res.string.wrapped_quiz_results_low)
        }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(
            stringResource(Res.string.wrapped_quiz_results_title),
            style = wrappedLabelStyle(),
            color = palette.sticker,
        )
        Text(
            stringResource(Res.string.wrapped_quiz_score_label, animatedScore, maxScore),
            style = wrappedNumberStyle().copy(fontSize = 64.sp, lineHeight = 68.sp),
            color = palette.ink,
        )
        Text(
            verdict,
            style = MaterialTheme.typography.titleMedium,
            color = palette.ink.copy(alpha = 0.85f),
        )
        Surface(
            color = palette.ink.copy(alpha = 0.08f),
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (round1Total > 0) {
                    QuizBreakdownRow(
                        stringResource(Res.string.wrapped_quiz_breakdown_audio),
                        stringResource(Res.string.wrapped_quiz_pts, round1Score, round1Total),
                        palette,
                    )
                }
                if (round2Total > 0) {
                    QuizBreakdownRow(
                        stringResource(Res.string.wrapped_quiz_breakdown_lyrics),
                        stringResource(Res.string.wrapped_quiz_pts, round2Score, round2Total),
                        palette,
                    )
                }
                if (round3Total > 0) {
                    QuizBreakdownRow(
                        stringResource(Res.string.wrapped_quiz_breakdown_duel),
                        stringResource(Res.string.wrapped_quiz_pts, round3Score, round3Total),
                        palette,
                    )
                }
                HorizontalDivider(color = palette.ink.copy(alpha = 0.12f))
                QuizBreakdownRow(
                    stringResource(Res.string.wrapped_quiz_breakdown_bonus),
                    stringResource(Res.string.wrapped_quiz_pts, bonus, 1),
                    palette,
                )
            }
        }
        Button(
            onClick = onPlayAgain,
            modifier = Modifier.fillMaxWidth().height(52.dp),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(containerColor = palette.ink, contentColor = palette.background),
        ) {
            Icon(MetrolistIcons.Filled.Refresh, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(stringResource(Res.string.wrapped_quiz_play_again), fontWeight = FontWeight.SemiBold)
        }
        OutlinedButton(
            onClick = onExit,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = CircleShape,
            border = BorderStroke(1.dp, palette.ink.copy(alpha = 0.3f)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = palette.ink),
        ) {
            Text(stringResource(Res.string.wrapped_quiz_exit), fontWeight = FontWeight.Medium)
        }
    }
}

@Composable
private fun QuizSongThumbnail(
    url: String?,
    shape: Shape,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.background(MaterialTheme.colorScheme.secondaryContainer, shape),
        contentAlignment = Alignment.Center,
    ) {
        if (url == null) {
            Icon(
                MetrolistIcons.Outlined.MusicNote,
                null,
                modifier = Modifier.size(22.dp),
                tint = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        } else {
            AsyncImage(url, Modifier.fillMaxSize(), contentDescription = null, shape = shape)
        }
    }
}

@Composable
private fun QuizBreakdownRow(
    label: String,
    value: String,
    palette: WrappedPalette,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = palette.ink.copy(alpha = 0.8f))
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, color = palette.ink)
    }
}

private fun extractPlayableSongs(snapshot: HistoryStatisticsSnapshot): List<RankedWrappedSong> {
    val songMap = snapshot.songItems.associateBy { it.id }
    return snapshot.songs.mapNotNull { stat ->
        if (stat.songId.startsWith("lastfm:")) return@mapNotNull null
        songMap[stat.songId]?.let { item -> RankedWrappedSong(item, stat) }
    }
}

private suspend fun runSnippetPlaybackWindow(
    durationMs: Long,
    maxWallClockMs: Long,
    startPositionMs: Long,
    player: WrappedAudioPlayer,
    progress: Animatable<Float, *>,
): Boolean {
    val wallStart = TimeSource.Monotonic.markNow()
    var lastTick = wallStart
    var wasPlaying = player.isCurrentlyPlaying()
    var activePlayedMs = 0L
    progress.snapTo(0f)
    while (true) {
        val now = TimeSource.Monotonic.markNow()
        val wallElapsed = wallStart.elapsedNow().inWholeMilliseconds
        val tickDelta = (now - lastTick).inWholeMilliseconds.coerceAtLeast(0L)
        lastTick = now
        val currentPos = player.currentPositionMs()
        val isPlayingNow = player.isCurrentlyPlaying()
        val playedMs =
            if (currentPos > startPositionMs) {
                currentPos - startPositionMs
            } else {
                if (wasPlaying && isPlayingNow) {
                    activePlayedMs += tickDelta.coerceAtMost(50L)
                }
                activePlayedMs
            }
        wasPlaying = isPlayingNow
        progress.snapTo((playedMs.toFloat() / durationMs).coerceIn(0f, 1f))
        if (playedMs >= durationMs) return true
        if (wallElapsed >= maxWallClockMs) return false
        delay(50L)
    }
}

private suspend fun runRealTimeCountdown(
    durationMs: Long,
    countDown: Boolean,
    progress: Animatable<Float, *>,
) {
    val startMark = TimeSource.Monotonic.markNow()
    progress.snapTo(if (countDown) 1f else 0f)
    while (true) {
        val elapsedMs = startMark.elapsedNow().inWholeMilliseconds
        val fraction = (elapsedMs.toFloat() / durationMs).coerceIn(0f, 1f)
        progress.snapTo(if (countDown) 1f - fraction else fraction)
        if (elapsedMs >= durationMs) break
        delay(50L.coerceAtMost(durationMs - elapsedMs))
    }
}

private suspend fun prepareAudioRound(
    playableSongs: List<RankedWrappedSong>,
): List<QuizAudioQuestion> =
    withContext(Dispatchers.Default) {
        val resolver = GlobalYouTubeRepository.streamResolver ?: return@withContext emptyList()
        val quality = runCatching { AudioQuality.valueOf(Settings.shared.audioQuality) }.getOrDefault(AudioQuality.AUTO)
        val top50 = playableSongs.take(50).shuffled()
        val semaphore = Semaphore(4)
        val questions = mutableListOf<QuizAudioQuestion>()
        for (batch in top50.take(16).chunked(4)) {
            if (questions.size >= QUIZ_QUESTIONS_PER_ROUND) break
            val results =
                coroutineScope {
                    batch.map { candidate ->
                        async {
                            semaphore.withPermit {
                                val resource =
                                    withTimeoutOrNull(QUIZ_AUDIO_CANDIDATE_TIMEOUT_MS) {
                                        runCatching {
                                            val hints =
                                                candidate.song
                                                    .toContentHints(wantVideo = false)
                                                    .withStreamCapabilities(allowHls = false, allowSabr = false)
                                            resolver.resolve(candidate.song.id, hints, quality, candidate.song)
                                        }.getOrNull()
                                    } ?: return@async null
                                if (resource.isLive || resource.url.isBlank() || resource.url.startsWith("legacy-audio:", ignoreCase = true)) {
                                    return@async null
                                }
                                if ((resource.requireBoundedRange || resource.useRangeChunks) &&
                                    (resource.contentLengthBytes == null || resource.contentLengthBytes <= 0L)
                                ) {
                                    return@async null
                                }
                                candidate to resource
                            }
                        }
                    }.awaitAll()
                }
            for (pair in results) {
                if (questions.size >= QUIZ_QUESTIONS_PER_ROUND) break
                val (candidate, resource) = pair ?: continue
                val durationSec = candidate.song.duration?.toLong() ?: resource.durationSeconds ?: 0L
                val durationMs = durationSec * 1_000L
                if (durationMs in 1L until QUIZ_SNIPPET_MS) continue
                val startMs =
                    when {
                        durationMs > QUIZ_SNIPPET_MS -> {
                            val maxStart = durationMs - QUIZ_SNIPPET_MS
                            (durationMs * 0.30).roundToLong().coerceIn(0L, maxStart)
                        }

                        durationMs == QUIZ_SNIPPET_MS -> 0L
                        else -> 10_000L
                    }
                val distractors = pickQuizDistractors(playableSongs, candidate.song)
                if (distractors.size < 2) continue
                questions +=
                    QuizAudioQuestion(
                        song = candidate.song,
                        streamUrl = resource.url,
                        streamHeaders = resource.headers,
                        contentLengthBytes = resource.contentLengthBytes,
                        requireBoundedRange = resource.requireBoundedRange,
                        useRangeChunks = resource.useRangeChunks,
                        rangeChunkSizeBytes = resource.rangeChunkSizeBytes,
                        startPositionMs = startMs,
                        options = (distractors + candidate.song).shuffled(),
                    )
            }
        }
        questions
    }

private suspend fun prepareLyricsRound(
    playableSongs: List<RankedWrappedSong>,
    lyricsRepository: LyricsRepository?,
): List<QuizLyricsQuestion> =
    withContext(Dispatchers.Default) {
        if (lyricsRepository == null) return@withContext emptyList()
        val top50 = playableSongs.take(50).shuffled()
        val top100 = playableSongs.take(100).shuffled()
        val chosenIds = mutableSetOf<String>()
        val questions = mutableListOf<QuizLyricsQuestion>()

        fun addIfValid(
            candidate: RankedWrappedSong,
            rawLyrics: String?,
            requireSynced: Boolean,
        ) {
            if (questions.size >= QUIZ_QUESTIONS_PER_ROUND || rawLyrics == null) return
            if (candidate.song.id in chosenIds) return
            val lines = extractUsableLyricLines(rawLyrics, candidate.song, requireSynced) ?: return
            val distractors = pickQuizDistractors(playableSongs, candidate.song)
            if (distractors.size < 2) return
            chosenIds += candidate.song.id
            questions +=
                QuizLyricsQuestion(
                    song = candidate.song,
                    lines = lines,
                    options = (distractors + candidate.song).shuffled(),
                )
        }

        // Fast pass 1: check local DB cache for synced lyrics in Top 1 -> Top 50
        for (candidate in top50) {
            if (questions.size >= QUIZ_QUESTIONS_PER_ROUND) break
            val cached = runCatching { lyricsRepository.getCachedLyrics(candidate.song.id) }.getOrNull()
            addIfValid(candidate, cached?.lyrics, requireSynced = true)
        }

        // Network pass 2 (parallel, bounded budget, reserving fallback budget for Top 100): Top 1 -> Top 50 synced lyrics
        var remainingBudget = QUIZ_LYRICS_NETWORK_BUDGET
        val attemptedIds = mutableSetOf<String>()
        if (questions.size < QUIZ_QUESTIONS_PER_ROUND) {
            val top50NetworkCap = 12.coerceAtMost(remainingBudget)
            val uncachedTop50 = top50.filter { it.song.id !in chosenIds }.take(top50NetworkCap)
            for (batch in uncachedTop50.chunked(4)) {
                if (questions.size >= QUIZ_QUESTIONS_PER_ROUND || remainingBudget <= 0) break
                val allowedBatch = batch.take(remainingBudget)
                remainingBudget -= allowedBatch.size
                allowedBatch.forEach { attemptedIds += it.song.id }
                val fetched =
                    coroutineScope {
                        allowedBatch.map { candidate ->
                            async {
                                val artists = candidate.song.artists.joinToString(", ") { it.name }
                                val result =
                                    withTimeoutOrNull(QUIZ_LYRICS_CANDIDATE_TIMEOUT_MS) {
                                        runCatching {
                                            lyricsRepository.getLyrics(
                                                videoId = candidate.song.id,
                                                title = candidate.song.title,
                                                artist = artists,
                                                duration = candidate.song.duration?.toLong()?.times(1_000L),
                                            )
                                        }.getOrNull()
                                    }
                                candidate to result?.lyrics
                            }
                        }.awaitAll()
                    }
                for ((candidate, lyrics) in fetched) {
                    addIfValid(candidate, lyrics, requireSynced = true)
                }
            }
        }

        // Fallback pass 3: extend to Top 1 -> Top 100 allowing unsynced lyrics
        if (questions.size < QUIZ_QUESTIONS_PER_ROUND) {
            for (candidate in top100) {
                if (questions.size >= QUIZ_QUESTIONS_PER_ROUND) break
                if (candidate.song.id in chosenIds) continue
                val cached = runCatching { lyricsRepository.getCachedLyrics(candidate.song.id) }.getOrNull()
                addIfValid(candidate, cached?.lyrics, requireSynced = false)
            }
        }

        if (questions.size < QUIZ_QUESTIONS_PER_ROUND && remainingBudget > 0) {
            val remainingCandidates = top100.filter { it.song.id !in chosenIds && it.song.id !in attemptedIds }.take(remainingBudget)
            for (batch in remainingCandidates.chunked(4)) {
                if (questions.size >= QUIZ_QUESTIONS_PER_ROUND || remainingBudget <= 0) break
                val allowedBatch = batch.take(remainingBudget)
                remainingBudget -= allowedBatch.size
                val fetched =
                    coroutineScope {
                        allowedBatch.map { candidate ->
                            async {
                                val artists = candidate.song.artists.joinToString(", ") { it.name }
                                val result =
                                    withTimeoutOrNull(QUIZ_LYRICS_CANDIDATE_TIMEOUT_MS) {
                                        runCatching {
                                            lyricsRepository.getLyrics(
                                                videoId = candidate.song.id,
                                                title = candidate.song.title,
                                                artist = artists,
                                                duration = candidate.song.duration?.toLong()?.times(1_000L),
                                            )
                                        }.getOrNull()
                                    }
                                candidate to result?.lyrics
                            }
                        }.awaitAll()
                    }
                for ((candidate, lyrics) in fetched) {
                    addIfValid(candidate, lyrics, requireSynced = false)
                }
            }
        }

        questions
    }

private fun songDisplayKey(song: SongItem): Pair<String, List<String>> =
    song.title.trim().lowercase() to song.artists.map { it.name.trim().lowercase() }.sorted()

private fun pickQuizDistractors(
    playableSongs: List<RankedWrappedSong>,
    answer: SongItem,
    count: Int = 2,
): List<SongItem> {
    val answerKey = songDisplayKey(answer)
    return playableSongs
        .asSequence()
        .map { it.song }
        .filter { it.id != answer.id && songDisplayKey(it) != answerKey }
        .shuffled()
        .distinctBy(::songDisplayKey)
        .take(count)
        .toList()
}

private fun prepareDuelRound(
    snapshot: HistoryStatisticsSnapshot,
    playableSongs: List<RankedWrappedSong>,
): List<QuizDuelQuestion> {
    val duelQuestions = mutableListOf<QuizDuelQuestion>()

    fun addDuelsFrom(sides: List<QuizDuelSide>) {
        if (duelQuestions.size >= QUIZ_QUESTIONS_PER_ROUND || sides.size < 2) return
        val sorted = sides.sortedByDescending { it.playTimeMs }
        val half = (sorted.size / 2).coerceAtLeast(1)
        val usedIds = mutableSetOf<String>()
        val candidates = mutableListOf<QuizDuelQuestion>()
        for (i in 0 until half) {
            if (duelQuestions.size + candidates.size >= QUIZ_QUESTIONS_PER_ROUND) break
            val high = sorted[i]
            if (high.id in usedIds) continue
            val preferred = sorted.getOrNull(i + half)
            val partner =
                if (preferred != null && preferred.id !in usedIds && preferred.playTimeMs != high.playTimeMs) {
                    preferred
                } else {
                    sorted.lastOrNull { it.id != high.id && it.id !in usedIds && it.playTimeMs != high.playTimeMs }
                } ?: continue
            usedIds += high.id
            usedIds += partner.id
            candidates +=
                if (listOf(true, false).random()) {
                    QuizDuelQuestion(partner, high)
                } else {
                    QuizDuelQuestion(high, partner)
                }
        }
        duelQuestions += candidates.shuffled().take(QUIZ_QUESTIONS_PER_ROUND - duelQuestions.size)
    }

    // 1) Try song duels (deduplicated by displayed song identity)
    addDuelsFrom(
        playableSongs
            .sortedByDescending { it.stat.playTimeMs }
            .distinctBy { songDisplayKey(it.song) }
            .map { (song, stat) ->
                QuizDuelSide(
                    id = "song:${song.id}",
                    title = song.title,
                    subtitle = song.artists.joinToString(", ") { it.name },
                    thumbnailUrl = song.thumbnail,
                    playCount = stat.playCount,
                    playTimeMs = stat.playTimeMs,
                )
            },
    )

    // 2) Fallback to artist duels if songs mostly have identical 1-play stats
    if (duelQuestions.size < QUIZ_QUESTIONS_PER_ROUND) {
        addDuelsFrom(
            snapshot.artists
                .sortedByDescending { it.playTimeMs }
                .distinctBy { it.name.trim().lowercase() }
                .mapIndexed { index, artist ->
                    QuizDuelSide(
                        id = "artist:${artist.id ?: artist.name}_$index",
                        title = artist.name,
                        subtitle = "",
                        thumbnailUrl = artist.thumbnailUrl,
                        playCount = artist.playCount,
                        playTimeMs = artist.playTimeMs,
                    )
                },
        )
    }

    // 3) Fallback to album duels if still needed
    if (duelQuestions.size < QUIZ_QUESTIONS_PER_ROUND) {
        addDuelsFrom(
            snapshot.albums
                .sortedByDescending { it.playTimeMs }
                .distinctBy { it.name.trim().lowercase() to it.artists.trim().lowercase() }
                .mapIndexed { index, album ->
                    QuizDuelSide(
                        id = "album:${album.id ?: album.name}_$index",
                        title = album.name,
                        subtitle = album.artists,
                        thumbnailUrl = album.thumbnailUrl,
                        playCount = album.playCount,
                        playTimeMs = album.playTimeMs,
                    )
                },
        )
    }

    return duelQuestions
}

private fun extractUsableLyricLines(
    rawLyrics: String,
    song: SongItem,
    requireSynced: Boolean,
): List<String>? {
    val entries = LyricsUtils.parseLyrics(rawLyrics)
    if (entries.isEmpty()) return null
    if (requireSynced && lyricsTimingKind(entries) == LyricsTimingKind.UNSYNCED) return null

    val fullTitle = song.title.trim()
    val baseTitle = fullTitle.substringBefore('(').substringBefore('[').trim()
    val cleanLines =
        entries
            .map { it.text.trim() }
            .filter { line ->
                line.isNotBlank() &&
                    !line.startsWith("[") &&
                    !line.contains("♪") &&
                    (fullTitle.length < 3 || !line.contains(fullTitle, ignoreCase = true)) &&
                    (baseTitle.length < 3 || !line.contains(baseTitle, ignoreCase = true))
            }
    if (cleanLines.size < 2) return null
    val startIndex = if (cleanLines.size > 4) (1 until cleanLines.size - 1).random() else 0
    return cleanLines.drop(startIndex).take(2)
}
