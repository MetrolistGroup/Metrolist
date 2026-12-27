@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.crash

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.metrolist.shared.crash.CrashReport
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.crash_close
import com.metrolist.shared.generated.resources.crash_copy_link
import com.metrolist.shared.generated.resources.crash_copy_logs
import com.metrolist.shared.generated.resources.crash_log
import com.metrolist.shared.generated.resources.crash_logs
import com.metrolist.shared.generated.resources.crash_no_log
import com.metrolist.shared.generated.resources.crash_paste_id
import com.metrolist.shared.generated.resources.crash_paste_url
import com.metrolist.shared.generated.resources.crash_share_link
import com.metrolist.shared.generated.resources.crash_title
import com.metrolist.shared.generated.resources.crash_updates_available
import com.metrolist.shared.generated.resources.crash_updates_checking
import com.metrolist.shared.generated.resources.crash_updates_error
import com.metrolist.shared.generated.resources.crash_updates_nightly_hint
import com.metrolist.shared.generated.resources.crash_updates_no_updates
import com.metrolist.shared.generated.resources.crash_updates_release_hint
import com.metrolist.shared.generated.resources.crash_upload
import com.metrolist.shared.generated.resources.crash_upload_disclosure
import com.metrolist.shared.generated.resources.crash_upload_failed
import com.metrolist.shared.generated.resources.crash_upload_failed_hint
import com.metrolist.shared.generated.resources.crash_uploaded
import com.metrolist.shared.generated.resources.crash_uploading
import com.metrolist.shared.ui.components.CollapsingTopAppBar
import com.metrolist.shared.ui.components.ContainedLoadingIndicator
import com.metrolist.shared.ui.components.materialFocusOutline
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.tv.RequestTvFocus
import com.metrolist.shared.ui.utils.setText
import com.metrolist.shared.ui.utils.smoothWheelScroll
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

sealed interface CrashUpdate {
    data object Checking : CrashUpdate

    data object UpToDate : CrashUpdate

    data object Failed : CrashUpdate

    /** [version] is null for the nightly, which has no version of its own. [busy] replaces the action while it runs. */
    data class Available(
        val version: String?,
        val busy: Boolean = false,
    ) : CrashUpdate
}

sealed interface CrashUpload {
    data object Idle : CrashUpload

    data object Uploading : CrashUpload

    data object Failed : CrashUpload

    data class Uploaded(
        val id: String,
        val url: String,
    ) : CrashUpload
}

/** The update row. [onDetails] opens the update page where the host has one. */
class CrashUpdateActions(
    val state: CrashUpdate,
    val label: String,
    val onUpdate: () -> Unit,
    val onDetails: (() -> Unit)? = null,
)

class CrashUploadActions(
    val state: CrashUpload,
    val onUpload: () -> Unit,
)

/**
 * The screen shown after a crash. It must stay independent of settings, the database and dependency injection,
 * because any of them can be the reason for the crash.
 */
