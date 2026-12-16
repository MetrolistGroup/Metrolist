# Android TV

`TvActivity` hosts a view-based Android TV interface built from XML layouts and fragments instead of the shared Compose screens. It lives in `androidApp/src/main/kotlin/com/metrolist/android/ui/tv/`, and its `tv_*` resources are in `androidApp/src/main/res/`. The Compose TV behavior behind `LocalIsTv` is unchanged and remains the launcher target. No `LEANBACK_LAUNCHER` alias points at `TvActivity` until its screens are complete.

## Navigation

A top tab strip (`TvTopTabStrip`) and a now-playing bar replace the navigation rail and bottom bar. Left and right move between tabs, Center selects one, and the first and last tab keep focus inside the strip. Back moves focus from the content to the strip, and Back on the strip finishes the activity.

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

## Player and queue

`TvPlayerFragment` and `TvQueueFragment` use the phone's `PlayerViewModel` (a Koin singleton), so playback, likes, queue edits and lyrics providers are the same as on the other platforms. The TV classes only render its state.

### Opening and closing

The now-playing bar sits under the content and shows the current track. Move focus down to it and press Center. The Info key opens the player from anywhere. Nothing opens while the queue is empty.

The player and queue are pushed onto a full-screen overlay (`tv_overlay`) in `TvActivity`. While the overlay is open, the tabs and content are invisible and cannot take focus. Back pops one screen: queue to player, then player to the previous screen. `TvActivity` remembers the focused view when the player opens and gives it focus again when the overlay closes, so Back lands on the card or bar that opened it. If that view is gone, focus goes to the selected tab.

### Player

Large artwork, title, artist, a time row with a seek bar, and a labeled controls row: Previous, Play or Pause, Next, Repeat, Shuffle, Like, Queue and Lyrics. Repeat shows its mode, and Shuffle and Repeat dim when off. The seek bar is the stock framework `SeekBar` with no custom thumb or track. Left and Right seek by the seek duration from Settings (10 seconds by default), and holding a key seeks by three times that every fifth repeat. `TvSeeker` adds up rapid presses until the player reports the new position.

### Lyrics

The Lyrics button replaces the artist line with large lyrics loaded through `PlayerViewModel.loadLyrics`, so providers, caching, offsets and the user's provider order apply. Line-synced and word-synced lyrics highlight and center the current line, and word timing is not animated. Unsynced lyrics have no active line, and the list takes focus so Up and Down scroll it. Translations and romanization are not shown.

### Queue

Center grabs the focused track, Up and Down move it one place, Center drops it, and Back puts it back where it was. A long press on Center, or Menu, plays the focused track. Each move edits the live queue through `PlayerViewModel.moveQueueEntry`, and `TvQueueMovement` from the shared Compose queue decides the target. Rows with a negative entry key are not movable, and Listen Together guests cannot grab. Their Center plays the track.

### Media keys

`TvActivity.onKeyDown` handles Play/Pause, Play, Pause, Next, Previous, Fast forward and Rewind on every screen. Fast forward and Rewind seek like the seek bar.

This interface has not been run on a device or emulator.
