@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.shared.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.my_vibe
import com.metrolist.shared.generated.resources.my_vibe_description
import com.metrolist.shared.generated.resources.my_vibe_failed
import com.metrolist.shared.playback.VibeStation
import com.metrolist.shared.playback.VibeStatus
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.navigation.ContentMaxWidth
import com.metrolist.shared.ui.playback.LocalPlaybackController
import com.metrolist.shared.ui.utils.toPolygonShape
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import org.jetbrains.compose.resources.stringResource

@Composable
fun VibeHomeCard(modifier: Modifier = Modifier) {
    val playback = LocalPlaybackController.current
    val status by VibeStation.personalStatus.collectAsState()
    val isPlaying by remember(playback) { playback.presentationState.map { it.isPlaying }.distinctUntilChanged() }
        .collectAsState(playback.state.value.isPlaying)
    val title = stringResource(Res.string.my_vibe)
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Surface(
            onClick = {
                when (status) {
                    VibeStatus.LOADING -> Unit
                    VibeStatus.PLAYING -> playback.togglePlayPause()
                    VibeStatus.IDLE, VibeStatus.FAILED -> VibeStation.startPersonal(title)
                }
            },
            modifier = Modifier.widthIn(max = ContentMaxWidth).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        ) {
            Row(
                Modifier.padding(16.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(64.dp).background(MaterialTheme.colorScheme.primary, MaterialShapes.Cookie9Sided.toPolygonShape()),
                    contentAlignment = Alignment.Center,
                ) {
                    if (status == VibeStatus.LOADING) {
                        LoadingIndicator(Modifier.size(40.dp), color = MaterialTheme.colorScheme.onPrimary)
                    } else {
                        Icon(
                            if (status == VibeStatus.PLAYING &&
                                isPlaying
                            ) {
                                MetrolistIcons.Rounded.Pause
                            } else {
                                MetrolistIcons.Rounded.PlayArrow
                            },
                            contentDescription = null,
                            modifier = Modifier.size(32.dp),
                            tint = MaterialTheme.colorScheme.onPrimary,
                        )
                    }
                }
                Column(Modifier.weight(1f)) {
                    Text(title, style = MaterialTheme.typography.titleLarge)
                    Text(
                        stringResource(if (status == VibeStatus.FAILED) Res.string.my_vibe_failed else Res.string.my_vibe_description),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
    }
}
