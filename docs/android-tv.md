# Android TV

`TvActivity` hosts a view-based Android TV interface built from XML layouts and fragments instead of the shared Compose screens. It lives in `androidApp/src/main/kotlin/com/metrolist/android/ui/tv/`, and its `tv_*` resources are in `androidApp/src/main/res/`. The Compose TV behavior behind `LocalIsTv` is unchanged and remains the launcher target. No `LEANBACK_LAUNCHER` alias points at `TvActivity` until its screens are complete.

## Startup

`TvActivity` follows the same entry path as `MainActivity` (see [Android startup](android-startup.md) and [crash recovery](crash-recovery.md)):

- `attachBaseContext` wraps the locale through `App.recovery`.
- A loading view shows until `App.startup` finishes. During a backup restore it shows the restore message, and the activity recreates itself when startup completes.
- A pending crash report is handed to `CrashActivity` once the window has focus, and a startup failure is captured by `App.recovery`.
- Fragments are created only after startup. The activity drops the framework's saved fragment state so a recreated activity cannot build screens, and read the database, before then. It keeps its own selected tab and incoming intent.
- The Discord callback is consumed, Device Connect is restored and an incoming video is resolved and prefetched as in `MainActivity`.
- Without completed onboarding the tab strip stays hidden. The content region, session restore and playback binding start once onboarding is done.

The overlay container (`tv_overlay`) holds full-screen flows. While it is visible the tab strip is `GONE`, so it cannot take focus, and Back closes the overlay.

Incoming intents are handled for playing a video or a search, voice search, login and update details. Other destinations (albums, artists, library, settings, backup restore and so on) are dropped until TV has screens for them.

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

## Onboarding

`TvOnboardingFragment` runs the phone's steps with XML views: welcome, library migration (when a legacy installation exists), crash reports, notifications and finish. It uses `LegacyInstallMigration` and `App.completeOnboarding`, and `TvOnboardingViewModel` keeps the page across configuration changes. Every action is a focusable button, and the first one has focus on each page. Back goes to the previous page, and Back on the first page leaves the app. Finish offers Log in, which opens the login screen after onboarding.

The language/lyrics and playback pages are not shown, because they are Compose settings pages that cannot be checked without a device. The defaults apply until TV has a Settings screen. There is no Restore from backup action on TV, because the restore screen needs a system file picker that most TV devices lack.

## Login

`TvLoginFragment` hosts the phone's `LoginScreen` and `TokenLoginScreen` in a `ComposeView` with `LocalIsTv` set. No new flow was added. `LoginScreen` shows its TV warning first, then the Google sign-in WebView, and the warning offers token login. D-pad navigation of Google's pages cannot be guaranteed and was not tried on a device: a keyboard or mouse may be needed for some fields, and token login is the fallback. After a successful login the fragment restarts `TvActivity` in a new task so every screen reads the new account. `LoginScreen` gained an optional `onLoginCompleted` parameter for this; without it, it still relaunches the launcher activity.

## Update and error prompts

`TvUpdatePrompts` shows the startup update check as framework dialogs, so every button is focusable and the first one has focus. It follows `AppUpdateManager.state` through download, install and failures (Retry or Cancel). The hourly re-check and the release notes after an update are not part of the TV host yet.
