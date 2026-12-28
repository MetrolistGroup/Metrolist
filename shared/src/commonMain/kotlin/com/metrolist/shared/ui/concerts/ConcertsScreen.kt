/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.concerts

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.maxLength
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.metrolist.shared.api.concerts.Concert
import com.metrolist.shared.api.concerts.TicketmasterConcerts
import com.metrolist.shared.api.concerts.TicketmasterException
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.concerts
import com.metrolist.shared.generated.resources.concerts_api_key
import com.metrolist.shared.generated.resources.concerts_cancelled
import com.metrolist.shared.generated.resources.concerts_city
import com.metrolist.shared.generated.resources.concerts_country_code
import com.metrolist.shared.generated.resources.concerts_date_unknown
import com.metrolist.shared.generated.resources.concerts_edit
import com.metrolist.shared.generated.resources.concerts_empty
import com.metrolist.shared.generated.resources.concerts_get_key
import com.metrolist.shared.generated.resources.concerts_invalid_key
import com.metrolist.shared.generated.resources.concerts_load_failed
import com.metrolist.shared.generated.resources.concerts_no_artists
import com.metrolist.shared.generated.resources.concerts_postponed
import com.metrolist.shared.generated.resources.concerts_rescheduled
import com.metrolist.shared.generated.resources.concerts_save_failed
import com.metrolist.shared.generated.resources.concerts_setup_description
import com.metrolist.shared.generated.resources.concerts_source
import com.metrolist.shared.generated.resources.refresh
import com.metrolist.shared.generated.resources.save
import com.metrolist.shared.generated.resources.try_again
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.ui.components.CollapsingTopAppBar
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.utils.DragScrollableColumn
import com.metrolist.shared.utils.runCatchingCancellable
import com.metrolist.shared.utils.systemCountryCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val KEY_URL = "https://developer-account.ticketmaster.com/user/register"

private data class ConcertQuery(
    val apiKey: String,
    val countryCode: String,
    val city: String,
    val artists: List<String>,
)

private class CachedConcerts(
    val query: ConcertQuery,
    val concerts: List<Concert>,
    val fetchedAt: Instant,
)

private data class ConcertResults(
    val concerts: List<Concert> = emptyList(),
    val artistCount: Int? = null,
    val checked: Int = 0,
    val loading: Boolean = true,
    val failed: Boolean = false,
    val errorStatus: Int? = null,
)

private val CACHE_LIFETIME = 1.hours

/** Keeps the last complete result so returning to the page does not spend the daily quota again. */
private var cachedResult: CachedConcerts? = null

