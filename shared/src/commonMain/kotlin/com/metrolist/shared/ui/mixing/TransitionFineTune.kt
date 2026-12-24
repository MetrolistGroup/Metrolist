package com.metrolist.shared.ui.mixing

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.mixing_beat_match
import com.metrolist.shared.generated.resources.mixing_ingredient_effects
import com.metrolist.shared.generated.resources.mixing_ingredient_eq
import com.metrolist.shared.generated.resources.mixing_ingredient_filter
import com.metrolist.shared.generated.resources.mixing_ingredient_volume
import com.metrolist.shared.generated.resources.mixing_not_beat_matchable
import com.metrolist.shared.generated.resources.mixing_style_eq_1
import com.metrolist.shared.generated.resources.mixing_style_eq_10
import com.metrolist.shared.generated.resources.mixing_style_eq_11
import com.metrolist.shared.generated.resources.mixing_style_eq_12
import com.metrolist.shared.generated.resources.mixing_style_eq_13
import com.metrolist.shared.generated.resources.mixing_style_eq_14
import com.metrolist.shared.generated.resources.mixing_style_eq_15
import com.metrolist.shared.generated.resources.mixing_style_eq_4
import com.metrolist.shared.generated.resources.mixing_style_filter_10
import com.metrolist.shared.generated.resources.mixing_style_filter_11
import com.metrolist.shared.generated.resources.mixing_style_filter_12
import com.metrolist.shared.generated.resources.mixing_style_filter_13
import com.metrolist.shared.generated.resources.mixing_style_filter_14
import com.metrolist.shared.generated.resources.mixing_style_filter_15
import com.metrolist.shared.generated.resources.mixing_style_filter_5
import com.metrolist.shared.generated.resources.mixing_style_filter_6
import com.metrolist.shared.generated.resources.mixing_style_filter_7
import com.metrolist.shared.generated.resources.mixing_style_filter_9
import com.metrolist.shared.generated.resources.mixing_style_fx_1
import com.metrolist.shared.generated.resources.mixing_style_fx_10
import com.metrolist.shared.generated.resources.mixing_style_fx_11
import com.metrolist.shared.generated.resources.mixing_style_fx_2
import com.metrolist.shared.generated.resources.mixing_style_fx_3
import com.metrolist.shared.generated.resources.mixing_style_fx_4
import com.metrolist.shared.generated.resources.mixing_style_fx_5
import com.metrolist.shared.generated.resources.mixing_style_fx_6
import com.metrolist.shared.generated.resources.mixing_style_fx_7
import com.metrolist.shared.generated.resources.mixing_style_fx_8
import com.metrolist.shared.generated.resources.mixing_style_fx_9
import com.metrolist.shared.generated.resources.mixing_style_none
import com.metrolist.shared.generated.resources.mixing_style_volume_1
import com.metrolist.shared.generated.resources.mixing_style_volume_10
import com.metrolist.shared.generated.resources.mixing_style_volume_11
import com.metrolist.shared.generated.resources.mixing_style_volume_2
import com.metrolist.shared.generated.resources.mixing_style_volume_5
import com.metrolist.shared.generated.resources.mixing_style_volume_6
import com.metrolist.shared.generated.resources.mixing_style_volume_7
import com.metrolist.shared.generated.resources.mixing_style_volume_9
import com.metrolist.shared.generated.resources.mixing_transition_auto
import com.metrolist.shared.generated.resources.mixing_transition_custom
import com.metrolist.shared.playback.mix.AUTO_EQ
import com.metrolist.shared.playback.mix.AUTO_VOLUME
import com.metrolist.shared.ui.components.ExpressiveSwitch
import com.metrolist.shared.ui.components.focusOutline
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.menu.ExpressiveSelectionMenu
import com.metrolist.shared.ui.utils.segmentedGroupShape
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// Each ingredient's choices in menu order, with their names: drawn by hand first, then native style ids; 0 is None.
private val volumeNames: Map<Int, StringResource> =
    mapOf(
        CUSTOM_STYLE to Res.string.mixing_transition_custom,
        AUTO_VOLUME to Res.string.mixing_transition_auto,
        6 to Res.string.mixing_style_volume_6,
        7 to Res.string.mixing_style_volume_7,
        5 to Res.string.mixing_style_volume_5,
        10 to Res.string.mixing_style_volume_10,
        9 to Res.string.mixing_style_volume_9,
        1 to Res.string.mixing_style_volume_1,
        2 to Res.string.mixing_style_volume_2,
        11 to Res.string.mixing_style_volume_11,
    )

