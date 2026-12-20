@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.android.onboarding

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.foss_notice_fdroid
import com.metrolist.shared.generated.resources.foss_notice_izzyondroid
import com.metrolist.shared.generated.resources.foss_notice_link_failed
import com.metrolist.shared.generated.resources.foss_notice_lyprio_body
import com.metrolist.shared.generated.resources.foss_notice_lyprio_title
import com.metrolist.shared.generated.resources.foss_notice_repo_failed
import com.metrolist.shared.generated.resources.foss_notice_reports_body
import com.metrolist.shared.generated.resources.foss_notice_reports_title
import com.metrolist.shared.generated.resources.foss_notice_title
import com.metrolist.shared.generated.resources.foss_notice_understood
import com.metrolist.shared.generated.resources.foss_notice_understood_wait
import com.metrolist.shared.generated.resources.foss_notice_updates_body
import com.metrolist.shared.generated.resources.foss_notice_updates_title
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.icons.MetrolistIcons
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.seconds

private const val READ_SECONDS = 20

// Fixed instead of theme error roles: generated palettes can drop those to 1.8:1. White on this red is 6.5:1.
private val DangerRed = Color(0xFFB3261E)
private val OnDangerRed = Color.White
private const val FDROID_URL = "https://f-droid.org/"

// The fingerprint pins IzzyOnDroid's signing key.
private const val IZZYONDROID_REPO_ADDRESS =
    "apt.izzysoft.de/fdroid/repo?fingerprint=3BF0D6ABFEAE2F401707B6D966BE743BF0EEE49C2561B9BA39073711F628937A"

// Only F-Droid clients handle this scheme; the https address would open a browser, since the domain has no verified app link.
private const val IZZYONDROID_FDROID_URI = "fdroidrepos://$IZZYONDROID_REPO_ADDRESS"
private const val IZZYONDROID_REPO_URL = "https://$IZZYONDROID_REPO_ADDRESS"

/**
 * Tells FOSS users what their build leaves out and how to keep it updated. The user can close it only after the
 * countdown, which runs only while the app is in the foreground.
 */
@Composable
internal fun FossNoticeDialog(onDismiss: () -> Unit) {
    var secondsLeft by rememberSaveable { mutableIntStateOf(READ_SECONDS) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (secondsLeft > 0) {
                delay(1.seconds)
                secondsLeft--
            }
        }
    }
    val canDismiss = secondsLeft == 0
    val isTv = LocalIsTv.current
    val dismissFocusRequester = remember { FocusRequester() }
    LaunchedEffect(isTv, canDismiss) {
        if (isTv && canDismiss) dismissFocusRequester.requestFocus()
    }
    var fdroidLinkFailed by rememberSaveable { mutableStateOf(false) }
    var repoLinkFailed by rememberSaveable { mutableStateOf(false) }
    val uriHandler = LocalUriHandler.current

    fun open(uri: String): Boolean = runCatching { uriHandler.openUri(uri) }.isSuccess

    AlertDialog(
        onDismissRequest = { if (canDismiss) onDismiss() },
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        containerColor = DangerRed,
        iconContentColor = OnDangerRed,
        titleContentColor = OnDangerRed,
        textContentColor = OnDangerRed,
        icon = { Icon(MetrolistIcons.Filled.Warning, contentDescription = null, modifier = Modifier.size(48.dp)) },
        title = { Text(stringResource(Res.string.foss_notice_title), modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                NoticeItem(
                    icon = MetrolistIcons.Outlined.Update,
                    title = stringResource(Res.string.foss_notice_updates_title),
                    body = stringResource(Res.string.foss_notice_updates_body),
                )
                NoticeItem(
                    icon = MetrolistIcons.Outlined.Warning,
                    title = stringResource(Res.string.foss_notice_reports_title),
                    body = stringResource(Res.string.foss_notice_reports_body),
                )
                NoticeItem(
                    icon = MetrolistIcons.Outlined.Lyrics,
                    title = stringResource(Res.string.foss_notice_lyprio_title),
                    body = stringResource(Res.string.foss_notice_lyprio_body),
                )
                if (fdroidLinkFailed) {
                    LinkFailure(stringResource(Res.string.foss_notice_link_failed), FDROID_URL)
                }
                if (repoLinkFailed) {
                    LinkFailure(stringResource(Res.string.foss_notice_repo_failed), IZZYONDROID_REPO_URL)
                }
            }
        },
        confirmButton = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val links =
                    listOf(
                        stringResource(Res.string.foss_notice_fdroid) to { fdroidLinkFailed = !open(FDROID_URL) },
                        stringResource(Res.string.foss_notice_izzyondroid) to { repoLinkFailed = !open(IZZYONDROID_FDROID_URI) },
                    )
                ButtonGroup(
                    overflowIndicator = { ButtonGroupDefaults.OverflowIndicator(it) },
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                ) {
                    links.forEachIndexed { index, (label, onClick) ->
                        customItem(
                            buttonGroupContent = {
                                val shapes =
                                    if (index == 0) {
                                        ButtonGroupDefaults.connectedLeadingButtonShapes()
                                    } else {
                                        ButtonGroupDefaults.connectedTrailingButtonShapes()
                                    }
                                OutlinedButton(
                                    onClick = onClick,
                                    modifier = Modifier.weight(1f),
                                    colors = ButtonDefaults.outlinedButtonColors(contentColor = OnDangerRed),
                                    border = BorderStroke(1.dp, OnDangerRed),
                                    shapes = ButtonDefaults.shapes(shape = shapes.shape, pressedShape = shapes.pressedShape),
                                ) {
                                    Text(label, maxLines = 1)
                                }
                            },
                            menuContent = { DropdownMenuItem(text = { Text(label) }, onClick = onClick) },
                        )
                    }
                }
                Button(
                    onClick = onDismiss,
                    enabled = canDismiss,
                    modifier = Modifier.fillMaxWidth().focusRequester(dismissFocusRequester),
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = OnDangerRed,
                            contentColor = DangerRed,
                            disabledContainerColor = OnDangerRed.copy(alpha = 0.16f),
                            disabledContentColor = OnDangerRed,
                        ),
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(
                        if (canDismiss) {
                            stringResource(Res.string.foss_notice_understood)
                        } else {
                            stringResource(Res.string.foss_notice_understood_wait, secondsLeft)
                        },
                    )
                }
            }
        },
    )
}

@Composable
private fun LinkFailure(
    message: String,
    address: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(message, fontWeight = FontWeight.Bold)
        SelectionContainer { Text(address, style = MaterialTheme.typography.bodySmall) }
    }
}

@Composable
private fun NoticeItem(
    icon: ImageVector,
    title: String,
    body: String,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Icon(icon, contentDescription = null, modifier = Modifier.padding(top = 2.dp).size(24.dp))
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(body)
        }
    }
}
