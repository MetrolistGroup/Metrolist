package com.metrolist.android.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.observeMediaRating
import com.metrolist.shared.db.personalRatingSteps
import com.metrolist.shared.db.setMediaRating
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.error_occurred
import com.metrolist.shared.generated.resources.personal_clear_rating
import com.metrolist.shared.generated.resources.personal_edit_rating
import com.metrolist.shared.generated.resources.personal_rating_save_error
import com.metrolist.shared.generated.resources.personal_rating_stars
import com.metrolist.shared.generated.resources.personal_rating_unrated
import com.metrolist.shared.generated.resources.retry
import com.metrolist.shared.generated.resources.save
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.focusOutline
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import java.text.NumberFormat
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun PersonalMediaRatingDialog(
    item: YTItem,
    onDismiss: () -> Unit,
) {
    val database: MusicDatabase = koinInject()
    val scope = rememberCoroutineScope()
    val itemTitle = if (item is SongItem) SongMetadataState.displayed(item).title else item.title
    var loadAttempt by remember(item) { mutableIntStateOf(0) }
    val result =
        key(database, item, loadAttempt) {
            val rating = remember { database.observeMediaRating(item).asPersonalRatingResults() }
            rating.collectAsStateWithLifecycle(initialValue = null).value
        }
    val savedStars = result?.getOrNull()
    var draftStars by remember(item) { mutableStateOf<Int?>(null) }
    val selectedStars = draftStars ?: savedStars
    var saving by remember(item) { mutableStateOf(false) }
    var saveFailed by remember(item) { mutableStateOf(false) }

    fun persistRating(stars: Int?) {
        if (saving) return
        saving = true
        saveFailed = false
        scope.launch {
            try {
                database.setMediaRating(item, stars)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                saveFailed = true
                return@launch
            } finally {
                saving = false
            }
            onDismiss()
        }
    }

    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(Res.string.personal_edit_rating)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(itemTitle)
                when {
                    result == null -> {
                        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    }

                    result.isFailure -> {
                        PersonalRatingLoadError(onRetry = { loadAttempt++ })
                    }

                    else -> {
                        PersonalStarPicker(selectedStars = selectedStars, enabled = !saving, onSelect = { draftStars = it })
                        if (savedStars != null) {
                            TextButton(
                                onClick = { persistRating(null) },
                                enabled = !saving,
                                modifier = Modifier.focusOutline(CircleShape),
                                shapes = ButtonDefaults.shapes(),
                            ) {
                                Text(stringResource(Res.string.personal_clear_rating))
                            }
                        }
                    }
                }
                if (saveFailed) {
                    Text(
                        text = stringResource(Res.string.personal_rating_save_error),
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (selectedStars != null) persistRating(selectedStars) },
                enabled = result?.isSuccess == true && selectedStars != null && selectedStars != savedStars && !saving,
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(stringResource(Res.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss, enabled = !saving, shapes = ButtonDefaults.shapes()) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PersonalStarPicker(
    selectedStars: Int?,
    enabled: Boolean,
    onSelect: (Int) -> Unit,
) {
    val label = selectedStars?.let { personalStarsText(it) } ?: stringResource(Res.string.personal_rating_unrated)
    val fillFromRight = LocalLayoutDirection.current == LayoutDirection.Rtl
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            for (star in 0 until 5) {
                val halves = ((selectedStars ?: 0) - 2 * star).coerceIn(0, 2)
                IconButton(
                    onClick = { onSelect(2 * (star + 1)) },
                    enabled = enabled,
                    modifier = Modifier.weight(1f),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            MetrolistIcons.Outlined.Star,
                            contentDescription = personalStarsText(2 * (star + 1)),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (halves > 0) {
                            Icon(
                                MetrolistIcons.Filled.Star,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier =
                                    Modifier.drawWithContent {
                                        if (halves == 2) {
                                            drawContent()
                                        } else if (fillFromRight) {
                                            clipRect(left = size.width / 2) { this@drawWithContent.drawContent() }
                                        } else {
                                            clipRect(right = size.width / 2) { this@drawWithContent.drawContent() }
                                        }
                                    },
                            )
                        }
                    }
                }
            }
        }
        Text(label, style = MaterialTheme.typography.titleMedium)
        val current = (selectedStars ?: personalRatingSteps.first).toFloat()
        val sliderState =
            rememberSliderState(
                value = current,
                trackRange = personalRatingSteps.first.toFloat()..personalRatingSteps.last.toFloat(),
                steps = personalRatingSteps.count() - 2,
            )
        sliderState.value = current
        Slider(
            state = sliderState,
            onValueChange = { onSelect(it.roundToInt()) },
            enabled = enabled,
            modifier = Modifier.semantics { stateDescription = label },
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun PersonalRatingLoadError(onRetry: () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            text = stringResource(Res.string.error_occurred),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            textAlign = TextAlign.Center,
        )
        TextButton(onClick = onRetry, modifier = Modifier.focusOutline(CircleShape), shapes = ButtonDefaults.shapes()) {
            Text(stringResource(Res.string.retry))
        }
    }
}

@Composable
internal fun personalStarsText(halfStars: Int): String =
    pluralStringResource(Res.plurals.personal_rating_stars, if (halfStars == 2) 1 else 2, personalRatingNumber(halfStars))

@Composable
internal fun personalRatingNumber(halfStars: Int): String {
    val locales = LocalConfiguration.current.locales
    val locale = if (locales.isEmpty) Locale.getDefault() else locales[0]
    return remember(locale, halfStars) { NumberFormat.getNumberInstance(locale).format(halfStars / 2.0) }
}

internal fun <T> Flow<T>.asPersonalRatingResults(): Flow<Result<T>> = map { Result.success(it) }.catch { emit(Result.failure(it)) }
