@file:Suppress("ktlint:standard:max-line-length")

package com.metrolist.shared.ui.icons

import androidx.compose.ui.graphics.vector.ImageVector

// Rounded Material Symbols with a dot below the arrows, for modes that are on.
private object ActivePlaybackModeIcons {
    val Repeat: ImageVector by lazy {
        materialSymbol(
            name = "PlaybackMode.Repeat",
            pathData = "m274-200 34 34q12 12 11.5 28T308-110q-12 12-28.5 12.5T251-109L148-212q-6-6-8.5-13t-2.5-15q0-8 2.5-15t8.5-13l103-103q12-12 28.5-11.5T308-370q11 12 11.5 28T308-314l-34 34h406v-120q0-17 11.5-28.5T720-440q17 0 28.5 11.5T760-400v120q0 33-23.5 56.5T680-200H274Zm412-480H280v120q0 17-11.5 28.5T240-520q-17 0-28.5-11.5T200-560v-120q0-33 23.5-56.5T280-760h406l-34-34q-12-12-11.5-28t11.5-28q12-12 28.5-12.5T709-851l103 103q6 6 8.5 13t2.5 15q0 8-2.5 15t-8.5 13L709-589q-12 12-28.5 11.5T652-590q-11-12-11.5-28t11.5-28l34-34ZM480-20q-23.5 0-39.75-16.25T424-76q0-23.5 16.25-39.75T480-132q23.5 0 39.75 16.25T536-76q0 23.5-16.25 39.75T480-20Z",
        )
    }

    val RepeatOne: ImageVector by lazy {
        materialSymbol(
            name = "PlaybackMode.RepeatOne",
            pathData = "M460-540h-30q-13 0-21.5-8.5T400-570q0-13 8.5-21.5T430-600h50q17 0 28.5 11.5T520-560v170q0 13-8.5 21.5T490-360q-13 0-21.5-8.5T460-390v-150ZM274-200l34 34q12 12 11.5 28T308-110q-12 12-28.5 12.5T251-109L148-212q-6-6-8.5-13t-2.5-15q0-8 2.5-15t8.5-13l103-103q12-12 28.5-11.5T308-370q11 12 11.5 28T308-314l-34 34h406v-120q0-17 11.5-28.5T720-440q17 0 28.5 11.5T760-400v120q0 33-23.5 56.5T680-200H274Zm412-480H280v120q0 17-11.5 28.5T240-520q-17 0-28.5-11.5T200-560v-120q0-33 23.5-56.5T280-760h406l-34-34q-12-12-11.5-28t11.5-28q12-12 28.5-12.5T709-851l103 103q6 6 8.5 13t2.5 15q0 8-2.5 15t-8.5 13L709-589q-12 12-28.5 11.5T652-590q-11-12-11.5-28t11.5-28l34-34ZM480-20q-23.5 0-39.75-16.25T424-76q0-23.5 16.25-39.75T480-132q23.5 0 39.75 16.25T536-76q0 23.5-16.25 39.75T480-20Z",
        )
    }

    val Shuffle: ImageVector by lazy {
        materialSymbol(
            name = "PlaybackMode.Shuffle",
            pathData = "M600-160q-17 0-28.5-11.5T560-200q0-17 11.5-28.5T600-240h64l-99-99q-12-12-11.5-28.5T566-396q12-12 28.5-12t28.5 12l97 98v-62q0-17 11.5-28.5T760-400q17 0 28.5 11.5T800-360v160q0 17-11.5 28.5T760-160H600Zm-428-12q-11-11-11-28t11-28l492-492h-64q-17 0-28.5-11.5T560-760q0-17 11.5-28.5T600-800h160q17 0 28.5 11.5T800-760v160q0 17-11.5 28.5T760-560q-17 0-28.5-11.5T720-600v-64L228-172q-11 11-28 11t-28-11Zm-1-560q-11-11-11-28t11-28q11-11 27.5-11t28.5 11l168 167q11 11 11.5 27.5T395-565q-11 11-28 11t-28-11L171-732ZM480-20q-23.5 0-39.75-16.25T424-76q0-23.5 16.25-39.75T480-132q23.5 0 39.75 16.25T536-76q0 23.5-16.25 39.75T480-20Z",
        )
    }
}

fun shuffleIcon(active: Boolean): ImageVector = if (active) ActivePlaybackModeIcons.Shuffle else MetrolistIcons.Rounded.Shuffle

fun repeatIcon(
    active: Boolean,
    one: Boolean,
): ImageVector =
    when {
        !active -> MetrolistIcons.Rounded.Repeat
        one -> ActivePlaybackModeIcons.RepeatOne
        else -> ActivePlaybackModeIcons.Repeat
    }
