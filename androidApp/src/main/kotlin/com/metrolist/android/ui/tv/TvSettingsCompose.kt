package com.metrolist.android.ui.tv

import android.app.Dialog
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import com.metrolist.android.R
import com.metrolist.android.playback.AndroidPlaybackController
import com.metrolist.android.playback.LocalPlayerConnection
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.ui.screens.rememberAndroidSettingsHost
import com.metrolist.android.ui.theme.MetrolistTheme
import com.metrolist.shared.playback.LocalPlayerSession
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.settings.LocalSettingsPageBottomPadding
import com.metrolist.shared.ui.settings.LocalSettingsPageHasTopBar
import com.metrolist.shared.ui.settings.SettingsPageId
import com.metrolist.shared.ui.settings.rememberMetrolistSettingsRegistry
import com.metrolist.shared.ui.settings.withSharedPages
import org.koin.compose.koinInject

/**
 * Compose pieces of the TV settings. The settings registry and host exist only as composables, so
 * [createTvSettingsRegistryView] runs them in a hidden view and publishes the result as a [TvSettingsModel]. The
 * dialogs host the existing Compose content of settings the XML rows cannot edit: custom rows and whole pages.
 */
internal fun createTvSettingsRegistryView(
    activity: FragmentActivity,
    revision: State<Int>,
    onModel: (TvSettingsModel) -> Unit,
): ComposeView =
    ComposeView(activity).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        isFocusable = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        setContent {
            TvComposeScope(activity) {
                val host = rememberAndroidSettingsHost(onNavigateBack = {}, onNavigateToDownloads = {}).withSharedPages()
                val registry = rememberMetrolistSettingsRegistry(host, revision.value).forTv()
                SideEffect { onModel(TvSettingsModel(registry, host)) }
            }
        }
    }

/** Shows one custom row, such as a colour picker or an inline slider, in a dialog. */
internal fun showTvCustomItemDialog(
    activity: FragmentActivity,
    model: State<TvSettingsModel?>,
    pageId: SettingsPageId,
    itemKey: String,
    onChanged: () -> Unit,
    onDismiss: () -> Unit,
): Dialog =
    showComposeDialog(activity, fullscreen = false, onDismiss = onDismiss) {
        // Read the item from the latest model, so content that depends on the setting value stays current.
        val item = model.value?.item(pageId, itemKey)
        LaunchedEffect(item == null) { if (item == null) dismiss() }
        if (item != null) {
            Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Column(Modifier.padding(24.dp)) {
                    Text(item.title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.padding(bottom = 16.dp))
                    item.customContent?.invoke(onChanged)
                }
            }
        }
    }

/** Shows a page of Compose content, such as storage or backup, full screen. */
internal fun showTvCustomPageDialog(
    activity: FragmentActivity,
    model: State<TvSettingsModel?>,
    pageId: SettingsPageId,
    onDismiss: () -> Unit,
): Dialog =
    showComposeDialog(activity, fullscreen = true, onDismiss = onDismiss) {
        var stack by remember { mutableStateOf(listOf(pageId)) }
        val current = stack.last()
        val latest = model.value
        BackHandler(enabled = stack.size > 1) { stack = stack.dropLast(1) }
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
            Column(Modifier.fillMaxSize().padding(horizontal = 48.dp, vertical = 27.dp)) {
                Text(
                    latest
                        ?.registry
                        ?.get(current)
                        ?.title
                        .orEmpty(),
                    style = MaterialTheme.typography.headlineMedium,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    if (latest != null) {
                        CompositionLocalProvider(
                            LocalSettingsPageBottomPadding provides 0.dp,
                            LocalSettingsPageHasTopBar provides true,
                        ) {
                            latest.host.pageContent(
                                current,
                                { if (stack.size > 1) stack = stack.dropLast(1) else dismiss() },
                                { destination ->
                                    if (destination in latest.host.externalPages) {
                                        latest.host.onOpenPage(destination)
                                    } else if (latest.registry[destination]?.custom == true) {
                                        stack = stack + destination
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

private class ComposeDialogScope(
    private val dialog: Dialog,
) {
    fun dismiss() = dialog.dismiss()
}

private fun showComposeDialog(
    activity: FragmentActivity,
    fullscreen: Boolean,
    onDismiss: () -> Unit,
    content: @Composable ComposeDialogScope.() -> Unit,
): Dialog {
    // ComponentDialog gives the content a lifecycle, saved state and a back dispatcher, so BackHandler and
    // Back dismiss work the same as in an activity.
    val dialog =
        ComponentDialog(activity, if (fullscreen) R.style.Theme_Metrolist_Tv_FullscreenDialog else R.style.Theme_Metrolist_Tv_Dialog)
    val scope = ComposeDialogScope(dialog)
    val view =
        ComposeView(activity).apply {
            setContent { TvComposeScope(activity) { scope.content() } }
        }
    dialog.setContentView(view)
    dialog.window?.setLayout(
        if (fullscreen) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT,
        if (fullscreen) ViewGroup.LayoutParams.MATCH_PARENT else ViewGroup.LayoutParams.WRAP_CONTENT,
    )
    dialog.setOnDismissListener { onDismiss() }
    dialog.setOnShowListener { view.requestFocus() }
    dialog.show()
    return dialog
}

/** The theme and composition locals the phone gets from `MetrolistApp`, limited to what the settings content reads. */
@Composable
private fun TvComposeScope(
    activity: FragmentActivity,
    content: @Composable () -> Unit,
) {
    val playerConnection: PlayerConnection = koinInject()
    val scope = rememberCoroutineScope()
    val playbackController = remember(playerConnection) { AndroidPlaybackController(playerConnection, scope) }
    CompositionLocalProvider(
        LocalIsTv provides true,
        // Settings pages look up view models here. Pages that need their own store provide one themselves.
        LocalViewModelStoreOwner provides activity,
        LocalPlayerConnection provides playerConnection,
        LocalPlayerSession provides playerConnection,
        LocalPlaybackController provides playbackController,
    ) {
        MetrolistTheme(darkTheme = true, dynamicColor = false, content = content)
    }
}
