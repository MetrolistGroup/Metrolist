package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.beta_tag
import com.metrolist.shared.generated.resources.mixing_enable
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.theme.dimmed
import com.metrolist.shared.ui.tv.tvFocusHighlight
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun mixingTitle(): String = "${stringResource(Res.string.mixing_enable)} ${stringResource(Res.string.beta_tag)}"

/** Turns Mix on or off in the playlist header, and shows what the song analysis is doing while it is on. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun MixToggle(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val height = ButtonDefaults.MinHeight
    ToggleButton(
        checked = checked,
        onCheckedChange = onCheckedChange,
        modifier = modifier.height(height).tvFocusHighlight(CircleShape),
        shapes = ToggleButtonDefaults.shapesFor(height),
        colors =
            ToggleButtonDefaults.colors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            ),
    ) {
        Icon(MetrolistIcons.Outlined.Tune, contentDescription = null, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(8.dp))
        Text(mixingTitle(), maxLines = 1)
        if (checked) {
            analysisSummary()?.let {
                Spacer(Modifier.width(8.dp))
                Text(
                    text = it,
                    color = LocalContentColor.current.dimmed(0.7f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
