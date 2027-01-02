/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.ui.components

import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import com.metrolist.desktop.utils.filePickerError
import com.metrolist.desktop.utils.pickDesktopFile
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.close
import com.metrolist.shared.generated.resources.import_profile
import com.metrolist.shared.ui.components.AlertDialog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import java.io.File
import java.io.IOException

private const val MAX_METRO_EQ_PROFILE_BYTES = 1_000_000

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun rememberMetroEqProfilePicker(onPicked: (fileName: String, content: String) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val title = stringResource(Res.string.import_profile)
    var pickerError by remember { mutableStateOf<String?>(null) }
    pickerError?.let { message ->
        AlertDialog(
            onDismissRequest = { pickerError = null },
            title = { Text(title) },
            text = { Text(message) },
            confirmButton = {
                TextButton(onClick = { pickerError = null }, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.close)) }
            },
        )
    }
    return {
        scope.launch {
            val file =
                pickDesktopFile(title, listOf("txt")).getOrElse {
                    pickerError = filePickerError(it)
                    return@launch
                } ?: return@launch
            val content = withContext(Dispatchers.IO) { readMetroEqProfile(file) }
            onPicked(file.name, content)
        }
    }
}

// Empty content reaches the same localized invalid-profile message as a malformed import.
internal fun readMetroEqProfile(file: File): String =
    try {
        if (file.length() > MAX_METRO_EQ_PROFILE_BYTES) {
            ""
        } else {
            val bytes = file.inputStream().use { it.readNBytes(MAX_METRO_EQ_PROFILE_BYTES + 1) }
            bytes.takeIf { it.size <= MAX_METRO_EQ_PROFILE_BYTES }?.toString(Charsets.UTF_8).orEmpty()
        }
    } catch (_: IOException) {
        ""
    }