@Composable
fun ConcertsScreen(
    database: MusicDatabase,
    onNavigateBack: () -> Unit,
    bottomInset: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val apiKey = Settings.shared.ticketmasterApiKey
    val countryCode = concertCountryCode()
    val city = Settings.shared.concertsCity
    var editing by rememberSaveable { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    val showsSetup = apiKey.isBlank() || countryCode.isBlank() || editing
    val results =
        if (showsSetup) {
            ConcertResults()
        } else {
            rememberConcerts(database, ConcertQuery(apiKey, countryCode, city, emptyList()), attempt)
        }
    val reload: () -> Unit = {
        cachedResult = null
        attempt++
    }
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            CollapsingTopAppBar(
                title = stringResource(Res.string.concerts),
                navigationIcon = {
                    IconButton(onClick = onNavigateBack, shapes = IconButtonDefaults.shapes()) {
                        Icon(MetrolistIcons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.back))
                    }
                },
                actions = {
                    if (!showsSetup) {
                        IconButton(onClick = { reload() }, enabled = !results.loading, shapes = IconButtonDefaults.shapes()) {
                            Icon(MetrolistIcons.Outlined.Refresh, contentDescription = stringResource(Res.string.refresh))
                        }
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { paddingValues ->
        DragScrollableColumn(
            modifier = Modifier.fillMaxSize().padding(paddingValues),
            contentPadding = PaddingValues(top = 16.dp, bottom = 16.dp + bottomInset),
        ) {
            if (showsSetup) {
                item {
                    ConcertsSetup(
                        onCancel = if (apiKey.isNotBlank() && countryCode.isNotBlank()) ({ editing = false }) else null,
                        onSaved = { editing = false },
                        onSaveFailed = { editing = true },
                    )
                }
            } else {
                concertList(results, listOf(city, countryCode).filter { it.isNotBlank() }.joinToString(), { editing = true }, reload)
            }
        }
    }
}

/** Loads the concerts for the subscribed artists, publishing them as each artist is searched. */
@Composable
private fun rememberConcerts(
    database: MusicDatabase,
    search: ConcertQuery,
    attempt: Int,
): ConcertResults =
    produceState(ConcertResults(), search, attempt) {
        value = ConcertResults()
        val artists =
            database
                .dao()
                .artistsBookmarkedByCreateDateAsc()
                .first()
                .map { it.artist }
                .filterNot { it.isLocal || it.isPodcastChannel }
                .map { it.name }
                .distinct()
        value = ConcertResults(artistCount = artists.size)
        val query = search.copy(artists = artists)
        cachedResult?.takeIf { it.query == query && Clock.System.now() - it.fetchedAt < CACHE_LIFETIME }?.let {
            value = value.copy(concerts = it.concerts, checked = artists.size, loading = false)
            return@produceState
        }
        val found = mutableListOf<Concert>()
        for (artist in artists) {
            val result =
                runCatchingCancellable {
                    TicketmasterConcerts.upcoming(GlobalYouTube.client, query.apiKey, artist, query.countryCode, query.city)
                }
            result.onSuccess {
                if (it.isNotEmpty()) {
                    found += it
                    value = value.copy(concerts = TicketmasterConcerts.merge(found))
                }
            }
            result.onFailure {
                value = value.copy(failed = true, errorStatus = (it as? TicketmasterException)?.status)
            }
            // A rejected key or a spent quota fails every remaining artist too.
            if (result.isFailure) break
            value = value.copy(checked = value.checked + 1)
            delay(TicketmasterConcerts.REQUEST_INTERVAL_MS)
        }
        if (!value.failed) cachedResult = CachedConcerts(query, value.concerts, Clock.System.now())
        value = value.copy(loading = false)
    }.value

private fun concertCountryCode(): String =
    Settings.shared.concertsCountry.ifBlank {
        Settings.shared.contentCountry.takeUnless { it == GlobalYouTube.SYSTEM } ?: systemCountryCode()
    }

@Composable
private fun ConcertsSetup(
    onCancel: (() -> Unit)?,
    onSaved: () -> Unit,
    onSaveFailed: () -> Unit,
) {
    val uriHandler = LocalUriHandler.current
    val apiKey = rememberTextFieldState(Settings.shared.ticketmasterApiKey)
    val country = rememberTextFieldState(concertCountryCode())
    val city = rememberTextFieldState(Settings.shared.concertsCity)
    val countryCode = country.text.toString().uppercase()
    var saveFailed by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(Res.string.concerts_setup_description))
        TextButton(onClick = { uriHandler.openUri(KEY_URL) }, shapes = ButtonDefaults.shapes()) {
            Text(stringResource(Res.string.concerts_get_key))
        }
        OutlinedSecureTextField(
            state = apiKey,
            label = { Text(stringResource(Res.string.concerts_api_key)) },
            textObfuscationMode = TextObfuscationMode.Hidden,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            state = country,
            label = { Text(stringResource(Res.string.concerts_country_code)) },
            inputTransformation = InputTransformation.maxLength(2),
            lineLimits = TextFieldLineLimits.SingleLine,
            modifier = Modifier.fillMaxWidth(),
        )
        OutlinedTextField(
            state = city,
            label = { Text(stringResource(Res.string.concerts_city)) },
            lineLimits = TextFieldLineLimits.SingleLine,
            modifier = Modifier.fillMaxWidth(),
        )
        if (saveFailed) {
            Text(stringResource(Res.string.concerts_save_failed), color = MaterialTheme.colorScheme.error)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(
                onClick = {
                    // Desktop throws on a failed write. Android and iOS keep the key in memory and report it when asked.
                    saveFailed =
                        runCatching {
                            Settings.shared.ticketmasterApiKey = apiKey.text.toString().trim()
                            Settings.shared.checkSecretsSaved()
                        }.isFailure
                    if (saveFailed) {
                        onSaveFailed()
                    } else {
                        Settings.shared.concertsCountry = countryCode
                        Settings.shared.concertsCity = city.text.toString().trim()
                        onSaved()
                    }
                },
                enabled = apiKey.text.isNotBlank() && countryCode.length == 2 && countryCode.all(Char::isLetter),
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(stringResource(Res.string.save))
            }
            onCancel?.let {
                TextButton(onClick = it, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.cancel))
                }
            }
        }
    }
}

private fun LazyListScope.concertList(
    results: ConcertResults,
    location: String,
    onEdit: () -> Unit,
    onRetry: () -> Unit,
) {
    item {
        TextButton(onClick = onEdit, modifier = Modifier.padding(horizontal = 16.dp), shapes = ButtonDefaults.shapes()) {
            Text(stringResource(Res.string.concerts_edit, location))
        }
    }
    if (results.loading) {
        item {
            val total = results.artistCount
            LinearWavyProgressIndicator(
                progress = { if (total == null || total == 0) 0f else results.checked.toFloat() / total },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            )
        }
    }
    if (results.failed) {
        item {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(
                    stringResource(
                        if (results.errorStatus == 401) Res.string.concerts_invalid_key else Res.string.concerts_load_failed,
                    ),
                    color = MaterialTheme.colorScheme.error,
                )
                TextButton(onClick = onRetry, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.try_again))
                }
            }
        }
    }
    if (!results.loading && !results.failed && results.concerts.isEmpty()) {
        item {
            Text(
                stringResource(if (results.artistCount == 0) Res.string.concerts_no_artists else Res.string.concerts_empty),
                modifier = Modifier.padding(16.dp),
            )
        }
    }
    items(results.concerts, key = { it.id }) { ConcertRow(it) }
    item {
        Text(
            stringResource(Res.string.concerts_source),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(16.dp),
        )
    }
}

@Composable
private fun ConcertRow(concert: Concert) {
    val uriHandler = LocalUriHandler.current
    val date = concert.date?.let { listOfNotNull(it, concert.time).joinToString(" ") }
    val status =
        when (concert.status) {
            "cancelled", "canceled" -> Res.string.concerts_cancelled
            "postponed" -> Res.string.concerts_postponed
            "rescheduled" -> Res.string.concerts_rescheduled
            else -> null
        }
    ListItem(
        overlineContent = {
            Text(date ?: stringResource(Res.string.concerts_date_unknown))
        },
        supportingContent = {
            Column {
                Text(concert.artists.joinToString())
                val place = listOfNotNull(concert.venue, concert.city).joinToString()
                if (place.isNotEmpty()) Text(place)
                status?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        trailingContent =
            concert.url?.let {
                { Icon(MetrolistIcons.AutoMirrored.Filled.OpenInNew, contentDescription = null) }
            },
        modifier = concert.url?.let { url -> Modifier.clickable { uriHandler.openUri(url) } } ?: Modifier,
    ) {
        Text(concert.name)
    }
}