private val eqNames: Map<Int, StringResource> =
    mapOf(
        CUSTOM_STYLE to Res.string.mixing_transition_custom,
        AUTO_EQ to Res.string.mixing_transition_auto,
        4 to Res.string.mixing_style_eq_4,
        10 to Res.string.mixing_style_eq_10,
        11 to Res.string.mixing_style_eq_11,
        1 to Res.string.mixing_style_eq_1,
        12 to Res.string.mixing_style_eq_12,
        13 to Res.string.mixing_style_eq_13,
        14 to Res.string.mixing_style_eq_14,
        15 to Res.string.mixing_style_eq_15,
        0 to Res.string.mixing_style_none,
    )

private val filterNames: Map<Int, StringResource> =
    mapOf(
        CUSTOM_STYLE to Res.string.mixing_transition_custom,
        10 to Res.string.mixing_style_filter_10,
        9 to Res.string.mixing_style_filter_9,
        11 to Res.string.mixing_style_filter_11,
        13 to Res.string.mixing_style_filter_13,
        6 to Res.string.mixing_style_filter_6,
        5 to Res.string.mixing_style_filter_5,
        7 to Res.string.mixing_style_filter_7,
        12 to Res.string.mixing_style_filter_12,
        14 to Res.string.mixing_style_filter_14,
        15 to Res.string.mixing_style_filter_15,
        0 to Res.string.mixing_style_none,
    )

private val fxNames: Map<Int, StringResource> =
    mapOf(
        1 to Res.string.mixing_style_fx_1,
        2 to Res.string.mixing_style_fx_2,
        3 to Res.string.mixing_style_fx_3,
        8 to Res.string.mixing_style_fx_8,
        9 to Res.string.mixing_style_fx_9,
        4 to Res.string.mixing_style_fx_4,
        5 to Res.string.mixing_style_fx_5,
        6 to Res.string.mixing_style_fx_6,
        7 to Res.string.mixing_style_fx_7,
        10 to Res.string.mixing_style_fx_10,
        11 to Res.string.mixing_style_fx_11,
        0 to Res.string.mixing_style_none,
    )

/** Beat matching and, unless the pair changes without a blend, each ingredient, as one grouped list. */
@Composable
internal fun TransitionFineTune(
    state: TransitionEditorState,
    modifier: Modifier = Modifier,
) {
    val last = if (state.isNone) 0 else 4
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        FineTuneItem(
            title = stringResource(Res.string.mixing_beat_match),
            description = stringResource(Res.string.mixing_not_beat_matchable).takeUnless { state.beatMatchable },
            index = 0,
            last = last,
            onClick = { state.selectBeatMatch(!state.beatMatched) }.takeIf { state.beatMatchable },
        ) {
            ExpressiveSwitch(checked = state.beatMatched, onCheckedChange = state::selectBeatMatch, enabled = state.beatMatchable)
        }
        if (!state.isNone) {
            Ingredient(Res.string.mixing_ingredient_volume, state.volumeChoice, volumeNames, 1, last, state::selectVolume)
            Ingredient(Res.string.mixing_ingredient_eq, state.eqChoice, eqNames, 2, last, state::selectEq)
            Ingredient(Res.string.mixing_ingredient_filter, state.filterChoice, filterNames, 3, last, state::selectFilter)
            Ingredient(Res.string.mixing_ingredient_effects, state.effectiveFx, fxNames, 4, last, state::selectFx)
        }
    }
}

/** One ingredient of the blend: the style it plays now and a menu of the others. */
@Composable
private fun Ingredient(
    label: StringResource,
    current: Int,
    names: Map<Int, StringResource>,
    index: Int,
    last: Int,
    onSelect: (Int) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    FineTuneItem(
        title = stringResource(label),
        description = names[current]?.let { stringResource(it) },
        index = index,
        last = last,
        onClick = { expanded = true },
    ) {
        Box {
            Icon(MetrolistIcons.Outlined.KeyboardArrowDown, contentDescription = null)
            ExpressiveSelectionMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                options = names.keys.toList(),
                selectedOption = current,
                onOptionSelected = onSelect,
                optionLabel = { stringResource(names.getValue(it)) },
            )
        }
    }
}

@Composable
private fun FineTuneItem(
    title: String,
    description: String?,
    index: Int,
    last: Int,
    onClick: (() -> Unit)?,
    trailing: @Composable () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val shape = segmentedGroupShape(index == 0, index == last, pressed, outer = 24.dp, inner = 4.dp)
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = shape, modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier =
                Modifier
                    .clip(shape)
                    .focusOutline(shape)
                    .clickable(
                        interactionSource = interactions,
                        indication = ripple(),
                        enabled = onClick != null,
                        onClick = { onClick?.invoke() },
                    ).heightIn(min = 64.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMediumEmphasized)
                description?.let {
                    Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            trailing()
        }
    }
}
