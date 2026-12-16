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

## Settings

`TvSettingsFragment` shows the settings registry that the phone and desktop use (`rememberMetrolistSettingsRegistry` with the Android host from `rememberAndroidSettingsHost`), so every page and setting stays reachable. The registry exists only as composables, so a zero-size `ComposeView` runs it and publishes a `TvSettingsModel` to the fragment. After each change the fragment bumps a revision, which rebuilds the registry. Nothing is drawn by that view.

The left pane lists the root pages by group and the right pane lists the rows of the selected page. Focusing a page shows it. Center or Right on a page moves focus into its rows. Back leaves a sub-page, then moves focus from the rows to the page list, then to the tab strip.

| Setting type | TV control |
| --- | --- |
| Switch, main switch | Center toggles. A main switch that is off hides the groups below it, as on the phone. |
| Choice | Center opens a focusable list dialog with the current choice focused. |
| Text | Center opens a dialog with an input, the registry's validation message and Cancel and Done. |
| Slider | Left and Right step the value and apply it at once. Steps follow the registered step count, or 20 steps for a continuous range. |
| Action | Center runs it. Actions with a confirmation message open a confirm dialog that starts on Cancel. |
| Navigation | Center opens the sub-page. Pages the host handles itself, such as supported links, open as they do on the phone. |
| Custom row, custom page | The existing Compose content opens in a `ComponentDialog`. See below. |

Settings for the phone's bottom navigation bar are hidden on TV: the home, search and library tab switches, slim and floating navigation, the floating top bar and forced bottom navigation (`bottomNavigationSettingIds` in `TvSettingsRows.kt`). The Integrations screen is not part of the settings registry and is not on TV yet.

### Compose content in dialogs

Rows the XML cannot edit cleanly, such as inline sliders with a reset button, the theme colour picker and previews, show their Compose content in a dialog. Pages that are Compose screens (storage, backup and restore, updates, equalizer, Android Auto, about, developer tools) open in a full-screen dialog with their own title and Back handling. The dialogs and the hidden registry view provide the theme (always dark), `LocalIsTv`, the player connection and playback controller, and the activity view model store. Dialog content is read from the latest published model, so it follows value changes.

Focus and Back in these dialogs rely on `ComponentDialog` and Compose's own focus handling, and were checked by reading the code only. A dialog requests focus on its `ComposeView` when shown, and Back dismisses it or pops a sub-page first. Dismissing any dialog moves focus back to the row that opened it.
