package com.metrolist.shared.ui.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.glass.iosMaterial

/** The platform player sets [apply] so that new speed, pitch and effect settings take effect. */
object SoundFx {
    var apply: (() -> Unit)? = null
}

/** "Atur suara" and "Mode ambient" shortcuts that sit between the seek bar and the main controls. */
@Composable
internal fun PlayerExtrasRow() {
    var sound by remember { mutableStateOf(false) }
    var ambient by remember { mutableStateOf(false) }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        listOf<Pair<String, () -> Unit>>(
            "Atur suara" to { sound = true },
            "Mode ambient" to { ambient = true },
        ).forEach { (label, open) ->
            TextButton(
                onClick = open,
                modifier = Modifier.iosMaterial(CircleShape),
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
            ) { Text(label) }
        }
    }
    if (sound) SoundShapeScreen { sound = false }
    if (ambient) AmbientScreen { ambient = false }
}
