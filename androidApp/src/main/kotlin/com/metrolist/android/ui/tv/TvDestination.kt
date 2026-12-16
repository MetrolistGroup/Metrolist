package com.metrolist.android.ui.tv

import androidx.annotation.StringRes
import com.metrolist.android.R

/** Top-level sections reachable from the TV top tab strip. */
enum class TvDestination(
    @StringRes val titleRes: Int,
) {
    Home(R.string.home),
    Library(R.string.filter_library),
    Search(R.string.search),
    Settings(R.string.settings),
}
