@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.crash

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.metrolist.shared.crash.CrashLogsState
import com.metrolist.shared.crash.CrashReport
import com.metrolist.shared.crash.CrashStore
import com.metrolist.shared.crash.summary
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.crash_back
import com.metrolist.shared.generated.resources.crash_cancel
import com.metrolist.shared.generated.resources.crash_clear
import com.metrolist.shared.generated.resources.crash_clear_description
import com.metrolist.shared.generated.resources.crash_clear_title
import com.metrolist.shared.generated.resources.crash_copy_logs
import com.metrolist.shared.generated.resources.crash_delete
import com.metrolist.shared.generated.resources.crash_logs
import com.metrolist.shared.generated.resources.crash_logs_empty
import com.metrolist.shared.generated.resources.crash_logs_empty_description
import com.metrolist.shared.generated.resources.crash_share_logs
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.CollapsingTopAppBar
import com.metrolist.shared.ui.components.PopupVisibility
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.NavigationBackHandler
import com.metrolist.shared.ui.utils.DragScrollableColumn
import com.metrolist.shared.ui.utils.setText
import com.metrolist.shared.ui.utils.smoothWheelScroll
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@Composable
fun CrashLogsScreen(
    store: CrashStore,
    onClose: () -> Unit,
    onShare: (String) -> Unit,
    shareLabel: String = stringResource(Res.string.crash_share_logs),
    shareIcon: ImageVector = MetrolistIcons.Outlined.Share,
) {
    // Hosts pass a new store object on every recomposition, so it must not be a key.
    val state = remember { CrashLogsState(store) }
    val loadedReports by state.reports.collectAsState()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    LaunchedEffect(state) { state.load() }

    val reports = loadedReports.orEmpty()
    val selected = reports.firstOrNull { it.id == selectedId }
    val copy = { report: CrashReport ->
        val _ = scope.launch { clipboard.setText(report.text) }
    }
    val share = { report: CrashReport -> onShare(report.text) }
    val hinted = selected ?: reports.firstOrNull()
    CrashScreenshotHint(hinted?.let { { copy(it) } }, hinted?.let { { share(it) } }, shareLabel)

    val _ = NavigationBackHandler(onBack = onClose)
    // The Android and iOS hosts draw no background, so without a Surface the text falls back to black.
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints {
            if (maxWidth >= CrashTwoPaneWidth) {
                Scaffold(
                    contentWindowInsets = WindowInsets.safeDrawing,
                    topBar = {
                        TopAppBar(
                            title = { Text(stringResource(Res.string.crash_logs)) },
                            navigationIcon = { CrashBackButton(onClose) },
                            actions = { ClearCrashLogsButton(visible = reports.isNotEmpty()) { confirmClear = true } },
                            colors = crashTopBarColors(),
                        )
                    },
                ) { padding ->
                    if (hinted == null) {
                        if (loadedReports != null) EmptyCrashLogs(Modifier.padding(padding))
                        return@Scaffold
                    }
                    Row(
                        Modifier.fillMaxSize().padding(padding).padding(horizontal = 24.dp),
                        horizontalArrangement = Arrangement.spacedBy(24.dp),
                    ) {
                        CrashLogList(
                            reports,
                            listState,
                            selectedId = hinted.id,
                            contentPadding = PaddingValues(bottom = 24.dp),
                            onSelect = { selectedId = it.id },
                            modifier = Modifier.width(CrashSidePaneWidth),
                        )
                        CrashLogPane(
                            hinted.text,
                            onCopy = { copy(hinted) },
                            onShare = { share(hinted) },
                            shareLabel = shareLabel,
                            shareIcon = shareIcon,
                            modifier = Modifier.weight(1f).padding(bottom = 24.dp),
                        )
                    }
                }
            } else {
                val fade = MaterialTheme.motionScheme.fastEffectsSpec<Float>()
                AnimatedContent(selected, transitionSpec = { fadeIn(fade) togetherWith fadeOut(fade) }) { report ->
                    if (report != null) {
                        CrashLogDetail(
                            report,
                            shareLabel,
                            shareIcon,
                            onBack = { selectedId = null },
                            onCopy = { copy(report) },
                            onShare = { share(report) },
                        )
                        return@AnimatedContent
                    }
                    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
                    Scaffold(
                        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
                        contentWindowInsets = WindowInsets.safeDrawing,
                        topBar = {
                            CollapsingTopAppBar(
                                title = stringResource(Res.string.crash_logs),
                                navigationIcon = { CrashBackButton(onClose) },
                                actions = { ClearCrashLogsButton(visible = reports.isNotEmpty()) { confirmClear = true } },
                                colors = crashTopBarColors(),
                                scrollBehavior = scrollBehavior,
                            )
                        },
                    ) { padding ->
                        if (reports.isEmpty()) {
                            if (loadedReports != null) EmptyCrashLogs(Modifier.padding(padding))
                            return@Scaffold
                        }
                        CrashLogList(
                            reports,
                            listState,
                            selectedId = null,
                            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
                            onSelect = { selectedId = it.id },
                            modifier = Modifier.fillMaxSize().padding(padding),
                        )
                    }
                }
            }
        }
    }
    PopupVisibility(confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(Res.string.crash_clear_title)) },
            text = { Text(stringResource(Res.string.crash_clear_description)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        selectedId = null
                        scope.launch { state.clear() }
                    },
                    shapes = ButtonDefaults.shapes(),
                ) { Text(stringResource(Res.string.crash_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.crash_cancel))
                }
            },
        )
    }
}