@Composable
fun CrashScreen(
    report: CrashReport?,
    description: String,
    continueLabel: String,
    shareLabel: String,
    onContinue: () -> Unit,
    onShare: (String) -> Unit,
    shareIcon: ImageVector = MetrolistIcons.Outlined.Share,
    onClose: (() -> Unit)? = null,
    onLogs: (() -> Unit)? = null,
    update: CrashUpdateActions? = null,
    upload: CrashUploadActions? = null,
) {
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    val uploaded = upload?.state as? CrashUpload.Uploaded
    val log = report?.let { crashLogText(it, uploaded) }
    val copy = { text: String -> scope.launch { clipboard.setText(text) } }
    val onCopyLog: (() -> Unit)? = log?.let { { copy(it) } }
    val onShareLog: (() -> Unit)? = log?.let { { onShare(uploaded?.url ?: it) } }
    val currentShareLabel = if (uploaded == null) shareLabel else stringResource(Res.string.crash_share_link)
    CrashScreenshotHint(onCopyLog, onShareLog, currentShareLabel)

    val title = stringResource(Res.string.crash_title)
    val updateRows = listOfNotNull(update?.let { crashUpdateRow(it) })
    val detailRows = report?.let { crashDetailRows(it) }.orEmpty()
    val uploadRow = if (upload == null || report == null) null else crashUploadRow(upload, onCopyLink = { copy(it) })
    val logText = log ?: stringResource(Res.string.crash_no_log)
    val pageScroll = rememberScrollState()
    val continueFocus = remember { FocusRequester() }
    RequestTvFocus(continueFocus)

    // A Surface, because recovery hosts draw no background of their own.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints {
            if (maxWidth >= CrashTwoPaneWidth) {
                val hasBar = onClose != null || onLogs != null
                Scaffold(
                    contentWindowInsets = WindowInsets.safeDrawing,
                    topBar = {
                        if (hasBar) {
                            TopAppBar(
                                title = { Text(title) },
                                navigationIcon = { CrashCloseButton(onClose) },
                                actions = { CrashLogsButton(onLogs) },
                                colors = crashTopBarColors(),
                            )
                        }
                    },
                ) { padding ->
                    Row(
                        Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .padding(start = 24.dp, top = if (hasBar) 8.dp else 24.dp, end = 24.dp, bottom = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        Column(Modifier.width(CrashSidePaneWidth), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                            Column(
                                Modifier.weight(1f).smoothWheelScroll(pageScroll, Orientation.Vertical).verticalScroll(pageScroll),
                                verticalArrangement = Arrangement.spacedBy(16.dp),
                            ) {
                                if (!hasBar) {
                                    Text(
                                        title,
                                        style = MaterialTheme.typography.headlineLarge,
                                        modifier = Modifier.semantics { heading() },
                                    )
                                }
                                CrashDescription(description)
                                CrashRowGroup(updateRows)
                                CrashRowGroup(detailRows)
                                CrashRowGroup(listOfNotNull(uploadRow))
                            }
                            CrashButton(continueLabel, onContinue, Modifier.fillMaxWidth().focusRequester(continueFocus))
                        }
                        CrashLogPane(logText, onCopyLog, onShareLog, currentShareLabel, shareIcon, Modifier.weight(1f))
                    }
                }
            } else {
                val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
                Scaffold(
                    modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
                    contentWindowInsets = WindowInsets.safeDrawing,
                    topBar = {
                        CollapsingTopAppBar(
                            title = title,
                            navigationIcon = { CrashCloseButton(onClose) },
                            actions = { CrashLogsButton(onLogs) },
                            colors = crashTopBarColors(),
                            scrollBehavior = scrollBehavior,
                        )
                    },
                    bottomBar = {
                        CrashBottomBar {
                            if (onShareLog != null) {
                                CrashButton(
                                    currentShareLabel,
                                    onShareLog,
                                    Modifier.weight(1f),
                                    icon = shareIcon,
                                    tonal = true,
                                )
                            }
                            CrashButton(continueLabel, onContinue, Modifier.weight(1f).focusRequester(continueFocus))
                        }
                    },
                ) { padding ->
                    Column(
                        Modifier
                            .fillMaxSize()
                            .padding(padding)
                            .smoothWheelScroll(pageScroll, Orientation.Vertical)
                            .verticalScroll(pageScroll)
                            .padding(horizontal = 16.dp)
                            .padding(bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(20.dp),
                    ) {
                        CrashDescription(description)
                        CrashRowGroup(updateRows)
                        CrashRowGroup(detailRows)
                        CrashRowGroup(
                            listOfNotNull(
                                onCopyLog?.let {
                                    CrashRowItem(
                                        title = stringResource(Res.string.crash_copy_logs),
                                        icon = MetrolistIcons.Outlined.ContentCopy,
                                        onClick = it,
                                    )
                                },
                                uploadRow,
                            ),
                        )
                        CrashLogSection(logText, pageScroll)
                    }
                }
            }
        }
    }
}

/** The uploaded link leads the log, so a screenshot or copy of the log still carries it. */
@Composable
private fun crashLogText(
    report: CrashReport,
    uploaded: CrashUpload.Uploaded?,
): String {
    val text = remember(report) { report.text }
    if (uploaded == null) return text
    return "${stringResource(Res.string.crash_paste_id, uploaded.id)}\n${stringResource(Res.string.crash_paste_url, uploaded.url)}\n\n$text"
}

