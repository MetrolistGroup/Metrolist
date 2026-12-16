# Android TV

`TvActivity` hosts a view-based Android TV interface built from XML layouts and fragments instead of the shared Compose screens. It lives in `androidApp/src/main/kotlin/com/metrolist/android/ui/tv/`, and its `tv_*` resources are in `androidApp/src/main/res/`. The Compose TV behavior behind `LocalIsTv` is unchanged and remains the launcher target. No `LEANBACK_LAUNCHER` alias points at `TvActivity` until its screens are complete.

## Navigation

A top tab strip (`TvTopTabStrip`) replaces the navigation rail and bottom bar. Left and right move between tabs, Center selects one, and the first and last tab keep focus inside the strip. Back moves focus from the content to the strip, and Back on the strip finishes the activity.

`TvActivity.screens` maps each `TvDestination` to a fragment factory. A destination without an entry shows an empty content area.

## Layout

The window keeps 48dp horizontal and 27dp vertical margins for overscan. Tabs are at least 56dp high with 24sp text, and a focused tab has a filled, outlined background. The theme is `Theme.Metrolist.Tv`, a dark framework theme with fixed colors in `tv_styles.xml`. Tab titles use the shared string catalog through `R.string`.

## Shelf lists

`TvShelfView` is the shared body for list screens. It shows a header with the focused card's title and subtitle above vertical rows of horizontal cards. The pieces live in `ui/tv/`:

| Class | Role |
| --- | --- |
| `TvShelf`, `TvCard` | Row and card models. Ids must be stable and unique, because DiffUtil, focus memory and focus restoration match on them. `TvCard.payload` carries the caller's model into callbacks. |
| `TvShelfView` | The screen body. `submitShelves` takes every load. `onCardClick` handles Center and Enter, `onCardMenu` handles a long press on Center and the Menu key, and `onNearEnd` fires when focus reaches the last two rows. |
| `TvShelfRecyclerView`, `TvRowRecyclerView` | Move Up and Down to the remembered card of the next row, stop Left and Right at the row edges, and enter at the last focused card when focus comes from the tab strip. |
| `TvFocusMemory` | The last focused card of each row, by card id with the index as a fallback. |
| `TvCardView` | The focusable card: 3dp outline from `tv_card_background`, 5% scale on focus, 18sp text, artwork loaded with Coil. |
| `TvDefaultFocus` | Requests focus once when data arrives, unless focus is already on another part of the window such as the tab strip. |

After a reload, focus returns to the card that had it if its id is still present. Change animations are off so a changed card keeps its view and focus.

To add a screen, create a `Fragment`, place a `TvShelfView` in its layout, map your data to `TvShelf` lists in a `repeatOnLifecycle(STARTED)` collector, and register the fragment in `TvActivity.screens`.

## Home

`TvHomeFragment` uses the phone's `HomeViewModel` (shared per activity, so it survives tab switches) and `HomeShelfCache`, so the shelves, filters and ordering match the phone, with Speed dial first. Songs and episodes play as on the phone, and Speed dial songs start a radio. While offline, items that are not cached are dimmed and ignore Center. Other item types (albums, artists, playlists, podcasts, browse items) do not navigate until the TV interface has detail screens.

Item menus are not available on TV yet. The existing menus depend on composition locals that only `MetrolistApp` provides, and hosting them in a dialog could not be checked without a device. `TvShelfView.onCardMenu` is ready for them.

## Library

`TvLibraryFragment` uses the phone's `LibraryViewModel` (shared per activity) and `LibraryPresentation`, so filtering, hidden items, blocked content, artist aliases and sorting match the phone. The chips are the phone's: Playlists, Artists, Albums, Podcasts (unless hidden), Downloaded, Liked and Tracks. Selecting the chosen chip again clears the filter, and the choice is stored in the same `libraryFilter` setting as the phone. The sort button (`Sort by: <name>`) opens a list of the sorts that apply to the filter, and the order button (`Order: ascending` or `Order: descending`) reverses it. Both write the phone's per-filter sorting setting. Both are text buttons, and the order button is disabled for manual order.

Items are shown as a grid of `TvShelf` rows with as many cards per row as fit the window. Center on a song plays the displayed songs as a queue, starting at that song. Other item types do not navigate until there are detail screens.

Not yet on TV: item menus (same reason as Home), search, the list view, the auto playlists (Liked, Downloaded and so on), the Podcasts sub-tabs, reordering a manual order, and sorting by recently played, which needs album and playlist play times that only the phone UI observes.

`TvActivity` applies the content region, restores the account session and binds the playback service, as `MainActivity` does for the phone UI.