@Composable
private fun CrashLogList(
    reports: List<CrashReport>,
    listState: LazyListState,
    selectedId: String?,
    contentPadding: PaddingValues,
    onSelect: (CrashReport) -> Unit,
    modifier: Modifier = Modifier,
) {
    val versions = remember(reports) { reports.groupBy(CrashReport::version).entries.toList() }
    DragScrollableColumn(
        modifier = modifier,
        state = listState,
        contentPadding = contentPadding,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        versions.forEachIndexed { group, (version, entries) ->
            item(key = "version-$version") {
                CrashHeading(version, Modifier.padding(top = if (group == 0) 0.dp else 16.dp, bottom = 8.dp))
            }
            itemsIndexed(entries, key = { _, report -> report.id }) { index, report ->
                CrashRow(
                    CrashRowItem(
                        title = remember(report) { report.summary().error },
                        description = crashTimeLabel(report.timestamp),
                        tone = if (report.id == selectedId) CrashRowTone.HIGHLIGHT else CrashRowTone.NEUTRAL,
                        singleLine = true,
                        trailing =
                            if (selectedId == null) {
                                { Icon(MetrolistIcons.Outlined.ChevronRight, null, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
                            } else {
                                null
                            },
                        onClick = { onSelect(report) },
                    ),
                    isFirst = index == 0,
                    isLast = index == entries.lastIndex,
                )
            }
        }
    }
}

@Composable
private fun CrashLogDetail(
    report: CrashReport,
    shareLabel: String,
    shareIcon: ImageVector,
    onBack: () -> Unit,
    onCopy: () -> Unit,
    onShare: () -> Unit,
) {
    val _ = NavigationBackHandler(onBack = onBack)
    val scrollBehavior = TopAppBarDefaults.pinnedScrollBehavior()
    val pageScroll = rememberScrollState()
    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            TopAppBar(
                title = { Text(crashTimeLabel(report.timestamp)) },
                navigationIcon = { CrashBackButton(onBack) },
                colors = crashTopBarColors(),
                scrollBehavior = scrollBehavior,
            )
        },
        bottomBar = {
            CrashBottomBar {
                CrashButton(
                    stringResource(Res.string.crash_copy_logs),
                    onCopy,
                    Modifier.weight(1f),
                    icon = MetrolistIcons.Outlined.ContentCopy,
                    tonal = true,
                )
                CrashButton(shareLabel, onShare, Modifier.weight(1f), icon = shareIcon)
            }
        },
    ) { padding ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .smoothWheelScroll(pageScroll, Orientation.Vertical)
                .verticalScroll(pageScroll)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            CrashRowGroup(crashDetailRows(report))
            CrashLogSection(remember(report) { report.text }, pageScroll)
        }
    }
}

@Composable
private fun EmptyCrashLogs(modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(Res.string.crash_logs_empty), style = MaterialTheme.typography.titleMedium)
            Text(
                stringResource(Res.string.crash_logs_empty_description),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun CrashBackButton(onBack: () -> Unit) {
    CrashIconButton(MetrolistIcons.AutoMirrored.Filled.ArrowBack, stringResource(Res.string.crash_back), onBack)
}

@Composable
private fun ClearCrashLogsButton(
    visible: Boolean,
    onClear: () -> Unit,
) {
    if (visible) CrashIconButton(MetrolistIcons.Outlined.Delete, stringResource(Res.string.crash_clear), onClear)
}
