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

`TvActivity` applies the content region, restores the account session and binds the playback service, as `MainActivity` does for the phone UI.

## Search

`TvSearchFragment` uses the phone's `SearchViewModel` (shared per activity, so the query and results survive tab switches). The input field does not open the keyboard when it gains focus, so D-pad traversal through it never covers the screen. Center or Enter opens the keyboard, and the keyboard's Search action submits the query.

- **Idle:** the search history is a list of focusable rows with a "Clear search history" row at the end. Center runs the query. A long press on Center or the Menu key on a history row asks to remove it, and clearing everything asks first, as on the phone.
- **Typing:** up to five suggested queries appear as rows. Center runs one.
- **Results:** a chip row (All and the available filters, which follow the hide-videos and hide-podcasts settings) sits above the results. Without a filter, each result section is a row of cards. With a filter, the list is split into rows of five cards and reaching the last rows loads the next page, retrying a failed page. After a new query, focus moves to the first result once. Changing a filter keeps focus on its chip.

Songs and episodes play as on the phone, and songs are added to the recent search songs. Other item types do not navigate until the TV interface has detail screens. Item menus are not available on TV yet, for the reason given under Home. The recommended items in suggestions and the recently played songs list are not shown.
