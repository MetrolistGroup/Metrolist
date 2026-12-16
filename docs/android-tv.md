# Android TV

`TvActivity` hosts a view-based Android TV interface built from XML layouts and fragments instead of the shared Compose screens. It lives in `androidApp/src/main/kotlin/com/metrolist/android/ui/tv/`, and its `tv_*` resources are in `androidApp/src/main/res/`. The Compose TV behavior behind `LocalIsTv` is unchanged and remains the launcher target. No `LEANBACK_LAUNCHER` alias points at `TvActivity` until its screens are complete.

## Navigation

A top tab strip (`TvTopTabStrip`) replaces the navigation rail and bottom bar. Left and right move between tabs, Center selects one, and the first and last tab keep focus inside the strip. Back moves focus from the content to the strip, and Back on the strip finishes the activity.

`TvActivity.screens` maps each `TvDestination` to a fragment factory. A destination without an entry shows an empty content area.

Detail screens are pushed with `TvNavigator.open(TvDetailTarget)`. From a fragment, call `openTvDetail(target)`, or `openTvItem(item)` to open the screen for an album, artist, playlist or podcast item (it returns false for songs, episodes and browse items). The activity hides the current screen instead of replacing it, so its scroll position and data survive, and adds the new one to the fragment back stack. Back pops the screen and returns focus to the view that opened it, or to the first focusable view if that view was recycled meanwhile. With nothing pushed, Back works as described above. Selecting a tab clears the back stack.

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

`TvHomeFragment` uses the phone's `HomeViewModel` (shared per activity, so it survives tab switches) and `HomeShelfCache`, so the shelves, filters and ordering match the phone, with Speed dial first. Songs and episodes play as on the phone, and Speed dial songs start a radio. While offline, items that are not cached are dimmed and ignore Center.

Albums, artists, playlists and podcasts open their detail screens. Browse items do nothing, because the TV interface has no browse screen yet.

Item menus are not available on TV yet. The existing menus depend on composition locals that only `MetrolistApp` provides, and hosting them in a dialog could not be checked without a device. `TvShelfView.onCardMenu` is ready for them.

`TvActivity` applies the content region, restores the account session and binds the playback service, as `MainActivity` does for the phone UI.

## Detail screens

`TvAlbumFragment`, `TvArtistFragment`, `TvPlaylistFragment`, `TvPodcastFragment` and `TvHistoryFragment` share `TvDetailFragment`. The left panel shows artwork, title, subtitle and labeled Play, Shuffle and Save or Subscribe buttons, with focus starting on Play. The right side is a `TvTrackListView`, a vertical list of `TvCard` rows with optional section headers that follows the same id rules as the shelves. A fragment only maps its view model to a `TvDetailState` and handles the actions.

| Screen | View model and behavior |
| --- | --- |
| Album | The phone's `AlbumViewModel`. Play and a tapped track queue the album, Shuffle shuffles it, Save toggles the album in the library. More tracks load as focus nears the end. |
| Artist | The phone's `ArtistViewModel`. Shelves are listed under their titles. Play and Shuffle use the artist's songs, a tapped song plays its shelf, and other items open their own screens. Subscribe toggles the subscription. |
| Playlist | The phone's `PlaylistViewModel`. It plays in playlist order and ignores the phone's sort setting. Save is hidden for local playlists. |
| Podcast | The phone's `PodcastPager`, held by `TvPodcastViewModel` so the pages survive the back stack. Play and Shuffle load every episode first. |
| History | The phone's `HistoryViewModel`, with the same remote-device checks when playing. It has no Save button. |

The shared view models publish through Compose state. `startTvSnapshotNotifications` applies pending state changes in `TvActivity`, because no composition does it on TV.

Nothing opens the history screen yet; the Library screen is meant to call `openTvDetail(TvDetailTarget.History)`. Item menus, track selection and editing are not available on TV.
