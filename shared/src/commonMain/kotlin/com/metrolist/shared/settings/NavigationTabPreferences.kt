package com.metrolist.shared.settings

import com.metrolist.shared.ui.navigation.Screen
import com.metrolist.shared.ui.screens.LibraryFilter
import com.metrolist.shared.ui.screens.LibraryFilterChips

private val libraryStartupTabs = setOf("LIBRARY", "SONGS", "TRACKS", "FAVORITES", "DOWNLOADS", "ARTISTS", "ALBUMS", "PLAYLISTS", "PODCASTS")

// The library filter chip a startup tab opens, or null for tabs that open the unfiltered library (LIBRARY, SONGS).
private fun startupTabFilter(tab: String): LibraryFilter? =
    when (tab) {
        "TRACKS" -> LibraryFilter.TRACKS
        "FAVORITES" -> LibraryFilter.LIKED
        "DOWNLOADS" -> LibraryFilter.DOWNLOADED
        "ARTISTS" -> LibraryFilter.ARTISTS
        "ALBUMS" -> LibraryFilter.ALBUMS
        "PLAYLISTS" -> LibraryFilter.PLAYLISTS
        "PODCASTS" -> LibraryFilter.PODCASTS
        else -> null
    }

// A startup tab is offered only when it opens the plain library or maps to a chip the user still shows.
fun Settings.isStartupTabVisible(tab: String): Boolean {
    val filter = startupTabFilter(tab) ?: return true
    return filter in LibraryFilterChips.usableFilters(libraryFilterChips, hidePodcasts)
}

fun defaultOpenTabRoot(current: String): String =
    when (current) {
        "SEARCH" -> "SEARCH"
        in libraryStartupTabs -> "LIBRARY"
        else -> "HOME"
    }

fun defaultOpenTabScreen(current: String): Screen =
    when (current) {
        "FAVORITES" -> {
            Screen.AutoPlaylist("liked")
        }

        "DOWNLOADS" -> {
            Screen.AutoPlaylist("downloaded")
        }

        "MYSTERIOUS" -> {
            Screen.EasterEgg
        }

        else -> {
            when (defaultOpenTabRoot(current)) {
                "SEARCH" -> Screen.Search
                "LIBRARY" -> Screen.Library
                else -> Screen.Home
            }
        }
    }

// The screen to open at startup, falling back to the unfiltered library when the saved tab's chip is hidden.
fun Settings.startupScreen(): Screen {
    val tab = defaultOpenTab
    val effective = if (isStartupTabVisible(tab)) tab else defaultOpenTabRoot(tab)
    return defaultOpenTabScreen(effective)
}

fun normalizeDefaultOpenTab(
    current: String,
    showHome: Boolean,
    showSearch: Boolean,
    showLibrary: Boolean,
    hidePodcasts: Boolean = false,
): String {
    val tab = current.takeUnless { it == "SONGS" || (it == "PODCASTS" && hidePodcasts) } ?: "LIBRARY"
    val currentCategory =
        when (tab) {
            "HOME" -> 0
            "SEARCH" -> 1
            in libraryStartupTabs -> 2
            else -> -1
        }
    val visible = listOf(showHome, showSearch, showLibrary)
    if (currentCategory in visible.indices && visible[currentCategory]) return tab

    repeat(visible.size) { offset ->
        val index = (currentCategory + offset + 1).mod(visible.size)
        if (visible[index]) {
            return when (index) {
                0 -> "HOME"
                1 -> "SEARCH"
                else -> "LIBRARY"
            }
        }
    }
    return "MYSTERIOUS"
}

fun Settings.updateDefaultOpenTab(tab: String) {
    if (defaultOpenTab != tab) {
        defaultOpenTab = tab
        libraryFilter = LibraryFilterType.DEFAULT
    }
}

fun Settings.desktopSidebarNavItems(): List<NavItem> =
    try {
        sidebarNavItems.split(",").map { item ->
            val parts = item.split(":")
            NavItem(parts[0], parts[1].toBoolean())
        }
    } catch (_: Exception) {
        listOf(
            NavItem(NavigationId.HOME),
            NavItem(NavigationId.LIBRARY),
            NavItem(NavigationId.HISTORY),
            NavItem(NavigationId.STATISTICS),
            NavItem(NavigationId.LISTEN_TOGETHER),
        )
    }

fun Settings.desktopDefaultOpenTabs(): List<String> {
    val visibleIds = desktopSidebarNavItems().filter { it.visible }.map { it.id }
    return buildList {
        if (NavigationId.HOME in visibleIds) add("HOME")
        add("SEARCH")
        if (NavigationId.LIBRARY in visibleIds) addAll(libraryStartupTabs.filterNot { it == "SONGS" }.filter { isStartupTabVisible(it) })
    }
}

fun Settings.desktopDefaultOpenTab(): String {
    val tabs = desktopDefaultOpenTabs()
    val current = defaultOpenTab.takeUnless { it == "SONGS" || (it == "PODCASTS" && hidePodcasts) } ?: "LIBRARY"
    // A hidden sub-tab falls back to its root (the unfiltered library) when offered, not to the first tab.
    return current.takeIf { it in tabs }
        ?: defaultOpenTabRoot(current).takeIf { it in tabs }
        ?: tabs.first()
}

// Reconciles the saved startup tab after a desktop sidebar edit. It rewrites the saved choice only when the
// tab's sidebar section is gone; a hidden filter chip is a display concern and must not overwrite the choice.
fun Settings.reconcileDesktopStartupTabForSidebar() {
    val visibleIds = desktopSidebarNavItems().filter { it.visible }.map { it.id }
    val sectionVisible =
        when (defaultOpenTabRoot(defaultOpenTab)) {
            "SEARCH" -> true
            "LIBRARY" -> NavigationId.LIBRARY in visibleIds
            else -> NavigationId.HOME in visibleIds
        }
    if (!sectionVisible) updateDefaultOpenTab(desktopDefaultOpenTab())
}

fun Settings.initialLibraryFilter(): LibraryFilterType {
    val resolved =
        when (libraryFilter) {
            LibraryFilterType.DEFAULT -> {
                when (defaultOpenTab) {
                    "TRACKS" -> LibraryFilterType.TRACKS
                    "ARTISTS" -> LibraryFilterType.ARTISTS
                    "ALBUMS" -> LibraryFilterType.ALBUMS
                    "PLAYLISTS" -> LibraryFilterType.PLAYLISTS
                    "PODCASTS" -> if (hidePodcasts) LibraryFilterType.ALL else LibraryFilterType.PODCASTS
                    else -> LibraryFilterType.ALL
                }
            }

            else -> {
                libraryFilter
            }
        }
    // Drop a filter whose chip is hidden so startup opens the unfiltered library rather than a hidden view.
    val chip = runCatching { LibraryFilter.valueOf(resolved.name) }.getOrNull()
    return if (chip != null && chip !in LibraryFilterChips.usableFilters(libraryFilterChips, hidePodcasts)) {
        LibraryFilterType.ALL
    } else {
        resolved
    }
}
