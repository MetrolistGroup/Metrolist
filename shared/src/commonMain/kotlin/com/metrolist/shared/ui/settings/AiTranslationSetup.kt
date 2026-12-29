@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)
@file:Suppress("FunctionName", "ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import com.metrolist.shared.api.lyrics.AiModelCatalog
import com.metrolist.shared.api.lyrics.AiProviderPreset
import com.metrolist.shared.api.lyrics.AiProviderPresets
import com.metrolist.shared.api.lyrics.LyricsTranslationClient
import com.metrolist.shared.api.lyrics.LyricsTranslationFailure
import com.metrolist.shared.api.lyrics.lyricsTranslationFailure
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.ui.components.LoadingIndicator
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.canonicalAppLanguageTag
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.ExpressiveSelectionMenu
import com.metrolist.shared.ui.menu.trackPressPosition
import com.metrolist.shared.ui.utils.verticalScrollWithDrag
import com.metrolist.shared.utils.getSystemLanguage
import com.metrolist.shared.utils.tryOpenUrl
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import org.koin.mp.KoinPlatform

private const val FREE_OPENROUTER_REQUESTS_PER_DAY = 50

internal fun lyricsSetupLanguage(
    configured: String,
    appLanguage: String,
    systemLanguage: String,
): String {
    val requested =
        configured.takeUnless { it.isBlank() || it == "device" || it.equals("SYSTEM", ignoreCase = true) }
            ?: appLanguage.takeUnless { it.isBlank() || it.equals("SYSTEM", ignoreCase = true) }
            ?: systemLanguage
    return canonicalAppLanguageTag(requested.trim().replace('_', '-'))
}

/** Translates a sample with a free model of [preset], and turns translation on only when that worked. */
internal suspend fun completeLyricsSetup(
    settings: Settings,
    client: LyricsTranslationClient,
    preset: AiProviderPreset,
    language: String,
): Result<Unit> {
    require(language.isNotBlank())
    val key = settings.lyricsAiCredentials(preset.id).first
    val model = checkNotNull(AiModelCatalog.defaultModel(preset, preset.curatedModels.map { it.info }, freeOnly = true))
    val verification = client.verifyFreeTranslation(preset, key, model, language)
    currentCoroutineContext().ensureActive()
    return verification.mapCatching { verifiedModel ->
        check(settings.lyricsAiCredentials(preset.id).first == key) { "${preset.id} credentials changed during verification" }
        settings.selectLyricsAiProvider(preset, verifiedModel)
        settings.lyricsAiTargetLanguage = language
        settings.lyricsAiTranslationMode = "Literal"
        settings.turnOnLyricsTranslation()
    }
}

@Composable
internal fun AiTranslationSetup(
    languageChoices: List<SettingsChoice>,
    onDone: () -> Unit,
) {
    val settings = Settings.shared
    val client = remember { KoinPlatform.getKoin().get<LyricsTranslationClient>() }
    val scope = rememberCoroutineScope()
    var useOpenRouter by rememberSaveable {
        mutableStateOf(settings.lyricsOpenRouterOAuthKey.isNotBlank() || settings.lyricsOpenRouterOAuthSession.isNotBlank())
    }
    var language by rememberSaveable {
        mutableStateOf(lyricsSetupLanguage(settings.lyricsAiTargetLanguage, settings.appLanguage, getSystemLanguage()))
    }
    var finished by rememberSaveable { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    // Signing in again keeps a key the user typed in until the new sign-in worked.
    // A sign-in still waiting for its code means the saved key is being replaced, also after the screen was recreated.
    val openRouterKey = settings.lyricsAiCredentials("OpenRouter").first
    var rejectedKey by remember { mutableStateOf(openRouterKey.takeIf { settings.lyricsOpenRouterOAuthSession.isNotBlank() }.orEmpty()) }
    val signedIn = openRouterKey.isNotBlank() && openRouterKey != rejectedKey
    var failure by remember(useOpenRouter, language, signedIn) { mutableStateOf<LyricsTranslationFailure?>(null) }

    fun signInAgain() {
        // A rejected sign-in is of no use. The typed key behind it is set aside too, so the sign-in steps show.
        if (openRouterKey == settings.lyricsOpenRouterOAuthKey) settings.lyricsOpenRouterOAuthKey = ""
        rejectedKey = settings.lyricsAiCredentials("OpenRouter").first
    }

    fun turnOn() {
        if (verifying) return
        verifying = true
        failure = null
        scope.launch {
            try {
                val preset =
                    if (useOpenRouter) checkNotNull(AiProviderPresets.find("OpenRouter")) else AiProviderPresets.keylessDefault
                completeLyricsSetup(settings, client, preset, language).fold(
                    onSuccess = { finished = true },
                    onFailure = { failure = it.lyricsTranslationFailure() },
                )
            } finally {
                verifying = false
            }
        }
    }

    AnimatedContent(finished, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "aiTranslationSetup") { done ->
        Box(
            Modifier
                .fillMaxSize()
                .verticalScrollWithDrag(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 16.dp)
                .padding(bottom = LocalSettingsPageBottomPadding.current),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(Modifier.widthIn(max = 560.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(24.dp)) {
                if (done) {
                    SetupFinished(onDone)
                } else {
                    Text(stringResource(Res.string.ai_setup_intro), style = MaterialTheme.typography.bodyLarge)
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        SetupLanguagePicker(language, languageChoices, enabled = !verifying) { language = it }
                    }
                    if (useOpenRouter && !signedIn) {
                        OpenRouterSignInSteps()
                    } else {
                        Text(
                            if (useOpenRouter) {
                                stringResource(Res.string.ai_setup_openrouter_facts, FREE_OPENROUTER_REQUESTS_PER_DAY)
                            } else {
                                stringResource(Res.string.ai_setup_free_facts, stringResource(Res.string.brand_kilo))
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        failure?.let { SetupFailure(it, useOpenRouter, onSignInAgain = ::signInAgain) }
                        SetupButton(
                            text =
                                when {
                                    verifying -> Res.string.ai_setup_checking
                                    failure != null -> Res.string.try_again
                                    else -> Res.string.ai_setup_turn_on
                                },
                            loading = verifying,
                            enabled = language.isNotBlank(),
                            onClick = ::turnOn,
                        )
                    }
                    TextButton(
                        onClick = { useOpenRouter = !useOpenRouter },
                        enabled = !verifying,
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.align(Alignment.CenterHorizontally),
                    ) {
                        Text(stringResource(if (useOpenRouter) Res.string.ai_setup_use_free else Res.string.ai_setup_use_openrouter))
                    }
                }
            }
        }
    }
}

@Composable
private fun SetupHeading(
    title: StringResource,
    text: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun SetupButton(
    text: StringResource,
    onClick: () -> Unit,
    enabled: Boolean = true,
    loading: Boolean = false,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shapes = ButtonDefaults.shapes(),
        modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
    ) {
        if (loading) {
            LoadingIndicator(Modifier.size(24.dp), color = LocalContentColor.current)
            Spacer(Modifier.width(12.dp))
        }
        Text(
            stringResource(text),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
private fun OpenRouterSignInSteps() {
    val controller = remember { OpenRouterAuthController(Settings.shared) }
    val code = remember { TextFieldState() }
    DisposableEffect(controller) { onDispose { controller.dispose() } }
    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(Res.string.ai_setup_openrouter_intro), style = MaterialTheme.typography.bodyLarge)
        listOf(
            Res.string.ai_setup_openrouter_step_open,
            Res.string.ai_setup_openrouter_step_copy,
            Res.string.ai_setup_openrouter_step_paste,
        ).forEach { Text(stringResource(it), style = MaterialTheme.typography.bodyLarge) }
        if (controller.failed) SetupError(Res.string.ai_setup_openrouter_failed)
        if (controller.awaitingCode) {
            OutlinedSecureTextField(
                state = code,
                label = { Text(stringResource(Res.string.ai_setup_openrouter_code)) },
                enabled = !controller.busy,
                modifier = Modifier.fillMaxWidth(),
            )
            SetupButton(
                text = Res.string.complete_sign_in,
                loading = controller.busy,
                enabled = code.text.isNotBlank(),
                onClick = { controller.exchange(code.text.toString()) },
            )
            TextButton(
                onClick = {
                    controller.cancel()
                    controller.start()
                },
                enabled = !controller.busy,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.align(Alignment.CenterHorizontally),
            ) { Text(stringResource(Res.string.ai_setup_openrouter_open_again)) }
        } else {
            SetupButton(text = Res.string.ai_setup_openrouter_open, loading = controller.busy, onClick = controller::start)
        }
    }
}

@Composable
private fun SetupError(text: StringResource) {
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}

@Composable
private fun SetupFailure(
    failure: LyricsTranslationFailure,
    openRouter: Boolean,
    onSignInAgain: () -> Unit,
) {
    var browserFailed by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SetupError(failure.setupMessageResource(openRouter))
        if (openRouter) {
            val (action, onClick) =
                when (failure) {
                    LyricsTranslationFailure.DATA_POLICY -> {
                        Res.string.ai_setup_privacy_settings to
                            { tryOpenUrl("https://openrouter.ai/settings/privacy") { browserFailed = !it } }
                    }

                    LyricsTranslationFailure.AUTHENTICATION -> {
                        Res.string.ai_setup_sign_in_again to onSignInAgain
                    }

                    LyricsTranslationFailure.CREDIT_LIMIT -> {
                        Res.string.ai_setup_key_limits to
                            { tryOpenUrl("https://openrouter.ai/settings/keys") { browserFailed = !it } }
                    }

                    else -> {
                        null to {}
                    }
                }
            action?.let {
                OutlinedButton(onClick = onClick, shapes = ButtonDefaults.shapes()) { Text(stringResource(it)) }
            }
        }
        if (browserFailed) SetupError(Res.string.ai_setup_browser_failed)
    }
}

@Composable
private fun SetupFinished(onDone: () -> Unit) {
    Icon(
        MetrolistIcons.Outlined.CheckCircle,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.primary,
        modifier = Modifier.size(48.dp),
    )
    SetupHeading(
        Res.string.ai_setup_finished_headline,
        stringResource(Res.string.ai_setup_finished_description, stringResource(Res.string.lyrics_show_translations)),
    )
    SetupButton(text = Res.string.done, onClick = onDone)
}

private fun LyricsTranslationFailure.setupMessageResource(openRouter: Boolean): StringResource =
    when (this) {
        LyricsTranslationFailure.MODEL_BUSY, LyricsTranslationFailure.MODEL_UNAVAILABLE -> Res.string.ai_setup_error_busy
        LyricsTranslationFailure.RATE_LIMIT, LyricsTranslationFailure.FREE_MINUTE_LIMIT -> Res.string.ai_setup_error_rate
        LyricsTranslationFailure.NETWORK, LyricsTranslationFailure.TIMEOUT -> Res.string.ai_setup_error_network
        LyricsTranslationFailure.FREE_DAILY_LIMIT if openRouter -> Res.string.ai_setup_error_daily
        LyricsTranslationFailure.DATA_POLICY if openRouter -> Res.string.ai_setup_error_privacy
        LyricsTranslationFailure.AUTHENTICATION if openRouter -> Res.string.ai_setup_error_sign_in
        LyricsTranslationFailure.CREDIT_LIMIT if openRouter -> Res.string.ai_setup_error_credit
        else -> Res.string.ai_setup_error_other
    }

@Composable
private fun SetupLanguagePicker(
    language: String,
    choices: List<SettingsChoice>,
    enabled: Boolean,
    onSelected: (String) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    var offset by remember { mutableStateOf(IntOffset.Zero) }
    val available =
        choices.filterNot { it.id == "device" || it.id == "SYSTEM" }.let { languages ->
            if (languages.any { it.id == language } ||
                language.isBlank()
            ) {
                languages
            } else {
                listOf(SettingsChoice(language, language)) + languages
            }
        }
    Box(Modifier.trackPressPosition { offset = it.round() }) {
        AiPickerRow(
            stringResource(Res.string.ai_setup_language),
            available
                .firstOrNull {
                    it.id == language
                }?.label
                .orEmpty(),
            enabled = enabled,
        ) {
            open =
                true
        }
        ExpressiveSelectionMenu(
            expanded = open,
            onDismissRequest = { open = false },
            anchorOffset = offset,
            options = available,
            selectedOption = available.firstOrNull { it.id == language },
            optionLabel = { it.label },
            onOptionSelected = { onSelected(it.id) },
        )
    }
}
