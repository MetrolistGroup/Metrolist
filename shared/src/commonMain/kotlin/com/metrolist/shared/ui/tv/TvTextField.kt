package com.metrolist.shared.ui.tv

import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import com.metrolist.shared.ui.LocalIsTv

/** On TV, the arrow keys leave this field and the keyboard opens only when OK is pressed. */
@Composable
fun TvTextField(
    state: TextFieldState,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    lineLimits: TextFieldLineLimits = TextFieldLineLimits.SingleLine,
) {
    val isTv = LocalIsTv.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    var tvKeyboardRequested by remember { mutableStateOf(false) }
    OutlinedTextField(
        state = state,
        enabled = enabled,
        label = { Text(label) },
        lineLimits = lineLimits,
        keyboardOptions = KeyboardOptions(showKeyboardOnFocus = !isTv || tvKeyboardRequested),
        modifier =
            modifier.onFocusChanged { if (!it.isFocused) tvKeyboardRequested = false }.onPreviewKeyEvent { event ->
                if (!isTv) return@onPreviewKeyEvent false
                when (event.key) {
                    Key.DirectionCenter, Key.Enter -> {
                        if (event.type == KeyEventType.KeyUp) {
                            tvKeyboardRequested = true
                            keyboardController?.show()
                        }
                        true
                    }

                    Key.DirectionDown, Key.DirectionRight, Key.DirectionUp, Key.DirectionLeft -> {
                        if (event.type == KeyEventType.KeyDown) {
                            keyboardController?.hide()
                            focusManager.moveFocus(
                                if (event.key == Key.DirectionDown || event.key == Key.DirectionRight) {
                                    FocusDirection.Next
                                } else {
                                    FocusDirection.Previous
                                },
                            )
                        }
                        true
                    }

                    else -> {
                        false
                    }
                }
            },
    )
}
