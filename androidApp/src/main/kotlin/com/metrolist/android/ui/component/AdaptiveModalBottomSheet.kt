/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(ExperimentalMaterial3Api::class)

package com.metrolist.android.ui.component

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogWindowProvider
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.LocalPlayerImmersiveMode
import com.metrolist.shared.ui.components.ModalBottomSheet
import com.metrolist.shared.ui.components.ModalSheetState
import com.metrolist.shared.ui.components.SheetHeader
import com.metrolist.shared.ui.components.rememberModalSheetState
import com.metrolist.shared.ui.theme.ComponentShapes
import com.metrolist.android.ui.component.DensityAwareDialog as Dialog

@Composable
private fun ApplyPlayerImmersiveMode() {
    val hideSystemBars = LocalPlayerImmersiveMode.current
    val view = LocalView.current

    DisposableEffect(view, hideSystemBars) {
        // Use the dialog window explicitly, including on Android versions before API 30.
        val window = (view.parent as? DialogWindowProvider)?.window ?: return@DisposableEffect onDispose {}
        val updateSystemBars =
            Runnable {
                WindowCompat.getInsetsController(window, view).apply {
                    if (hideSystemBars) {
                        systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                        hide(WindowInsetsCompat.Type.systemBars())
                    } else {
                        show(WindowInsetsCompat.Type.systemBars())
                    }
                }
            }
        updateSystemBars.run()
        view.post(updateSystemBars)
        onDispose { view.removeCallbacks(updateSystemBars) }
    }
}

/** The shared modal sheet on phones and tablets, and a focusable centered dialog on Android TV. */
@Composable
fun AdaptiveModalBottomSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    sheetState: ModalSheetState = rememberModalSheetState(SheetValue.Hidden),
    sheetMaxWidth: Dp = BottomSheetDefaults.SheetMaxWidth,
    dragHandle: @Composable (() -> Unit)? = { BottomSheetDefaults.DragHandle() },
    gesturesEnabled: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    if (LocalIsTv.current) {
        Dialog(onDismissRequest = onDismissRequest) {
            ApplyPlayerImmersiveMode()
            val initialFocusRequester = remember { FocusRequester() }
            LaunchedEffect(Unit) {
                withFrameNanos { }
                withFrameNanos { }
                initialFocusRequester.requestFocus()
            }
            Surface(
                modifier =
                    modifier
                        .ignoreHeldActivationRelease()
                        .fillMaxWidth()
                        .widthIn(max = sheetMaxWidth)
                        .heightIn(max = 640.dp),
                shape = ComponentShapes.MenuExteriorShape,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
            ) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .focusRequester(initialFocusRequester)
                            .focusGroup()
                            .focusRestorer()
                            .padding(24.dp),
                    content = content,
                )
            }
        }
    } else {
        ModalBottomSheet(
            onDismissRequest = onDismissRequest,
            modifier = modifier.ignoreHeldActivationRelease(),
            sheetState = sheetState,
            sheetMaxWidth = sheetMaxWidth,
            dragHandle = dragHandle,
            gesturesEnabled = gesturesEnabled,
            content = {
                ApplyPlayerImmersiveMode()
                content()
            },
        )
    }
}

/**
 * A full-height sheet for a multi-step task, such as choosing playlists to import. It opens expanded and only
 * closes through [onDismissRequest] from its own buttons, Back or the scrim, so a drag cannot discard the task.
 */
@Composable
fun TaskBottomSheet(
    title: String,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    header: @Composable ColumnScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    AdaptiveModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = rememberModalSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded)),
        dragHandle = null,
        gesturesEnabled = false,
    ) {
        Column(modifier = modifier.fillMaxWidth().fillMaxHeight()) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                SheetHeader(title = title, supportingText = supportingText)
                header()
            }
            content()
        }
    }
}

/**
 * Long-pressing OK opens menus while the key is still held. Its repeats and release belong to that long press,
 * so they must not activate the menu's first item; a fresh press inside the menu works normally.
 */
@Composable
private fun Modifier.ignoreHeldActivationRelease(): Modifier {
    val pressStarted = remember { BooleanArray(1) }
    return onPreviewKeyEvent { event ->
        val key = event.key
        if (key != Key.DirectionCenter && key != Key.Enter && key != Key.NumPadEnter) return@onPreviewKeyEvent false
        when (event.type) {
            KeyEventType.KeyDown -> {
                if (event.nativeKeyEvent.repeatCount == 0) pressStarted[0] = true
                !pressStarted[0]
            }

            KeyEventType.KeyUp -> {
                !pressStarted[0]
            }

            else -> {
                false
            }
        }
    }
}
