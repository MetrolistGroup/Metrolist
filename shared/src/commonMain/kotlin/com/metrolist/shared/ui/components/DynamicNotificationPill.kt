package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun DynamicNotificationPill(
    snackbarData: SnackbarData,
    modifier: Modifier = Modifier,
) {
    if (snackbarData.visuals is PlaylistFailureVisuals) {
        PlaylistFailureSnackbar(snackbarData)
        return
    }
    Snackbar(
        snackbarData = snackbarData,
        modifier =
            modifier
                .padding(horizontal = 16.dp)
                .widthIn(min = 120.dp, max = 400.dp)
                .wrapContentWidth(),
        actionOnNewLine = true,
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.inverseSurface,
        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
        actionColor = MaterialTheme.colorScheme.inversePrimary,
    )
}
