package com.metrolist.android.cover

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.metrolist.shared.ui.icons.MetrolistIcons

/** Master switch plus a searchable list of covers that are shown as-is. */
@Composable
fun CoverExceptionsDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    CoverPolicy.ensure(context)
    val version by CoverPolicy.version.collectAsState()
    var query by remember { mutableStateOf("") }
    val enabled = remember(version) { CoverPolicy.enabled }
    val shown =
        remember(version, query) {
            CoverPolicy.exceptions().filter { it.label.contains(query, ignoreCase = true) }
        }

    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
        title = { Text("Cover exceptions") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Blur covers", modifier = Modifier.weight(1f))
                    Switch(checked = enabled, onCheckedChange = { CoverPolicy.setEnabled(context, it) })
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text("Search (${shown.size})") },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                )
                if (shown.isEmpty()) {
                    Text("No exceptions")
                } else {
                    LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
                        items(shown, key = { it.url }) { item ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    item.label,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                IconButton(onClick = { CoverPolicy.removeAllowed(context, item.url) }) {
                                    Icon(MetrolistIcons.Outlined.Close, contentDescription = "Blur again")
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}