@Composable
private fun CrashDescription(text: String) {
    Text(text, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun crashUpdateRow(update: CrashUpdateActions): CrashRowItem {
    val icon = MetrolistIcons.Outlined.Update
    return when (val state = update.state) {
        CrashUpdate.Checking -> {
            CrashRowItem(stringResource(Res.string.crash_updates_checking), icon = icon, announceChanges = true, onClick = update.onDetails)
        }

        CrashUpdate.UpToDate -> {
            CrashRowItem(
                stringResource(Res.string.crash_updates_no_updates),
                icon = icon,
                announceChanges = true,
                onClick = update.onDetails,
            )
        }

        CrashUpdate.Failed -> {
            CrashRowItem(stringResource(Res.string.crash_updates_error), icon = icon, announceChanges = true, onClick = update.onDetails)
        }

        is CrashUpdate.Available -> {
            CrashRowItem(
                title = stringResource(Res.string.crash_updates_available),
                description =
                    if (state.version == null) {
                        stringResource(Res.string.crash_updates_nightly_hint)
                    } else {
                        stringResource(Res.string.crash_updates_release_hint, state.version)
                    },
                icon = icon,
                tone = CrashRowTone.HIGHLIGHT,
                announceChanges = true,
                trailing = {
                    if (state.busy) {
                        ContainedLoadingIndicator(Modifier.size(32.dp), label = stringResource(Res.string.crash_updates_available))
                    } else {
                        Button(
                            onClick = update.onUpdate,
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.materialFocusOutline(ButtonDefaults.shape),
                        ) { Text(update.label) }
                    }
                },
                onClick = update.onDetails,
            )
        }
    }
}

@Composable
private fun crashUploadRow(
    upload: CrashUploadActions,
    onCopyLink: (String) -> Unit,
): CrashRowItem =
    when (val state = upload.state) {
        CrashUpload.Idle -> {
            CrashRowItem(
                title = stringResource(Res.string.crash_upload),
                description = stringResource(Res.string.crash_upload_disclosure),
                icon = MetrolistIcons.Outlined.CloudUpload,
                announceChanges = true,
                onClick = upload.onUpload,
            )
        }

        CrashUpload.Uploading -> {
            val label = stringResource(Res.string.crash_uploading)
            CrashRowItem(
                title = label,
                leading = { ContainedLoadingIndicator(Modifier.size(24.dp), label = label) },
                announceChanges = true,
            )
        }

        CrashUpload.Failed -> {
            CrashRowItem(
                title = stringResource(Res.string.crash_upload_failed),
                description = stringResource(Res.string.crash_upload_failed_hint),
                icon = MetrolistIcons.Outlined.Warning,
                announceChanges = true,
                onClick = upload.onUpload,
            )
        }

        is CrashUpload.Uploaded -> {
            CrashRowItem(
                title = stringResource(Res.string.crash_uploaded),
                description = state.url,
                icon = MetrolistIcons.Outlined.Link,
                singleLine = true,
                announceChanges = true,
                trailing = {
                    Icon(
                        MetrolistIcons.Outlined.ContentCopy,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                },
                onClickLabel = stringResource(Res.string.crash_copy_link),
                onClick = { onCopyLink(state.url) },
            )
        }
    }

@Composable
internal fun crashTopBarColors(): TopAppBarColors =
    TopAppBarDefaults.topAppBarColors(
        containerColor = MaterialTheme.colorScheme.surface,
        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
    )

@Composable
private fun CrashCloseButton(onClose: (() -> Unit)?) {
    if (onClose != null) CrashIconButton(MetrolistIcons.Outlined.Close, stringResource(Res.string.crash_close), onClose)
}

@Composable
private fun CrashLogsButton(onLogs: (() -> Unit)?) {
    if (onLogs != null) CrashIconButton(MetrolistIcons.Outlined.History, stringResource(Res.string.crash_logs), onLogs)
}

@Composable
internal fun CrashIconButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    IconButton(onClick, shapes = IconButtonDefaults.shapes(), modifier = Modifier.materialFocusOutline(IconButtonDefaults.standardShape)) {
        Icon(icon, contentDescription = label)
    }
}

/** Actions that stay on screen while the log scrolls. */
@Composable
internal fun CrashBottomBar(content: @Composable RowScope.() -> Unit) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            content = content,
        )
    }
}

@Composable
internal fun CrashLogSection(
    text: String,
    pageScroll: ScrollState,
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CrashHeading(stringResource(Res.string.crash_log))
        CrashLogCard(text, pageScroll)
    }
}

/** The log filling a pane of its own, with its actions underneath. */
@Composable
internal fun CrashLogPane(
    text: String,
    onCopy: (() -> Unit)?,
    onShare: (() -> Unit)?,
    shareLabel: String,
    shareIcon: ImageVector,
    modifier: Modifier = Modifier,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        CrashLogCard(text, rememberScrollState(), Modifier.weight(1f), fillsPane = true)
        Row(
            Modifier.align(Alignment.End),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onCopy != null) {
                CrashButton(stringResource(Res.string.crash_copy_logs), onCopy, icon = MetrolistIcons.Outlined.ContentCopy, tonal = true)
            }
            if (onShare != null) {
                CrashButton(shareLabel, onShare, icon = shareIcon, tonal = true)
            }
        }
    }
}
