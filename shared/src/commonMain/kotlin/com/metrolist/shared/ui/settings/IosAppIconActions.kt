package com.metrolist.shared.ui.settings

import androidx.compose.runtime.Composable

class IosAppIconActions(
    val choices: List<SettingsChoice>,
    val selectedIconLabel: String?,
    val select: (String) -> Unit,
)

@Composable
expect fun rememberIosAppIconActions(onError: () -> Unit): IosAppIconActions
