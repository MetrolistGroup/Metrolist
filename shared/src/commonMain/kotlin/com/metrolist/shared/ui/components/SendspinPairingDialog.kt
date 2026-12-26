package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.metrolist.shared.cast.sendspin.SendspinPairing
import com.metrolist.shared.cast.sendspin.SendspinPrompt
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.copied
import com.metrolist.shared.generated.resources.copy
import com.metrolist.shared.generated.resources.device_connect_pair_code_accessibility
import com.metrolist.shared.generated.resources.ok
import com.metrolist.shared.generated.resources.sendspin_choose_input
import com.metrolist.shared.generated.resources.sendspin_choose_input_title
import com.metrolist.shared.generated.resources.sendspin_code
import com.metrolist.shared.generated.resources.sendspin_confirm_on_speaker
import com.metrolist.shared.generated.resources.sendspin_enter_code
import com.metrolist.shared.generated.resources.sendspin_enter_printed_code
import com.metrolist.shared.generated.resources.sendspin_enter_token
import com.metrolist.shared.generated.resources.sendspin_pair_title
import com.metrolist.shared.generated.resources.sendspin_rejected
import com.metrolist.shared.generated.resources.sendspin_show_code
import com.metrolist.shared.generated.resources.sendspin_show_token
import com.metrolist.shared.generated.resources.sendspin_speaker_message
import com.metrolist.shared.generated.resources.sendspin_token
import com.metrolist.shared.ui.utils.setText
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

/** Shows what a connecting Sendspin device needs from the user. Every app window hosts it once. */
@Composable
fun SendspinPairingHost() {
    val current by SendspinPairing.prompt.collectAsState()
    when (val prompt = current) {
        null -> {
            Unit
        }

        is SendspinPrompt.WaitForSpeaker -> {
            PairingDialog(prompt.deviceName) {
                CircularProgressIndicator()
                Text(stringResource(Res.string.sendspin_confirm_on_speaker))
                prompt.message?.let { Text(stringResource(Res.string.sendspin_speaker_message, it)) }
            }
        }

        is SendspinPrompt.EnterCode -> {
            EntryDialog(
                prompt = prompt,
                message =
                    stringResource(if (prompt.isPrinted) Res.string.sendspin_enter_printed_code else Res.string.sendspin_enter_code),
                label = stringResource(Res.string.sendspin_code),
                wasRejected = prompt.wasRejected,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.NumberPassword),
                // Codes are printed in groups, so a pasted one may contain separators.
                parse = { text -> text.filter(Char::isDigit).takeIf { it.length == prompt.digits } },
            )
        }

        is SendspinPrompt.EnterToken -> {
            EntryDialog(
                prompt = prompt,
                message = stringResource(Res.string.sendspin_enter_token),
                label = stringResource(Res.string.sendspin_token),
                wasRejected = prompt.wasRejected,
                keyboardOptions =
                    KeyboardOptions(
                        capitalization = KeyboardCapitalization.Characters,
                        autoCorrectEnabled = false,
                        keyboardType = KeyboardType.Password,
                    ),
                parse = { text -> text.trim().takeIf(String::isNotEmpty) },
            )
        }

        is SendspinPrompt.ShowCode -> {
            ShowCodeDialog(prompt)
        }

        is SendspinPrompt.ChooseInput -> {
            AlertDialog(
                onDismissRequest = SendspinPairing::cancel,
                title = { Text(stringResource(Res.string.sendspin_choose_input_title, prompt.deviceName)) },
                text = { Text(stringResource(Res.string.sendspin_choose_input, prompt.deviceName)) },
                confirmButton = { TextButton(onClick = SendspinPairing::cancel) { Text(stringResource(Res.string.ok)) } },
            )
        }
    }
}

@Composable
private fun PairingDialog(
    deviceName: String,
    confirmButton: @Composable () -> Unit = {},
    content: @Composable () -> Unit,
) {
    AlertDialog(
        // A tap beside the dialog must not throw away a pairing that is waiting for another device.
        onDismissRequest = {},
        title = { Text(stringResource(Res.string.sendspin_pair_title, deviceName)) },
        text = { Column(verticalArrangement = Arrangement.spacedBy(12.dp)) { content() } },
        confirmButton = confirmButton,
        dismissButton = { TextButton(onClick = SendspinPairing::cancel) { Text(stringResource(Res.string.cancel)) } },
    )
}

@Composable
private fun EntryDialog(
    prompt: SendspinPrompt,
    message: String,
    label: String,
    wasRejected: Boolean,
    keyboardOptions: KeyboardOptions,
    parse: (String) -> String?,
) {
    val entry = remember(prompt) { TextFieldState() }
    val answer = parse(entry.text.toString())
    val focus = remember { FocusRequester() }
    LaunchedEffect(focus) { focus.requestFocus() }
    PairingDialog(
        deviceName = prompt.deviceName,
        confirmButton = {
            TextButton(enabled = answer != null, onClick = { answer?.let(SendspinPairing::submit) }) {
                Text(stringResource(Res.string.ok))
            }
        },
    ) {
        Text(message)
        OutlinedTextField(
            state = entry,
            label = { Text(label) },
            supportingText = if (wasRejected) ({ Text(stringResource(Res.string.sendspin_rejected)) }) else null,
            isError = wasRejected,
            lineLimits = TextFieldLineLimits.SingleLine,
            // Without an action, Enter on a physical keyboard does nothing.
            keyboardOptions = keyboardOptions.copy(imeAction = ImeAction.Done),
            onKeyboardAction = { answer?.let(SendspinPairing::submit) },
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
        )
    }
}

@Composable
private fun ShowCodeDialog(prompt: SendspinPrompt.ShowCode) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var isCopied by remember { mutableStateOf(false) }
    val code = prompt.code
    PairingDialog(
        deviceName = prompt.deviceName,
        confirmButton = {
            if (code == null) {
                TextButton(
                    onClick = {
                        scope.launch {
                            clipboard.setText(prompt.token)
                            isCopied = true
                        }
                    },
                ) { Text(stringResource(if (isCopied) Res.string.copied else Res.string.copy)) }
            }
        },
    ) {
        if (code == null) {
            Text(stringResource(Res.string.sendspin_show_token, prompt.deviceName))
            SelectionContainer { Text(prompt.token, fontFamily = FontFamily.Monospace) }
        } else {
            Text(stringResource(Res.string.sendspin_show_code, prompt.deviceName))
            val description = stringResource(Res.string.device_connect_pair_code_accessibility, code.toList().joinToString(" "))
            Text(
                code.chunked(3).joinToString("-"),
                style = MaterialTheme.typography.displaySmall,
                modifier = Modifier.clearAndSetSemantics { contentDescription = description },
            )
        }
    }
}
