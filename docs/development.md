# Development

## Set up a checkout

Use Eclipse Temurin 25.0.5.1+2 or a newer Java 25 update, including for the IDE's Gradle JVM. Android-only builds also accept other JDK 25 vendors, including Debian OpenJDK. Desktop packaging still requires Temurin, or Microsoft OpenJDK on Windows ARM64. Java and Kotlin bytecode target 21; the desktop runtime is Java 25. For a custom JDK location, set Gradle's `org.gradle.java.installations.paths`.

Gradle and desktop packaging reject Java 25 builds older than 25.0.5.1 because of [CVE-2026-114938](https://adoptium.net/news/2026/11/temurin-november-2026-cspu-java4shell/). Upgrade an installed older JDK before building. Daemon provisioning downloads and `scripts/deps.sh` install the patched release; CI checks for the latest Java 25 update instead of accepting an older runner cache entry.

JVM tests and desktop launchers enable native access for Skiko, JNA, SQLite and Conscrypt. They allow the Unsafe memory access that protobuf and DataStore use on Java 25.

`gradle.properties` caps the Gradle daemon at 4 GB of heap and 1 GB of metaspace, runs Kotlin in that daemon, limits builds to 4 parallel workers and stops idle daemons after 30 minutes. Android lint and Kotlin/Native compilation also run inside the daemon, so a full Android, desktop and iOS check with more workers or less heap can fail with `GC overhead limit exceeded` even when the machine has free memory. Override these values in `~/.gradle/gradle.properties` instead of editing the shared file. If combined checks exhaust the heap, increase `org.gradle.jvmargs` for that invocation and use `--no-parallel`.

Kotlin and the Compose compiler share the catalog's `kotlin` version. Common-source edits may compile non-incrementally, and fresh CI checkouts always do. KLIB cross compilation is disabled because the iOS cinterop requires Apple SDKs; build iOS targets on macOS. If a local build misbehaves after changing an expect/actual pair, clean `:shared`. Read [build-performance.md](build-performance.md) before changing compiler or heap settings. A no-op build does not measure performance after a source edit.

To diagnose a slow build, add `--profile --no-scan -Pkotlin.build.report.output=file` to collect task times and Kotlin rebuild reasons. Compare an unchanged second invocation with an edit to common sources, and note the command, RAM, whether it followed a clean or a source edit, and which file changed.

From the repository root:

```bash
git submodule update --init --recursive
./scripts/setup-hooks.sh
```

`metroproto` supplies the shared protocol definitions; coordinate schema changes in its upstream repository. `opusDecoder` needs its `libopus` submodule for native builds.

Install Android SDK Platform 37.2, as required by the Android modules and Navigation3, accept its licenses and set `sdk.dir` in the untracked `local.properties`. `./scripts/deps.sh` can provision Temurin 25 and the Android SDK on Linux and macOS. On Windows, install both manually; the script rejects Windows. Use current command-line tools with the `android` CLI, which replaces `sdkmanager`. `buildOpusJni` uses `android sdk install` to install its pinned NDK and CMake when missing.

## Build and run

### Android

```bash
./gradlew :androidApp:assembleStandardDebug
adb install -r androidApp/build/outputs/apk/standard/debug/androidApp-standard-debug.apk
```

Use a connected device or booted emulator running Android 7 or later. Releases use one universal APK; ABI splits are unsupported.

Debug APKs include unshrunk code and debugging dependencies, so compare release APKs when measuring shipped size. Incremental ZIP packaging can retain unused bytes; delete the APK output directory and package again before comparing sizes.

### Desktop

```bash
./gradlew :desktopApp:run
./gradlew :desktopApp:build
```

The second command runs desktop checks but not shared tests. Linux login needs system WebKitGTK libraries. Audio decoding uses the bundled FFmpeg libraries. See [desktop.md](desktop.md) for platform prerequisites, packaging and troubleshooting.

### iOS

Use macOS with Xcode, its command-line tools and an installed iOS Simulator runtime. Boot a simulator before using `--run`.

```bash
./scripts/build_ios.sh --sim --run
```

The script builds the shared Kotlin framework through the Xcode project and copies the simulator app to `dist/Metrolist.app`. Open `iosApp/iosApp.xcodeproj` to debug the Swift host or configure signing. Direct Xcode builds and the script both derive bundle version metadata from `appVersion` through `scripts/ios_version.sh`.

```bash
./scripts/build_ios.sh --ipa
```

This produces an unsigned `dist/Metrolist.ipa`. It needs signing or a sideloading tool before device installation. Linux can compile shared iOS sources but cannot build or run the Xcode app.

## Find the code for a change

See [AGENTS.md](../AGENTS.md#modules) for modules and source sets. Put reusable logic in `shared`; keep platform APIs and native lifecycle handling in their platform source sets. Desktop Kotlin is under `desktopApp/src/jvmMain/kotlin/`, but its resources belong in `desktopApp/src/desktopMain/resources/`. The iOS Swift host is under `iosApp/`; its shared Compose entry point is `shared/src/iosMain/kotlin/com/metrolist/shared/MainViewController.kt`.

| Change | Start here |
| --- | --- |
| Screens and components | `androidApp/src/main/kotlin/com/metrolist/android/ui/`, `desktopApp/src/jvmMain/kotlin/com/metrolist/desktop/ui/`, and `shared/src/commonMain/kotlin/com/metrolist/shared/ui/` |
| Screen state and loading | `shared/src/commonMain/kotlin/com/metrolist/shared/viewmodels/`; Android also has wrappers under `androidApp/.../viewmodels/` |
| YouTube requests and parsing | `shared/src/commonMain/kotlin/com/metrolist/shared/api/YouTubeRepository.kt` and the adjacent API operations; stream extraction is under `shared/.../youtube/` |
| Database entities and queries | `shared/src/commonMain/kotlin/com/metrolist/shared/db/`, starting with `MusicDatabase.kt` |
| Preferences | `shared/.../constants/PreferenceKeys.kt` and `shared/.../settings/Settings.kt` |
| Playback | Shared `ui/playback/PlaybackController.kt`, Android `playback/PlayerConnection.kt`, desktop `state/playback/`, and shared `iosMain/.../playback/` |
| Casting | `shared/src/jvmSharedMain/kotlin/com/metrolist/shared/cast/` |

For example, Android's `ui/screens/HomeScreen.kt` uses the Android `HomeViewModel`, which wraps the shared `HomeViewModel`. The shared class loads API data through `YouTubeRepository` and reads local state through `MusicDatabase`. Follow a screen's imports rather than assuming every platform uses the same wrapper. Koin registrations are in the platform `di/` directories and shared `youtube/di/SharedModule.kt`.

## Make and check a change

- Follow the surrounding implementation. For a preference, define its key in `PreferenceKeys.kt`, expose it through `Settings` and read it through `Settings.shared`.
- Add UI text to the shared catalog and follow [strings.md](strings.md). Derive content locale from settings or the system, never a hardcoded language fallback.
- Update tests for changed backend behavior. Shared tests live under `shared/src/commonTest/` and `shared/src/desktopTest/`; Android and desktop app tests are under their `src/test/` and `src/jvmTest/` directories. Do not add UI tests.
- Run the affected platform's [checks](checks.md). Format changed Kotlin with `ktlint --format` or the module's `ktlintFormat` task, then review the result.
- Use Conventional Commits and `<type>/<short-kebab-case-description>` branch names. Do not bump `appVersion` in a feature or fix; it triggers releases.

## PR disclosure

Every PR body must include a visible `AI usage:` line naming all AI models used to author or modify its code or documentation, including later agent edits. Include model versions when known. An editor or agent name alone, such as Cursor or Codex, does not identify the model. Do not guess an identity that the tool does not expose. If no AI authored any changes, write `AI usage: No AI was used.`

The [PR disclosure workflow](../.github/workflows/pr-ai-disclosure.yml) comments when the declaration is missing or unfilled and updates its existing comment when a declaration is provided. Do not approve or merge until the required disclosure is present and complete. The automated check verifies the declaration's presence, not whether the author named the models truthfully.

## Icons

Metromallow is a bundled alternate icon on Android and iOS. It keeps the original artwork, the `METROMALLOW` preference and the Android `MainActivityMetromallow` launcher alias.

Rainbow Aurora and Rainbow Spectrum keep the IDs `PRIDE_SPECIAL` and `PRIDE_SPECTRUM` on Android and iOS. The Android launcher aliases and iOS asset names stay the same so existing selections survive an update.

Gradient Dark, Gradient Light, Train Black and Train White are bundled alternate icons on Android and iOS. Their original files from the user-supplied `Metrolist Iconist.zip` pack live in `assets/app-icons/gradient/{dark,light}/` and `assets/app-icons/train/{black,white}/`. Train White's supplied background is a PDF; its full SVG also contains the white background used by the app. Gradient Dark keeps the `GRADIENT` preference, Android `MainActivityGradient` alias and iOS `GRADIENT.appiconset` so existing selections survive an upgrade. Desktop has no alternate-icon selector.

Render each `foreground.svg` and `full.svg` with `rsvg-convert -w 512 -h 512`, then encode them as lossless WebP for Android's `drawable-nodpi` resources. Adaptive and legacy launcher foregrounds use 12% insets for Gradient and 14% for Train to keep the main glyph about 52 dp tall on the 108 dp canvas; picker previews use the full artwork. Keep each monochrome vector's scale and translation in sync with those insets. Render each `full.svg` at 1024 px and convert it to an RGB PNG for the matching iOS app icon set.

Neural Aero and Neural Synth are bundled alternate icons on Android and iOS. Their source is a single 2x2 JPEG sheet. Each tile was cropped at its native 695 px, its rounded corners extended from the surrounding artwork, and the result downsampled once to 512 px for `drawable-nodpi`; nothing was upscaled. The artwork carries its own background, so each picker preview and pre-26 legacy launcher icon uses the full bitmap. Adaptive launcher icons use the same bitmap inside an 18% inset foreground wrapper over a matching gradient or solid `background` layer, keeping the complete artwork inside the launcher's safe mask instead of cropping and enlarging it. iOS uses 1024 px images in matching asset catalog sets.

Android's Original icon matches the README icon (`fastlane/metadata/android/en-US/images/icon.png`). The picker, the adaptive icon and the legacy launcher icon share `ic_launcher_foreground.xml` and `app_icon_original_background.xml`; themed icons use `ic_launcher_monochrome.xml`. Below API 31 it is a white glyph on black. On API 31+ `values-v31/colors.xml` uses the wallpaper's primary container and on-primary-container colors, like the About screen logo. Desktop's `logo.*` files and iOS's `AppIcon.appiconset` use separate artwork.

Shared UI glyphs in `shared/src/commonMain/kotlin/com/metrolist/shared/ui/icons/` come from Google's [Material Symbols SVGs](https://github.com/google/material-design-icons/tree/10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7/symbols/web) under the [Apache 2.0 license](https://github.com/google/material-design-icons/blob/10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7/LICENSE), included at `assets/material-symbols/LICENSE`. `scripts/generate_material_symbols.py` pins that revision and maps property names to SVG names. It uses weight 400, grade 0 and optical size 24. Filled uses the Outlined family with `fill1`; Rounded keeps each entry's fill. `FavoriteBorder` always stays hollow. `Movie` and `PictureInPicture` map to `smart_display` and `picture_in_picture_alt`. The script also covers auto-mirrored entries and the Explicit, Saved, Liked and Downloaded status badges, keeping their mirroring, sizes and colors.

Run `python3 scripts/generate_material_symbols.py regen`, then `verify`. To refresh upstream, pass `--revision <full-commit-sha>`, update `UPSTREAM_REVISION` and record that SHA in the commit body. Paths use the 960-unit grid and `materialSymbol` translates them down by 960. The script normalizes Google's 24-unit SVGs with fontTools. Run `python3 scripts/test_generate_material_symbols.py` and the shared desktop icon test after changing the generator.

The `taskbar` command refreshes Windows' four 75 px ICO glyphs under `desktopApp/src/jvmMain/resources/` with `rsvg-convert` and Pillow, keeping their black outlines, white interiors and PNG encoding. Windows title-bar glyphs in `WindowsWindowFrame.kt` use platform-native artwork. Tray and launcher logos, the eight `MetrolistIconsBrand` marks, iOS app-icon assets and Android notification and widget drawables are separate artwork.

## Navigation

Android's standard and retained-root navigation hosts scope Playlist, Album, Artist, Browse and About Artist ViewModels, and the built-in history playlist's HistoryViewModel, to their entries. Back keeps their stores and saved UI state for Forward. New navigation discards forward history and clears abandoned stores after outgoing content leaves composition. Root and player ViewModels use the activity scope. Forward history saves each route's source tab across recreation. Discarding a detail entry cancels loading and collectors. Playlist and history edits, artist subscriptions and automatic download preparation run in the application scope; their result callbacks stop when the ViewModel clears. Clearing a playlist entry commits its pending drag reorder. Queued downloads belong to the download manager.

New album routes save the album ID and artwork source. The unused gallery field stays readable for existing saved routes.

The Android build rewrites navigation3-ui's `NavDisplay` so a scene without a recorded z-index animates as z-index 0. In 1.3.0-alpha06, `NavDisplay` still drops the z-indices of settled scenes that `AnimatedContent` can still build transitions for, and the lookup crashed with `There is no key AnimatedSceneKey`. Remove `NavDisplayZIndexFallback` from `androidApp/build.gradle.kts` once a navigation3 release fixes this.

Desktop uses the same navigator with a separate page host. Neither desktop nor iOS calls `toEntries`. iOS artist, album and browse loaders belong to live back-stack entries, so Back reuses loaded pages; popping an entry cancels its work, and session or content-locale changes replace retained detail state. Desktop reuses a retained album only when its ID and session match; explicit refresh reloads it.

Android requires a second completed Back within two seconds to exit from the start destination. In-app navigation and overlay dismissal take one Back. Leaving the start destination, expanding the player or pausing the activity clears a pending exit confirmation.

Appearance settings offer Home, Search, Library, Tracks, Favorites, Artists, Albums and Playlists as launch destinations on Android and desktop. Favorites opens the liked-song collection above Library in the navigation stack. Launching a library filter starts with that filter; restoration within a running session keeps the current destination.

Slim bottom navigation hides every tab label, including the selected tab, and uses a 56 dp content height above system insets. Screen readers keep each tab's name and selected state. Wide navigation rails keep their labels.

## Adaptive layout

Layouts follow Material 3 breakpoints: compact below 600 dp, medium from 600 dp, expanded from 840 dp, large from 1200 dp and extra-large from 1600 dp, with compact height below 480 dp. `calculateAdaptiveLayout` in `AdaptiveNavigationScaffold.kt` picks the navigation for Android, desktop and iOS from the window's breakpoints, not its orientation. Compact widths get a bottom bar. Tabletop posture keeps a bar on the flat half. Every other width, including a short landscape phone, gets a rail. Force bottom navigation and slim navigation apply on top of that choice.

Screens read the breakpoint of their own container with `Dp.widthBreakpoint`, so a screen inside a pane or beside a rail lays out for the width it actually has. Avoid raw dp thresholds for layout changes; component fit checks, such as whether a search field has room for its wide variant, may keep their own sizes. `ContentMaxWidth` caps wide content at 1400 dp.

`AdaptivePanes` places two co-planar panes, either a fixed 360 dp pane beside a flexible one or an even split. When a separating vertical hinge crosses the row, as on a book-posture foldable, the panes meet at the hinge. Settings, album and playlist headers, their loading placeholders and Listen Together use it. `hasRoomForTwoPanes` allows two panes from expanded width, and from medium width when the height is compact. `HingeSplitState.splitsPanes` also allows them wherever a separating hinge leaves 280 dp of the container on each side. `prefersHorizontalShelves` gives Home a horizontally scrolling speed dial from medium width or at compact height. The library grid uses its fixed column count only at compact width and adds columns of the same cell size above it.

## Input and focus

Android and shared mobile click targets use `FocusOutlineProvider` and `Modifier.focusOutline` for keyboard and D-pad focus. The outline uses the theme primary color with a contrasting stroke, stays inside the target and disappears in touch input mode. Custom rows and player controls reuse the same renderer; Material controls use their own indications. Carousel focus groups keep shelf items together during directional navigation.

The shared secondary-click detector reads unconsumed pointer-down events directly, because Compose's desktop `awaitFirstDown` filters for the primary mouse button. Verify right-click menus on Library grid and list items and playlist song rows, including under XWayland.

Android media menus follow the invoking input, not the navigation layout: mouse and trackpad presses open cursor-positioned menus, touch presses open sheets.

Song and artwork carousels have no horizontal scrollbars. Only desktop Home rows show previous/next buttons. Desktop rows support Shift+wheel, horizontal touchpad scrolling, mouse dragging and keyboard navigation; unmodified vertical input scrolls the page. See [desktop scrolling](desktop.md#scrolling) for platform checks.

Android selects desktop mode for desk/DeX windows and for large windows with a mouse. Touchpad-only keyboard covers keep tablets on the mobile layout. Desktop mode uses the desktop player bar when the window's smallest width reaches Material's 600 dp medium-width breakpoint. Landscape phones keep the mobile mini-player even when Android reports a pointer device.

The Android manifest retains v13's audio app category and explicit `resizeableActivity="true"` on `MainActivity`. Android distinguishes declared resizing from resizing inferred from the target SDK. [Samsung recommends an explicit declaration for multi-window support](https://developer.samsung.com/samsung-dex/modify-optimizing.html). Launcher aliases inherit the target activity's resizing support. Keep these declarations when changing Android entry points.

Android 15+ windows with a mouse or touchpad place search and the account menu in the transparent system caption bar at every width; narrow captions use a search icon. Touch-only floating windows keep the account menu in the app bar and place content below the caption. Home and Library count the caption inset once. The layout reserves the system-reported app-menu and window-control bounds; only interactive app controls exclude caption drag gestures.

Player-driven keyboard suppression in Android search uses actual expansion; transient sheet progress during keyboard resizing must not dismiss the keyboard. TV navigation focus stays blocked while the player is expanding.

### Android TV

Long-press a queue track and choose **Move**. Up/Down moves the grabbed occurrence; OK places it, and OK on another row picks that row up without leaving movement mode. Back places a grabbed track, then exits movement mode. **Multi-select** enables row selection; Right or a long press opens a side menu with playlist, remove, download and like actions. Sleep timer, shuffle and repeat are in the queue menu as well as the main player. TV uses these menus instead of the touch queue lock and floating toolbars. Verify long queues, duplicates, first and last rows and bulk actions with a remote.

The TV queue takes D-pad focus after its opening animation settles and returns focus to Play/Pause after closing.

The lyrics **Sources** search dialog opens the keyboard only when a field is activated with OK. Up/Down moves through the title, artist, online search and Search controls. The keyboard's Search action submits the same validated query as the Search button.

## Player

If Android playback starts before application infrastructure is ready, the service stops without initializing playback. Task removal and destruction on this path must not resolve injected dependencies; destruction still cancels its coroutine scopes.

Android task removal uses the app's playback lifetime observer, not Media3's default immediate shutdown for non-playing sessions. With Stop music on task clear disabled, buffering, playback preparation and remote-session demand keep the service alive. When demand ends, shutdown waits 60 seconds and is canceled if playback resumes or the task returns. Enabling the setting still stops playback after task removal.

Android and the shared iOS host keep the mini player and full player in one persistent `BottomSheet`, using the theme's default spatial spring for expansion, collapse and drag settling. The iOS scaffold reserves the mini player's measured slot, including navigation and safe-area spacing. Expressive moves its player clearance from outer route padding into scroll content padding. Android draws its mini player over content and reports clearance through list padding. The sheet draws one opaque container from the mini player surface's measured bounds, color, border and shape, including Expressive corner smoothing. Bounds and corners interpolate with sheet progress; contents fade through using the theme's fast effects spring. Expanded content is not placed while transparent. The hidden mini player keeps its layout for measurement inside an empty clip with drawing, pointer hits, focus and accessibility disabled. Modern and Expressive mini-player styles keep their selected presentation in tablet-sized windows, including with pointer input. Vintage retains its wide controls in desktop layouts.

Android and iOS full players show Cast in the top bar when available and Queue and Lyrics at the bottom. Android TV hides Cast and player Share controls in every layout. Song menus on TV omit Share and divide the primary row between the remaining actions. Standard and Vintage put Sleep timer, Shuffle and Repeat in connected bottom buttons. Classic puts Repeat, Previous, Play/Pause, Next and Like in its main row, Sleep timer between Queue and Lyrics, and Shuffle in the queue. Tablet layouts and the narrow pane beside a landscape queue use the connected buttons, omitting Shuffle for Classic. All timer buttons open the same dialog and control the same session state. The iOS host disables casting.

Touch windows at least 600 dp wide and 320 dp tall use the two-pane player when wider than tall, including tablets whose height exceeds 600 dp. Artwork and bottom actions occupy the left pane; metadata, the seek bar, transport controls and overflow occupy the right. Artwork fits the space above the action row. In touch windows, metadata, the seek bar and transport controls form one vertically centered group, with a smaller gap in windows under 520 dp tall. The phone sheet background fills the cutout area, with safe insets on content and the mini player. TV keeps its existing layout selection. Landscape and tablet layouts reserve the bottom row outside the scrolling player content. Connected buttons overflow when the row is too narrow; Classic measures its labels and fits an active countdown into the remaining space. Rotation resets layout-dependent visibility offsets, and cancelled sheet drags return to the current anchor dimensions.

The portrait player moves one animated album-cover renderer between the artwork and lyrics thumbnail inside the shared element. Static and animated artwork keep the same bounds transition. Lyrics thumbnails use `ComponentShapes.SmallThumbnailShape`, and lyrics action buttons have transparent containers. The collapsed phone queue toolbar keeps its drag and tap region without a visible handle.

The sleep timer uses a fixed-size dialog window on touch platforms. Its surface fills the available width with 24 dp margins, up to 560 dp, and follows predictive Back. The timer shows the duration and time-of-day mode buttons above the wheels, and the End of song and End of playlist chips and both options below them. After you save, the bookmark is filled until you change the mode, a wheel or either option. TV keeps its previous dialog width.

Landscape queues use the same sheet state and vertical motion as portrait, docked to the end side at up to 480 dp and half the window width. The player stays interactive in the remaining space. Narrow panes show lyrics above the controls.

Standard play/pause labels use titleLarge and shrink to fit longer translations. Full-player primary-control heights match across Standard, Classic and Vintage in each layout. Android's Vintage mini-player uses 8 dp artwork corners and a filled secondary-container Next button.

Each artist name in the shared Now Playing line opens that artist. Separators and names without a usable artist ID are not clickable. Each linked name has its own screen-reader action and focus target. On desktop, selecting an artist closes the expanded player.

The shared mobile player shows only the song/video toggle spinner during a visible video-mode transition; the play button stays disabled while playback loads. When the toggle is hidden, loading shows on the playback controls or overlay.

The shared full player, Android desktop-mode bar and desktop fullscreen-video controls hold a released seek target until both the sampled and rendered positions are closer to the target than to the pre-seek position. This accepts overshoot and keyframe snapping without accepting the old position. Timers show the same target. A new drag, track, duration or seek-permission change clears the hold; a five-second timeout releases it if the backend rejects the seek.

Android video preload promotion updates video mode before publishing the new song, including manual Next, end of file and crossfade. Queue and recovery resources keep the audio-to-video counterpart map, so switching back to Song uses the matching audio timestamp.

### iOS playback

iOS playback uses AVPlayer time observers and KVO for readiness, rate, buffering and output-volume changes. Progress samples run every 250 ms of media time while the mobile UI is resumed and every 5 seconds otherwise; paused players remove their periodic observer, and stalled players need no polling loop. Media-time boundaries trigger preparation, silence skips, crossfade entry and corrected endings independently of that cadence. Only active gain ramps get fine updates (20 ms for crossfade, 500 ms for end-of-song sleep fades), without publishing progress to the UI. Volume and sleep-timer gain changes read the native position to keep crossfade progress between samples. Sync, seeks and persistence read the native position on demand. The `playbackObservation` cinterop protocol exposes the Objective-C KVO callback to Kotlin; observers belong to each player or item and are removed on replacement or release.

iOS screen privacy covers app content while the app is inactive and during screen recording or mirroring. It cannot prevent ordinary screenshots.

## Queue

Queue rows show the title, artist and duration without source subtitles. Source metadata still controls recommendations, auto-mix and the suggested section. Rows fill missing durations from the song database, including Cache, Downloaded and incomplete restored or transferred queues; known incoming durations take precedence.

The shared queue header and rows use a 12 dp horizontal inset, 12 dp corners and 4 dp gaps. The desktop header's top corners match the panel's 16 dp radius. When unlocked, rows without a reorder handle reserve its space so artwork and text align.

Legacy shuffle is on by default. It puts the current occurrence first and randomizes every other explicit occurrence, including played songs. Generated recommendations and auto-mix entries stay afterward in order so shuffle does not mix them into a playlist or downloaded collection. The queue shows the reordered list directly instead of a Media3 shuffle permutation. With Legacy shuffle off, shuffling keeps the current occurrence and played history, randomizes only upcoming explicit entries and keeps generated and auto-mix entries afterward in order. Both modes preserve duplicate occurrences and active playback. Disabling shuffle restores the canonical order of unplayed entries. Changing the setting applies the next time shuffle is enabled.

Playlist and album **Shuffle** actions put a random song first and shuffle every other occurrence into the upcoming queue, including through Device Connect. With **Persistent shuffle**, selecting a song in a new queue keeps shuffle active and starts that occurrence; Android Auto follows the same policy.

Tapping a search result inside a playlist, album or stored collection queues the whole collection in its current sort order and starts at that occurrence. Search only filters visible rows; Downloaded-playlist filters still limit the collection. Album Play all, Shuffle, selection controls and album menus use the same initialization as tapping an album track. On iOS, album queues keep a radio seed so playback can continue into recommendations. Android built-in collections, including Downloaded, start finite queues; with automatic loading off, playback stays within the collection.

**Keep paused when changing songs** is off by default. When on, local skips and selections keep an existing pause; a first song still plays. End-of-track transitions, Cast and remote commands are unaffected.

Start radio for the current song keeps its audio and position while replacing the queue. It resumes a paused song unless **Keep paused when changing songs** is on; the system media Start radio action always resumes it. While casting, the receiver keeps its playback state. A different seed starts from the beginning. On Android, Start radio turns repeat off so recommendations can populate the queue.

With **Classic recommendations** enabled, radio first asks `/next` with the video id alone and retries with the song's mix only if the response contains just the seed and has no continuation. It keeps YouTube's recommendation order without skipping previously recommended songs, and serves the rest of a fetched page before requesting the next one. Continuations belong to the mode that fetched them; changing the setting mid-queue restarts the feed in the selected mode. Songs related to qualified plays are stored locally to feed Home Quick picks; seeds without a YouTube id, such as local files, skip that fetch.

Desktop manual Next can promote an already prepared successor with the chosen play/pause intent. Active crossfades and podcasts use ordinary advancement so cancellation and resume positions apply.

Android and desktop **Add to queue** and **Play next** respect **Prevent duplicate tracks in queue** when starting an empty or dismissed queue: the first occurrence of each track is kept in batch order. The first track is prepared paused.

Dragging a selected queue or playlist row moves all selected occurrences together in order. Playlist reorder mode keeps the selection. Playlist database and YouTube edits commit the final order at drag end; queue edits keep the current playing occurrence. On TV, menu moves scroll to the moved occurrence; other platforms keep the viewport fixed.

**Pause when media is muted** (Android and iOS) responds only to an unmuted-to-muted media-volume transition during playback. Starting or resuming at zero volume keeps playing. Unmuting resumes playback this setting paused; disabling the setting cancels that pending resume. Desktop does not implement it.

## Android Auto and system controls

Android Auto hosts with Car App API level 8 or later show the templated media UI from `MetrolistCarAppService` ([templated media apps](https://developer.android.com/training/cars/apps/media)). Its screens browse and play through an in-process Media3 `MediaBrowser` on `MusicService`, so they use the same folders, queues and settings as the media browser. The home screen previews pinned driving playlists and Home as grids above all root folders. Pages fit the host content limits, and a **More** row opens the next page. Every browse screen has the Media Playback action and a search button that opens a `SearchTemplate` over the media browser's library search. The `SHOW_MEDIA_PLAYBACK` intent opens the `MediaPlaybackTemplate`, which shows a loading template until the session token is registered. Its queue button lists the current and upcoming songs with **More** rows for later pages, and choosing one skips to it. Creating the car session starts `MusicService` once app startup, including a pending backup restore, has finished, and registers `MusicService.compatSessionToken` for the dashboard media card even when no screen opens. The session registers the token again each time it starts, because the host drops a registration that arrives before it is reachable. Artwork reaches the host through `MediaArtworkProvider` while the car session is open. The **Driver-focused car screens** setting disables the service component so Android Auto uses the media browser instead. Android Automotive OS keeps the media browser.

Android Auto lists **Shuffle** as the first row of playlists, albums, Liked songs and Downloads. It starts at a random song with shuffle on; song IDs keep their collection positions.

**Add to queue** appears on songs in Home, History, Library and playlists when the host supports browse actions. It uses the queue handler, filters unavailable offline content and respects Listen Together guest locks. Browse actions require a positive `ControllerInfo.maxCommandsForMediaItems`, which a legacy host supplies through `BROWSER_ROOT_HINTS_KEY_CUSTOM_BROWSER_ACTION_LIMIT`. Media3 publishes the action definitions on the root and supported action IDs on song rows; the app does not gate them by Auto version. Each root request logs `browsableOnly` and `maxCommandsForMediaItems` to `PlaybackEventLog`. Play next is not advertised. See [custom browse actions](https://developer.android.com/training/cars/media/create-media-browser/custom-browse-actions) and [Media3 item commands](https://developer.android.com/media/media3/session/serve-content#command-buttons-for-media-items).

The **Quick-add playlist** setting selects an editable saved playlist for the now-playing **Add to playlist** button, which uses the shared playlist mutation path with YouTube sync and duplicate checks. An unset or deleted destination prompts for configuration. Android Auto settings are available on phones too.

Auto playback requests keep their resolved metadata until the session applies them, even if the metadata cache evicts it. Indexed queue selections cancel pending Auto requests so a late result cannot override them. Queue selection accepts occurrence-specific media IDs. Transport-only controllers can select an existing queue entry but cannot replace the queue or browse. Offline, resuming or selecting a queue entry keeps the whole queue and starts at the next downloaded entry; later transitions skip songs that are not downloaded.

The **Search song playback** setting picks what plays for a song chosen from Android Auto search: the full result queue, only the selected song, or a delayed radio mix. Single-song stamps the coordinator queue session so bootstrap and autoload skip it. Radio starts a mix from the committed playback song once playing. The mode travels in the request gate and applies only when that request installs a queue; rejected or intercepted selections arm nothing, and a newer selection cancels a pending waiter.

The **Voice search name conflicts** setting decides whether a name matching both a song and an artist starts the song or the artist's songs.

The YouTube playlists folder reads saved remote playlists without a network request while offline. If an online listing fails before returning anything, it falls back to stored playlists; a successful empty listing stays empty.

Android voice playlist requests skip unavailable or blocked songs and page until a playable occurrence is found or the cursor ends, keeping duplicates and the unfiltered cursor.

The Android media session offers standard Previous by default. Enable **Replace Previous with Like** in Settings > Player and audio > Misc to request Like in the main row and Previous as the first extra action. Previous uses the standard player command when the host displays the extra action. Hosts that use only the legacy skip flags can omit Previous while Like occupies that slot. Repeat cycles off, all and one. Shuffle follows Repeat in overflow and Android Auto actions.

Verify Android Auto changes on a head unit or the Desktop Head Unit.

## Account

Tapping the version in the account menu or account popup copies a support summary in English. It includes the app version, OS build, device model, sign-in and integration status, saved crash count and Devtools playback override. It contains no account names or credentials. An unreadable crash store is reported as unavailable.

Android YouTube sign-in keeps HTTPS redirects and popup handoffs inside its login WebView, including institutional identity providers used by Google Workspace accounts. URLs with credentials, nonstandard ports and external schemes such as `intent://` and `market://` are blocked. Credential extraction uses page-scoped JavaScript callbacks restricted to the YouTube Music origin, without exposing a native JavaScript bridge to sign-in pages. Verify personal and Workspace sign-in with Chrome and YouTube Music installed, including the institution's SSO page and return to YouTube Music.

Switch Channel waits for an explicit choice before saving credentials. Multiple discovered channels use the app's channel picker. With zero or one channel, or after a discovery failure, the login browser stays open: choose the channel in YouTube Music, then press **Complete sign-in**. Canceling leaves the stored session unchanged.

The shared account popup opens Switch Channel from the profile picture. The account chip holds the logout button and its confirmation. A token-login row sits below the chip. Android, desktop and iOS share one plain-text token editor; the Show token switch starts off each time and hides the editor. Save changes parses the text with the token parser and verifies the session before replacing stored credentials. The sensitive-data warning can be dismissed permanently.

Android authentication and session secrets use an Android Keystore key. If the key is permanently invalidated, secure settings replace it and treat undecryptable values as absent. Android Discord credentials also use encrypted settings; startup, backup and restore migrate the old `discord_token` preferences, restored credentials take precedence and logout removes legacy credentials.

Debug and release builds use the same TLS-only Android network security configuration.

## Home, search and history

When no Home chip is selected, the main feed and its Moods and genres fallback load first. The end-of-list trigger then appends a random unused chip page and its continuations. Only one page request runs at a time. Shelves with the same title or browse ID stay when their items differ; only identical canonical item sets are skipped. Appended shelves keep their chip identity, More parameters and cursors. Failures keep the chip and cursor for Retry. Selecting a chip or refreshing clears appended feeds. Desktop filters appended shelves to exclude library and local sections and library browse links.

Speed Dial tiles resolve song titles through `SongMetadataState`, so metadata edits show without a refresh. Forgotten favorites uses the standard single-row artwork cards; Quick picks uses its compact song grid.

Artist and podcast menus offer Hide from Home. It removes them from Home shelves and Speed Dial suggestions, along with tracks and albums whose primary artist is hidden and episodes of hidden podcasts. Explicit Speed Dial pins stay visible. Search, library and account state are unaffected. Privacy settings list hidden items, and settings backups include them.

Android Home and Library top app bars link to History, so the Android account menu omits it. Desktop layouts hide that action when History is in the sidebar. iOS has no History top bar action and keeps History in the account menu.

History shows the latest eligible play per song. Select all uses displayed rows across pages. Deletion removes only those plays, so an older play of the same song can appear afterward. The search field stays visible while a query is active, including empty, loading and failed results; the no-history state applies only to an empty history without a query.

Remote-history sync applies only complete responses. A failed continuation leaves stored rows and feedback tokens unchanged. Complete scans match stored feedback tokens first. Changed or missing tokens reuse unmatched occurrences of the same song and date bucket within the current account. Each stored occurrence matches once per scan, so repeated listens remain separate. A response without a token keeps the stored deletion token. Existing duplicate events remain in history.

Search song rows, including the Top result song, use the swipe actions: left adds to queue, right plays next. They require the song swipe setting and are disabled for locked Listen Together guests on Android and desktop. The Top result Save action opens the playlist picker. Search album rows keep their browse destination even when the thumbnail has a playback endpoint.

Deleting a synced search-history entry refreshes the list. The session ignores stale copies of deleted queries until the server omits them or the query is recorded again. Remote deletion waits for YouTube confirmation and keeps the entry if it fails. Privacy settings can hide **From recent searches** without deleting entries.

## Library, playlists and artists

Library filter chips are Tracks, Playlists, Artists, Albums, Podcasts, Downloaded and Liked. Downloaded shows fully downloaded albums and playlists. Two or more downloaded tracks from the same album also collapse into that album card when the album is only partly downloaded. A single downloaded track from an album stays a separate track. Downloaded albums appear even when they are not saved or liked. Their tracks appear inside the album, with full-album membership also covering recordings shared across editions. Liked shows currently liked songs. Both filters support library search, playback, sorting and a saved list/grid preference. A saved Owned selection opens Playlists. Within Podcasts, Episodes, Channels and Downloaded are subfilters. Tracks combines saved local and synced songs, liked songs and songs in saved or local playlists, with each song listed once. Library sync loads missing saved-playlist contents even without downloads. Cache-only tracks, unsaved remote playlists, automatic history and download collections, podcast episodes and collection shortcuts do not add songs to Tracks. Playlist subtitles show the known song count before the author and omit unknown counts.

Library observes database changes only while Library or a history playlist is visible and the host lifecycle is started. Returning to Library reloads saved items and aggregates. Opening or playing a history playlist refreshes its period first.

Library's Recently played sort uses the latest visible play of an album track. For playlists it uses only plays recorded from that playlist. Schema 72 adds a nullable playlist ID to each history event. Older events have no playlist origin. Clearing history also clears those rankings.

Library measures its list/grid switcher before the flexible sort and search controls, so long sort labels ellipsize. Desktop Display density uses the same saved column count as Appearance and Android pinch resizing. Downloaded collections place queue status and the playlist filter above the sort/search row. Playlist, album and Library search keep separate scroll states, so clearing a query restores the unfiltered position.

Library Custom sort uses a drag handle over grid artwork or at the end of list rows. Holding elsewhere opens the context menu. Tapping the handle opens movement commands for keyboard, TV and screen readers. The saved order preserves hidden items and other categories; search results and automatic shortcuts cannot be reordered.

In playlist reorder mode, dragging the handle moves a song immediately; holding the row also starts a drag. Tapping the handle opens movement commands. Keep playlist scrolling enabled during a reorder gesture: on desktop, disabling it removes the mouse-scroll pointer node and cancels the child drag.

Playlist sort and direction are shared across ordinary local and remote playlists (authored order, ascending by default). Liked songs (newest first), downloaded and cached collections have their own saved sorting. Re-liking moves a song to the top of Date Added. Remote refreshes update like recency while preserving likes made during the refresh. Local Date Added uses the membership row ID as its insertion sequence; position updates must preserve it.

Library Tracks, playlist tracks and Liked songs can sort by play count or total listening time. Last used sorts playlist tracks and Liked songs by their latest play. Songs without a recorded play stay last in either direction. Downloaded songs can also sort by duration.

Startup recovers Room likes into the settings catalog once, including partial v14 catalogs and signed-in upgrades whose like catalog has not been activated in v14. Recovery keeps the existing order and recency, appends missing rows newest first, and leaves Room liked dates unchanged. Pending v14 unlikes and dislikes exclude stale Room rows. Recovery sends no votes to YouTube; a complete remote refresh remains authoritative. Non-empty activated account catalogs without a YouTube session and restored v14 account catalogs stay unchanged because acknowledged unlikes no longer have pending votes. Signed-in and empty account catalogs still merge missing Room likes once: a startup like refresh can activate the account before recovery runs, likes added afterwards make the catalog non-empty, and a failed refresh would otherwise leave the old likes missing. The next complete refresh removes rows YouTube no longer has. Pending credentials defer recovery. Completed signed-out recovery does not run again when the recovery version changes.

Signing in merges signed-out likes with YouTube Music likes. Those likes remain pending until YouTube includes them in its liked-song list. Signing back into an account keeps its saved custom order while signed-out likes merge into the catalog. That order takes precedence over overlapping signed-out likes, including partially restored catalogs. Local-file likes stay local and survive remote refreshes. Switching between signed-in accounts still clears the previous account catalog and restores the selected account's custom order.

Account Library sync reads membership lists and grids, excluding recommendation carousels and release cards with their cursors. General browse pages keep those shelves. Previously tracked remote rows lose Library membership after two complete scans confirm their absence; partial scans do not confirm removals. This keeps song metadata, downloads and history. Untracked legacy Library rows stay because the database has no record of whether they came from a save or a recommendation.

Albums, saved playlists and artist subscriptions stay in Room across the v14 upgrade and backup restore. Signed-out Library reads album bookmarks, album library membership and albums of saved tracks directly. Reading these albums leaves their liked state unchanged. A stale album liked date alone does not restore a like or library entry. Signed-in Library keeps its bookmark-based album selection.

Android playlist removals publish the remaining occurrences before refreshing remote contents. Queued removals revalidate membership under the mutation lock so a deleted row cannot resend its old item ID.

Android, desktop and iOS share the add-to-playlist workflow. Before closing, the picker asks about each known duplicate in each playlist. **Add anyway** and **Skip** apply to one occurrence. **Skip all** skips the remaining duplicates across all selected playlists. Saves run in the background in batches of up to 100 songs per playlist. Offline, the app queues new songs for saved YouTube playlists, but extra copies require an online sync. **Retry** resumes unfinished work without resending confirmed additions.

Add-to-playlist pickers default to the Library playlist order, including Recently played. You can also choose manual order or sort by name, date added, last updated or song count in either direction. Missing metadata sorts last.

Playlist membership lookups and complete playlist loads share an account-bound five-minute cache. Acknowledged adds update it without extending expiry; removals, copies and failed edits invalidate it. Offline or incomplete results cannot establish that a song is absent. Local additions commit at most 100 songs at a time and report each committed prefix. Appends use the highest stored position, so gaps are valid.

Complete saved remote playlists, including empty playlists and OLAK album playlists, open from Room on Android, desktop and iOS. Use **Sync playlist** in the playlist menu to fetch a new snapshot. Incomplete playlists finish loading and caching their pages. Editable snapshots also need server occurrence IDs before reuse. Desktop picker additions update cached membership even outside the current page, including acknowledged songs in a partial batch. The next read reconciles server occurrence IDs before removal or reorder. Dynamic YouTube mixes still refresh on open. Offline opening keeps the downloaded-song filter; recovery from a failed batch reorder can force a refresh.

Song editor Save and Reset keep the editor open until persistence succeeds and disable dismissal while saving. Reset clears title and artist overrides, restores stored original metadata offline and preserves artist links.

Artist Top tracks shows up to five songs on narrow layouts. Wide layouts show up to eight songs in two columns beside the latest release. The header arrow opens the full list. The library shelf uses a Material 3 gallery carousel. Videos use a carousel of masked 16:9 cards, shared by Home, browse and search shelves when every item is a video. Classification uses item metadata plus the artist page's section hints. Artist carousels apply each artist outline to the changing carousel mask rather than intersecting it with a fixed outline.

The artist header overlays the artist name, audience counts and playback controls on the artwork. In dark mode, Android and desktop can replace the name with an Apple Music logo once it loads. On compact layouts the connected buttons stay on one row: Subscribe and Play share the free width and shrink their labels to fit, and Shuffle and Radio are icon-only. Wide layouts show labeled buttons and move actions into an overflow menu when space runs out. Subscribe updates immediately, ignores taps during the request and rolls back with an error on failure. A server-confirmed subscription triggers a one-second confetti burst, skipped when the motion duration scale is zero. Artist browse requests that overlap a subscription change cannot replace its state.

About Artist shares `AboutArtistContent`, `AboutArtistViewModel` and `LastFmArtistCache`. Android and desktop supply `ArtistPhotoActions` for the full-screen viewer; iOS is gallery-only. See [rendering.md](rendering.md) for the gallery.

## Statistics

Statistics shares one overview and ranked detail layout. Periods are Continuous windows of 7, 30, 90, 180 or 365 local days, Calendar periods from the current week to year, All, or a custom inclusive range. Calendar weeks use the system locale's first weekday. Queries use local boundaries across daylight-saving changes. Summaries label the selected period, and the exported PNG uses the same wording and totals. Desktop saves the image through a file chooser; Android and iOS use the share sheet. Export is unavailable while loading, after a failure or for an empty period.

Metrolist Wrapped opens from Statistics throughout the year and covers the current calendar year through today. From December 3 through December 31, a card under the chips on the Android and iOS Home screens also opens it. Swiping the card away, or reaching Wrapped's last chapter, retires the card until next December and shows a message that Wrapped stays in Statistics until December 31. Desktop Home has no card because it excludes local-history sections. Android and iOS show full-screen poster chapters that advance every 10 seconds. A chapter that is being scrolled advances four times slower, and holding the screen still pauses it. Tapping the leading 30% goes back and tapping elsewhere goes forward; the chapter rail stays selectable for accessibility. Only iOS shows a back button. Android and iOS hide the mini player while Wrapped is visible. Android matches status-bar icons to each poster. Desktop shows the same posters in a scrollable grid. In light theme, posters use the theme's fixed color roles; in dark theme, the light posters switch to the dark container roles. Posters use animated patterns and Material shapes over drifting radial light pools; patterns fade out at their edges. Wrapped uses the app's typography. Poster headlines spring into place horizontally after text layout. Animation scale and reduced-motion settings disable the motion and automatic advance. The shared Wrapped summary image uses the same fixed poster colors, with a lit background, a large Metrolist logo, bold text and a differently colored card for each ranking. All platforms rank songs, artists and albums by play count. For each song and local date group, Wrapped uses the larger count from saved YouTube history or Metrolist history, retaining Metrolist's recorded listening time. This can undercount separate plays. The calculation leaves both stored sources intact and follows existing content exclusions.

The first launch of v14.1.0 or a later version clears the previous Wrapped Home card dismissal once. The card returns during its December availability window, and later swipes or completed recaps retire it normally.

When Last.fm is signed in, Wrapped pages through `user.getRecentTracks` with fixed calendar-year timestamp bounds and 200 scrobbles per page. It verifies the page totals and limits the combined response size to 64 MiB. If the limit is exceeded or refresh fails, it keeps the last complete result in the current screen session. Scrobbles match by case-folded artist and complete title, preserving version labels. A uniquely matched song uses the largest daily count across Last.fm and the existing combined history. Unmatched Last.fm tracks add separate plays; ambiguous matches are excluded and counted in the source note. Exclusions still apply. Scrobbles add no measured time and are never written to the history database or used as YouTube playback IDs. For additional Last.fm plays, album rankings use each retained scrobble's own album metadata. The daily maximum keeps the newest extra scrobbles; missing album metadata contributes to song and artist totals only. Metadata differences can leave overlap undetected.

Wrapped uses history saved on the device, including retained imports. Historic local plays do not reliably identify an account, so the recap is not account-specific. Date groups can represent a day or a broader imported period. Wrapped makes no streak or exact-hour claims from them. Time includes recorded durations only; older imports can have incomplete duration metadata. Refresh respects YouTube history sync and privacy settings, and the recap remains usable from saved history when a refresh fails. The YouTube recent-history feed does not establish full-year coverage. The summary PNG carries the period, totals and a compact coverage note beneath the rankings.

Wrapped includes a Listening Age chapter before the summary when release-year metadata is available for at least three played songs (or two albums as fallback). It resolves release years from all local song and album entries in batches first and fetches up to 15 missing valid album header years on demand via `getAlbumYear` without loading playlist tracks. History and album-relation IDs keep their remote lookup priority; IDs found only on stored song entries use the remaining slots. It weights valid years (`1920` through the Wrapped year) by measured listening time when positive (falling back to play count only when measured time is unavailable), derives the listening age as `wrappedYear - averageYear + 18` clamped to `13..99`, and selects the dominant decade separately by summing weights per decade.

The soundtrack starts by itself once when Wrapped opens, if playback allows it, and stays off after the user turns it off. Each chapter has its own song: the top song for the song and summary chapters, the top artist's and top album's most-played songs for theirs, the second artist's for the artist mix, and the next-ranked songs for the cover, time, and listening age chapters. When asynchronous metadata adds chapters after startup, newly introduced chapter songs are appended and prepared on the active soundtrack session. The opening song downloads alone while regular playback continues, then regular playback pauses and the soundtrack starts. The remaining songs download two at a time with a 32 MiB limit per song. Mobile switches songs when a chapter settles and its song is ready, otherwise the current song keeps playing; desktop cycles 15-second excerpts. Two temporary players crossfade over 800 milliseconds and follow the regular volume, while the regular queue remains loaded and paused. Soundtrack playback submits no history or scrobbles. Temporary files are deleted on exit. Disabling it or leaving Wrapped resumes the original playback only while the session still owns that paused state. Changes to normal playback, remote playback and interruptions take precedence. See [Wrapped research](wrapped-research.md) for the source research and design decisions.

## Settings

To unlock Devtools, open Settings, About and tap the logo three times. Devtools then appears in Settings and the Android account menu.

The shared playback log keeps the latest 500 events in a ring buffer. Recording assigns an ID and timestamp without copying the log. Export reads a snapshot; the visible log refreshes at most four times per second. Clearing keeps event IDs increasing.

Android, desktop and iOS use the shared settings registry. The settings shell owns navigation for registered pages, including platform-rendered ones, which reuse its title and Back action. At the expanded breakpoint (840 dp) and wider, category selection and search replace the detail pane, and nested pages show Back inside it. Search and reopening restore a page's registered parent path. Hosts mark external actions explicitly. Only a visible collapsing toolbar attaches its own nested-scroll connection. Custom pages register localized action labels in `SettingsPageRegistration.searchTerms` so search can find them.

iOS uses the shared Display density presets from 55% to 200% on top of the system density. The app preserves Dynamic Type and minimum physical touch targets, derives layout dimensions from native window pixels and keeps safe-area insets in native pixels. Shared dialog, sheet and menu wrappers restore the caller's density and touch configuration inside native Compose layers. Android's automatic landscape and small-screen scaling do not apply on iOS. The Statistics calendar uses native density so its fixed-width surface stays within the screen at large presets. Shared menus also apply the selected app density to Android menu contents; Material's outer menu surfaces keep native sizing.

Search highlights pair `primaryContainer` with `onPrimaryContainer` for row text and icons. Foreground colors animate with the highlight background and retain disabled opacity.

The theme colour picker appears only while Material You is off. With Material You on, artwork colours apply when enabled, then wallpaper colours on Android 12+, otherwise the default seed. Sliders placed directly in a card have a button that restores the default.

Android accepts TTF and OTF imports from document providers regardless of their reported MIME type. Each validated import gets a new managed path so replacing a font reloads the typography and typeface. Reset removes imported fonts and keeps downloaded font families.

## Lyrics

### Lookup

Prefer word-synced lyrics is on by default. Automatic lookup searches enabled Lyprio, lrc.red and LRCLIB in that order, then the remaining enabled providers in their configured order. It displays usable lyrics as soon as they arrive, including plain text and line timing, while continuing to search for word timing. The first word-synced result stops all further provider lookups. If none has word timing, lookup keeps the best result, preferring line timing over plain text and provider order for ties.

Limusic looks up [community lyrics](https://limusic.app/lyrics/) by YouTube video ID. The source picker can select a submission for that exact video even when another provider wins automatic lookup. A custom title or artist search skips Limusic.

This primary order also applies to live-lyrics videos. `preferVideoProviders` moves caption and YouTube sources ahead of only the remaining providers, after Lyprio, lrc.red and LRCLIB.

Automatic lrc.red and LRCLIB lookups each make one attempt, without retrying failed requests or broadening their metadata query. Turning off Prefer word-synced lyrics allows lookup to stop at line timing. User edits and explicit source choices always take priority. Cached automatic results are used offline only while their provider is enabled. Changing the source order reloads the current song's lyrics.

Automatic searches wait for Lyprio within its 50-second timeout before trying lower providers. If a completed Lyprio search returns nothing, it retries once with the picker's full provider set within the same budget. Errors and cancellation are not cached as misses. The final selection is cached after the search completes, including refetches. Video-specific sources used for retiming also follow provider priority.

TTML imports read inline translations and metadata translations keyed to lyric lines. They use the saved translation target or system language and preserve vocal timing. Bundled translations appear only when their language and mode match the selection. Successful AI output takes priority over bundled text; missing output keeps matching bundled translations or the source lyrics.

Lines that share one start and have no word timing count as unsynced. Lookup keeps them while checking for a synced fallback. Lyrics without line starts do not gain timing from a TTML body-duration end.

Room stores confirmed misses with their lookup identity for seven days. Metadata, enabled providers, provider order, video context and explicit refresh trigger a new lookup. Provider failures are never saved as misses.

While the shared network state reports no connection, lookup returns saved lyrics without asking providers and caches no miss. Songwriter lookups and AI translation are skipped too, except translation through an AI endpoint on localhost. A song played after the connection returns is looked up as usual.

**Clear fetched lyrics** in Lyrics > Sources deletes saved provider results so the next play fetches them again. It keeps User lyrics and drafts, protected 13.x lyrics, sources picked for a song, and per-song offsets.

Shared lyrics HTTP reads retry a 503 twice with 500 ms and 1 s backoff, honoring Retry-After within a five-second budget. Automatic lrc.red and LRCLIB lookups use one attempt instead.

Lyprio fetches remove a leading title-and-artist header only when the whole line matches the requested metadata, separated by a spaced hyphen, en dash or em dash in either order, and another nonblank line follows. Matching ignores case and repeated whitespace.

Unison song and curator attribution links also apply to Lyprio results labeled `Lyprio/UNISON` or whose MLX `source.name` is `Unison`. Other Lyprio sources do not get Unison links.

Shared MLX parsing rejects Han text in Lyprio/KUGOU romanization fields, because older KRC responses labeled Chinese translations as romanization. This applies to cached lyrics too; missing romanization is then generated locally.

Retired lyrics providers listed in `LyricsProvider` are not lookup providers. Stored provider settings drop them, and saved lyrics from them remain readable.

Each candidate includes cached translations and dictionary-free romanization before display. When romanization dictionary preparation is needed and nothing is displayed, plain lyrics publish first. Enrichment replaces only the displayed entries and keeps source timestamps. Cancelled requests and late enrichment cannot overwrite newer results. Songwriter lookups run independently.

The shared player keeps empty results loading until the request releases its deduplication key. Refetch bypasses the saved result; empty or failed refreshes keep the displayed lyrics. Player captions request lyrics when enabled, but hidden mobile players do not. Next-song prefetch requires full lyrics or subtitles.

### Timing

A persistent global offset adds to each song's saved adjustment everywhere. Positive values advance lyrics. Highlighting, scrolling, captions and tap seeking use the combined offset.

Activation uses scroll lookahead and per-line overlap handling unless "Highlight lyrics by their timestamps" is on, which activates each row only between its start and end. Braccato and Expressive word animations finish their vocal timestamps even when scroll focus moves early. Braccato keeps the completion wipe lit before fading; Expressive fades over half a second after deactivation. Lyprio JSON lines without an end use the next line start, or the song duration for the last line. Legacy LRC offsets shift timestamps with the same sign as Lyprio's converter. Enhanced LRC uses the next line for a missing final-word end. Interpolation uses monotonic time and resets on backward seeks. During active cast playback, both smooth and deadline lyrics clocks interpolate at 1x speed without reading the local player position, stay sample-driven while paused or while the cast receiver is buffering or transitioning, emit discontinuities immediately on seek, use a wider discontinuity tolerance for quantized receiver polls, and pass deadline seek generations to the sync engine so normal line gaps do not trigger seek scrolling. No platform adds a fixed output-latency offset: Android reads Media3's position, anchored to AudioTrack timestamps for PCM output, and desktop reads played frames. Verify sync on speakers and Bluetooth, at changed speeds and after seeks.

### Manual search and editing

Manual search opens a title and artist dialog, then a provider picker. On Android, the dialog's Search online button sends the artist and title as a localized lyrics query to the system web search app. Desktop and iOS have no system web search, so the button is hidden there. All providers search in parallel, including disabled ones and the fixed User and YouTube sources; completed groups with results appear in settings order. Dismissing, selecting or changing tracks cancels pending requests. Custom queries omit the track's video ID, album and duration.

The shared full-screen editor opens the active lyrics as MLX v2 JSON behind a timestamped text field: `[mm:ss.cc] text`, or three fractional digits for millisecond sources. Word-synced lines use inline tags such as `[00:08.20] <00:08.20>word <00:08.51>tags`. `\n`, `\r`, `\\`, `\<` and `\>` are escapes. Timing buttons shift selected lines by half a second.

Voxen Advanced and Pro lyrics keep their word timing and singer tags, including background vocals and custom numbered singers. Pasting these two-line formats converts them to the editor's inline tags. Opening or closing the editor without a text or timing change does not rewrite saved lyrics.

Unchanged JSON lines keep every field, including provider extensions. Editing a line timestamp shifts its word and syllable intervals together. Editing a word tag changes that word's start and keeps its end when still valid. New words end at the next word or the line end, otherwise after half a second. Removing all tags removes foreground word timing and timed romanization. Text edits clear stale foreground translations and romanization; background vocals stay intact. The editor uses source timing even when the player retimed lyrics for a video.

The first change creates a User fork in the song lyrics row, separate from the provider and translation caches. User lyrics win over refetches and provider selection. Autosave waits 500 ms and flushes on close or backgrounding. Invalid timestamps are reported by line number and saved as a draft beside the recoverable JSON. Revert deletes the fork and draft.

Database open and legacy backup conversion recover rows marked `Manual`, `METROLIST_LOCAL` or `Local` into the User fork, including existing schema 65 installs. Recovery preserves offsets, translations and drafts, leaves active and stashed User forks intact, and clears the old source so Revert stays reverted after a restart.

The v13 editor kept the original provider name when editing existing lyrics. Neither v13 nor v14 recorded each row's origin. LRC, plain text and optional cache fields cannot identify every surviving v13 edit. Schema 66 therefore protects every existing nonempty lyrics cache entry once, including v14 fetched entries. Confirmed misses and offset-only rows remain eligible for automatic lookup. Legacy backup conversion applies the same protection to backups from schemas before 66.

Protected entries stay in the provider cache with their original text, provider and offset. Automatic lookup shows them even if their provider is disabled, and timing preferences, fetched results and confirmed misses cannot replace them. Translation cache updates preserve protection. A successful manual refetch or explicit provider selection ends protection for that song; restarting or restoring a schema 66 backup does not enable it again. Rows fetched after the migration follow normal cache rules.

Since v14.0.0, `LyricsRepository.getLyrics` could replace unmarked edits or unrecognized `Manual` rows through `CacheDao.cacheLyricsIfUnchanged` when saving fetched lyrics or a confirmed miss. The older migrations copied the lyrics rows. An overwritten value requires an older database or backup to recover; the current row cannot reconstruct it.

The lyrics settings preview uses the current song's lyrics only during active playback and otherwise shows the bundled sample without starting a lookup. Source rows reorder by a drag handle or its move menu.

### AI translation

Google romanization fails if any batch request fails or returns missing or misaligned lines. Failed batches must not substitute source text and enter the completed translation cache.

Automatic translation prepares glyphmind's downloaded core pack before local detection for each main and background vocal. It shares persistent storage and the bounded Ktor transport with romanization. Core contains all lookup tables, Unicode data and the detector model; Japanese and Mandarin also download their dictionaries when needed. Preparation failures retry through the detection-failure path and never create negative translation cache entries. Cancellation propagates.

Detection checks whole lines, script runs and overlapping three-word passages. Confident foreign passages trigger translation through the selected provider; unknown lines remain unchanged unless translation is forced. There are no per-lyric detection HTTP requests or detector model setting. Short phrases and names can be missed or misclassified. See [romanization and detection](romanization.md) for the model, downloads and behavior changes.

Completed translations survive detector-policy changes when source, target, translation mode and provider configuration match. Glyphmind 0.2.0 invalidates old generated romanization and negative decisions while preserving user lyrics and translations. Negative decisions require the same detection policy and never block a forced request.

Translation retries once after a failure, except for cancellation, missing credentials, HTTP 401/403 and 429. A final failure keeps the original lyrics and shows a short snackbar naming the cause. HTTP 200 alone does not prove a usable translation. Playback exports record the stage, provider, model, failure category, output lengths, finish reason and reasoning presence, but never lyrics, response bodies or credentials. Gemini thought parts are excluded. Manual translation enriches displayed lyrics without refetching and keeps the source, offset and video retiming.

Gemini requests go to `https://generativelanguage.googleapis.com/v1beta/models/gemini-flash-lite-latest:generateContent` by default. A saved endpoint with the old `{model}` placeholder is upgraded to that URL. When an endpoint names a model, a model selected in settings replaces it; an endpoint with `{model}` takes the selected model, or the default when none is selected.

OpenRouter setup is a three-step page under Lyrics settings. It uses PKCE browser sign-in, stores the returned account key separately from manual keys and derives the target language from the saved choice, app language or system locale. Done sends one short sample through the chosen free model with a 128-token budget and enables translation only after a valid response; a failure keeps the existing configuration.

Inference uses `https://openrouter.ai/api/v1/chat/completions` with bearer authorization, `HTTP-Referer` and `X-Title`. The default model is `google/gemma-4-26b-a4b-it:free`, with `google/gemma-4-31b-it:free` and other filtered free models as alternatives. Model pickers list free models first, then sort by combined input and output price, and hide non-text, preview, expired and alias models and those above $1 input or $5 output per million tokens. Only a successful provider list can replace a missing saved model.

OpenRouter free translations combine detection and translation in one batch. Presets disable optional reasoning to preserve the output budget. On HTTP 400 or 422, the client tries JSON Schema, JSON object mode, plain output, then plain output without reasoning. Parsing accepts JSON wrapped in fences or prose and still checks line types and alignment.

A 429 never retries. Explicit upstream throttling moves to the next free model and remembers busy models per account for the server's retry interval, or one minute. Account daily limits stop automatic inference until the reset header or the next UTC day; a setup retry first checks `GET /api/v1/key` and resumes only if quota remains. Minute limits and ambiguous 429s stop the current operation. No fallback uses a paid model.

See OpenRouter's [model catalog](https://openrouter.ai/api/v1/models), [limits](https://openrouter.ai/docs/api_reference/limits), [reasoning tokens](https://openrouter.ai/docs/guides/best-practices/reasoning-tokens), [structured outputs](https://openrouter.ai/docs/guides/features/structured-outputs), [provider selection](https://openrouter.ai/docs/guides/routing/provider-selection) and [errors](https://openrouter.ai/docs/api_reference/errors-and-debugging). Account privacy policies can filter out every provider and cause a 404; setup links to the privacy settings for that case.

Kilo (`https://ai-gateway.kilo.ai/api/v1/chat/completions`) is a keyless OpenAI-compatible gateway preset whose `Authorization` header is omitted when the API key is left blank. Its default model `kilo-auto/free` is rotated server-side across active free models (anonymous limit: 200 requests/hour/IP), while free models from its public `/models` catalog remain selectable and an optional key unlocks paid models.

iOS lyrics support long-press selection and the shared image editor. Images are shared as temporary PNG files that are removed when sharing finishes.

## Persistence

The database uses [Room 3](https://developer.android.com/jetpack/androidx/releases/room3) with the Android system SQLite driver, the desktop JDBC driver and the iOS bundled driver. All platforms share the migration chain. Schema 62 and the historical Room 2 exports keep their identities, and migration tests build fixtures from those exports on every platform. Do not replace old exports. Keep migrations compatible with existing installs. Schema 59 uses numeric boolean defaults for Android SQLite before 3.23.

Schema 67 stores complete remote playlist headers, including creator names, channel links, avatars, views and runtime. Older snapshots fetch once to fill the missing header before reuse. Android finishes this refresh without scrolling when all songs were already stored, and keeps the old snapshot if a page fails. Cached Android playlists use every stored song when computing total runtime.

Schema 71 adds a unique, nullable `playlist.importSourceId`. When an import matches an older local playlist, it saves the source identity without changing the playlist ID or its song references. Later imports match that identity first and only consider unclaimed playlists by name.

Schema 70 stores the device's UTC offset with each local play in `event.utcOffsetMinutes`. Statistics and Wrapped use the current time zone to select plays and match them across sources. They show the recorded local hour and day unless that day falls outside the selected period. In that case, they keep the recorded hour and use the date in the current time zone. Older plays, YouTube history, imports and Last.fm scrobbles have no recorded offset and use the current time zone.

Pending scrobbles are rows in `pending_scrobble`. The first queue operation migrates valid entries from `pendingScrobblesJson` and clears it only after the insert succeeds; malformed entries move to `corruptPendingScrobblesJson`. Acknowledging a submission deletes only its row.

Preserve duplicate queue occurrences and revision-bound checkpoints. Commit the full queue before its position checkpoint so interrupted writes cannot combine different queues. Desktop checkpoints map video positions back to the queued audio timeline. Queue Undo belongs to the queue session that produced it; replacement queues and persisted restores invalidate it.

Resume checkpoints run every 30 seconds during playback and immediately on pause, seek, queue or track change, completion and backgrounding or exit. An abrupt kill can lose one interval. Disabled queue persistence has no timer. Android and desktop drain final writes on shutdown; iOS drains them at background and termination checkpoints. Pending desktop track changes publish the new position before the song, so the closing track cannot overwrite a podcast checkpoint. During Cast playback, checkpoints use receiver progress while the receiver owns the current occurrence.

Podcast playback reads the local episode checkpoint before starting audio, falling back to YouTube's resume point or progress percentage. Library sync imports account progress only when no local checkpoint exists. Episodes restart when fewer than 30 seconds remain. Episodes with saved progress skip preload promotion so seeking finishes before audio starts.

Backup restore must roll back to the exact prior settings, and exports must reject destinations pointing at the live database or its SQLite sidecars. Restores stage `song.db-wal` beside the backup database and checkpoint it before validation. The database and each sidecar are limited to 512 MiB, with 600 MiB across archive entries. iOS journals the prior settings and database before restoring and recovers an interrupted restore before starting app services. Exports suggest `metrolist-backup-YYYYMMDD-HHMMSS.zip` in local time.

Android backup snapshots use Room's writer connection: `VACUUM INTO` on API 30+, otherwise a copy of the main file and WAL under an exclusive transaction, checkpointed into the staged copy. Each export stages its snapshot and archive in its own private cache directory, including while the destination provider is opening the output. After a failed Android legacy migration, onboarding can create an empty library while keeping the original database under the private `files/legacy-library-recovery/` directory.

Legacy database conversion removes dangling children covered by cascading foreign keys after the data migrations, then checks all foreign keys. Dangling history provenance keeps its row with a null event reference. Format and lyrics rows without local songs remain intact. Android onboarding and manual restore use this shared conversion, as do desktop and iOS restores. Current backup validation still rejects foreign key violations.

### Import from another app

In **Backup & import**, choose **Import from another app** to merge a raw SQLite database, a ZIP backup or a BitChord JSON export. The importer keeps existing library entries and ignores app settings and local audio files. It identifies databases by their tables and columns. A fork can use the same reader even if it renames the database or backup file.

The table lists Room schema versions that match the import queries. Backup packaging can vary by app release.

| Reader | Database schemas |
| --- | --- |
| InnerTune | InnerTune 12, OuterTune 23, ArchiveTune 33, VIVI Music 34, AirBeats 20, AsterTune 23, AuraMusic 34, blazify 40, concerto 12, Echo Music 52, InterTune 27, k-tune 68, Mariana 38, Meld 69, MetroFuse 66, metrolist-lite 38, MetroVerse 40, Mintify 4, musicard 39, Muzza 25, sekai-tune 37, Simple Tube 19, soundsphere 41, StarSound 50, Velune 28, YumaPlayer 39 |
| InnerTune forks | ArchiveTune by 4nx3b 38, BeatWave 37, Convx 40, Exhale 40, InnerTune by Malopieds 14, LunarTune 33, Lyra Music 27, Mochy Music 34, Natune 39, NomaTune 29, ObscureTune 68, OpenTune by Erorr40 29, SMusic 19 |
| ViMusic | ViMusic 23, RiMusic 27, ViTune 30, music-you 23, Cubic Music 27, N-Zik 48, SoundPod 35, TwiMusic 30, ViMusic by 4 The People Media 23, ViMusic Rebirth 33, ViMusic Refresh 33, VMusic 34, WEST 24 |
| Kreate | Kreate 36 and Kreate 3 schemas 1 to 6 |
| SimpMusic | SimpMusic 1, 5, 10, 14, 19, 22, 26 and 33 |
| Prism | Prism 13 |

SoundPod 35 matches the ViMusic reader as a raw database. Its JSON export uses a separate format that Metrolist cannot read.

Kreate 3 shares a catalog across profiles. Metrolist imports likes, playlists, history and bookmarks for the most recently active profile. Activate the profile you want before exporting.

BitChord Replay JSON version 1 records monthly totals and the last time each track played that month. Metrolist keeps the total listening time on each song and imports only those recorded timestamps. Individual play durations and earlier timestamps are unavailable. The JSON file limit is 32 MiB.

Auris, BitChard, ChordPlay, Dial, Laya, ReChord, Sonara, TuneTable and Zenith also export version 1 Replay data. Metrolist reads BitChard favorites and playlists and Sonara playlists. For Auden version 2 it reads only the Replay section. MusicBeatSP encrypts listening history and requires a different reader.

## Integrations

### Casting

Google Cast and FCast sessions are shared across Android, desktop and iOS, with platform socket transports. Android and desktop share the JVM DLNA/Sonos session; iOS ports its transport state machine. See [iOS casting](ios-casting.md) for native discovery, stream serving, signing and background limits. Connecting and replacing media preserve receiver volume for Google Cast, DLNA/Sonos and FCast; only explicit adjustments send volume commands. On Android, each volume button press changes receiver volume by the Cast volume step setting, 5 of 100 by default. Receiver reports supply remote volume state. Song changes replace media in the existing session. On Android and desktop, the stream proxy keeps TCP port `57643`. iOS uses an available TCP port. Both proxies change their URL token for each song. The proxy follows googlevideo redirects to other trusted `/videoplayback` endpoints, because uncached tracks are often served from another edge. See the [Linux firewall setup](install/linux.md#sonos-and-dlna-with-firewalld) for SSDP reply and stream rules.

Android and desktop combine SSDP replies with `_sonos._tcp.` announcements. The Sonos TXT `location` must point to a resolved local IPv4 address for that speaker. Without it, Metrolist requests `/xml/device_description.xml` on port 1400. Both paths use the same device description and `ZoneGroupTopology` lookup. The picker lists each group once, under its coordinator, because other members reject transport commands. The application event log records changes in discovery counts and reports unreadable descriptions once per location.

Desktop song selection, skips, receiver EOF and Radio use one transition owner. A new selection cancels the pending job, and EOF waits while a selection resolves. Media replacement keeps the receiver connected and publishes the loaded queue occurrence. Failed resolution stops the old receiver before selecting the failed song. Disconnect cancels cast resolution and continues the selected occurrence locally. Starting Radio from the current cast song keeps its receiver position and playback intent. DLNA/Sonos completion uses the last PLAYING position and the measured poll interval when STOPPED resets RelTime. When duration is unknown, completion requires observed PLAYING progress followed by STOPPED with an explicit OK transport status. Explicit Stop requests do not advance the queue.

### Discord

The playback log records Discord gateway changes and queued presence updates under `SYNC`. It distinguishes WebSocket submissions, failures, timeouts and skipped pauses. A successful submission only confirms that the local WebSocket accepted the update. If others cannot see the activity, check [Discord activity sharing](https://support.discord.com/hc/en-us/articles/7931156448919-Activity-Sharing-on-Discord-FAQ) on the linked account. These events omit account and track identifiers, activity text, URLs and credentials.

Discord initializes only once the integration is enabled or its settings open; Android OAuth callbacks also initialize it. Song changes and pauses keep the gateway connected. Loading and buffering retain the track without a pause indicator or running timestamp. Paused tracks show ⏸ without a running timestamp, then clear after ten seconds in both foreground and background. Refreshing or reopening the app does not restore an expired paused track; resuming playback restores presence. Dismissing playback shows Browsing while the app is visible, including desktop player windows. Browsing clears when the app goes into the background. Once presence clears, a 30-second idle grace period closes the gateway but keeps credentials. Playback or foreground use reconnects. Known offline state suspends retries until the network monitor reports connectivity. Handshakes time out after 15 seconds and retry with capped backoff.

The Discord settings page shows a live preview of the rendered activity, including the album artwork text. Its edit mode maps each preview line to a template editor with placeholder highlighting and a rendered preview of the playing song. When playback is paused or empty, the preview uses Never Gonna Give You Up by Rick Astley; this example is never sent to Discord. Saving a template enables advanced mode; opening or canceling an editor leaves the settings unchanged. A pull-to-refresh gesture on touch platforms resends the current presence, with the same result message as the manual Refresh RPC action.

### SponsorBlock

Android, desktop and iOS offer an opt-in **SponsorBlock (podcasts)** switch. Only items typed as podcast episodes request segments. It skips `sponsor`, `selfpromo` and `interaction` segments, but not during casting or remote guest playback. On iOS, AVPlayer boundaries request progress samples at segment starts, including in the background. Automatic skips preserve the playback command generation and notify Listen Together guests when the local player hosts a room. Skips wait for pending track and crossfade transitions to finish. The observer uses the [hash-prefix API](https://wiki.sponsor.ajay.app/w/API_Docs#GET_/api/skipSegments/:sha256HashPrefix), sending four SHA-256 characters and matching the full ID locally. Results are cached in memory for an hour, or five minutes for empty results and failures. Invalid ranges are dropped, overlaps merged and ranges past the duration ignored. Uses [SponsorBlock data](https://sponsor.ajay.app/) under [CC BY-NC-SA 4.0](https://creativecommons.org/licenses/by-nc-sa/4.0/).

### Sentry

Only stable releases offer Sentry reporting. Builds whose app version contains `+` build metadata, including nightlies, never initialize Sentry or send crashes, ANRs, sessions or playback reports. These builds hide Sentry consent in onboarding and Privacy settings and preserve the saved consent for stable releases. Local crash logs and manual report sharing remain available.

Android and desktop share Sentry event scrubbing, client statistics and playback error capture in `jvmSharedMain`. Sentry is a compile-only dependency there; Android debug builds keep their no-op reporting adapters and do not package the SDK. Platform adapters retain consent and release gating, Android breadcrumb deduplication and desktop local-file handling.

Every platform passes reports and breadcrumbs through `redactDiagnosticText` and `redactDiagnosticUrl` in `beforeSend` and `beforeBreadcrumb`, removing credentials, tokens, cookies, query strings, long opaque path segments and IP addresses. Android and desktop send the last 200 playback events, capped at 65,536 characters, as a redacted [Sentry log](https://docs.sentry.io/platforms/java/logs/) with `playback.event_id` linking it to the error, instead of a file attachment. They report playback failures only after recovery is exhausted or a track cannot start. iOS releases are named `com.metrolist.ios@<appVersion>` because sideloaded builds get random bundle IDs, and release workflows upload dSYMs. iOS reports HTTP 5xx automatically only for HTTPS on port 443 to `metrolist.cc`, its subdomains and `metroserverx.meowery.eu`; see [HTTP client errors](https://docs.sentry.io/platforms/apple/configuration/http-client-errors/).

### Imports and scrobbling

Android, desktop and iOS prepare pasted playlist links and text through `PlaylistImportManager.prepareFromInput`. It detects YouTube hosts without regard to case, keeps playlist occurrences and source identifiers, and validates empty results and track limits before destination selection. Other providers retain their parser progress callbacks and CSV mapping data.

Android account imports from Deezer, Tidal and Amazon Music handle one playlist or liked-songs collection at a time. Back from destination selection returns to the previous step, keeping CSV rows and mappings. Batches over `PlaylistImportManager.MAX_PLAYLIST_TRACKS` fail instead of truncating; Spotify reports skipped playlists. The desktop Spotify import can target Favorites, a new synced playlist or an editable synced playlist. On Android, a CSV, TSV, M3U, M3U8, JSON or TXT file picked from **Restore** opens the playlist file import instead of failing as a backup. When importing a named `.m3u` or `.m3u8` file, paths and URLs are read one per line even without an extended M3U header. Playlist file imports keep explicitly supplied titles as local custom metadata; bare URLs and filenames do not become titles, and local edits win on reimport. Persisted import matches distinguish supplied albums as well as explicit video IDs, so reimporting same-title tracks from different albums preserves their resolved versions. Old album-ambiguous entries are resolved again rather than reused.

The existing 15-second request deadlines in Deezer, Apple Music, Tidal and Amazon Music imports report incomplete-source failures, not user cancellations. Cancel and parent deadlines still cancel the import.

Apple Music album URL imports follow the track relationship’s continuation links, preserving order and repeated tracks. Failed or incomplete pages fail the import instead of returning a partial album.

Deezer album URL imports use the paginated track-list endpoint, not the truncated track preview embedded in album details. Failed continuations and incomplete track lists fail the import instead of saving a partial album.

Tidal single-track URL imports read the requested track from the embed page's media-session metadata, retaining support for older Open Graph pages. Missing or malformed track metadata fails rather than importing a localized placeholder as a song title. Current-format album and playlist embeds preserve visible track order and duplicates. The public embed server caps collections at 50 entries without providing the original total; current-format URL imports reject collections at that cap instead of silently saving a partial list. Current-format collections containing videos or missing metadata also fail without importing a prefix.

Android Spotify and Apple Music library imports open the destination picker for one playlist. Multiple playlists import sequentially through the foreground service into separate playlists with their source names and covers. The app creates synced playlists when signed into YouTube Music and local playlists otherwise. A failed playlist does not stop the rest. The final failure report includes completed counts and failed playlist names.

Integrations has one Scrobbling page. Its Service selector shows the account, switch and now-playing setting for Last.fm, ListenBrainz, Sonosphere or teal.fm. Each service keeps its own switch, so plays can go to several at once; the timing sliders apply to all of them. Each login dialog links to account registration, and the token-based services also link to their token or app password page.

Sonosphere uses its ListenBrainz-compatible API at `https://sonosphere.fm/1` with a token from Sonosphere's Settings, Applications page.

teal.fm reads plays from the user's own AT Protocol repository. The dialog takes a handle or DID and an app password, resolves the handle through `public.api.bsky.app` and the DID document (`plc.directory` or `did:web`) to the account's PDS, and checks the password with `com.atproto.server.createSession`. The app password is stored with the other scrobbling secrets; the access token stays in memory and is renewed with another `createSession` when it expires. Each scrobble is written with `putRecord` as an `fm.teal.feed.play` record whose key is a TID derived from the play's start time, so a retried submission rewrites the same record instead of adding a duplicate. The DID and PDS are kept with the account's credential, so a queued play is never sent with another account's password. Now playing replaces the `fm.teal.actor.status/self` record with an expiry at the end of the track's remaining playback, and resuming after a pause sends it again.

The ListenBrainz dialog takes an optional server URL for ListenBrainz-compatible servers such as Koito. Enter the API root that ends before `/submit-listens`, for example `https://koito.example/apis/listenbrainz/1`. The dialog validates the token against that server and saves the URL only after it connects; an empty field uses `https://api.listenbrainz.org/1`.

Last.fm session keys only work with the API key that issued them. When Last.fm answers a scrobble or now-playing update with error 9, the account is marked as needing sign-in: Last.fm plays stay queued and are not sent, and the Last.fm settings page offers to sign in again. Signing back into the same account keeps and sends the held plays; another account still clears them.

## Desktop stored playback

Queue transitions and preloading prefer downloaded or cached audio, matching manual track selection, including video-type tracks. An explicit playback-client override bypasses stored audio. Video-viewer resolution still uses the explicit video request path.

## Android music widgets

The Music player defaults to 4x2 cells and Expressive defaults to 2x2. Both can shrink to 48x48 dp. Below 110 dp wide, they show Play/Pause alone until the height reaches 110 dp, then stack Previous, Play/Pause and Next. Expressive uses the horizontal controls pill in short, wide placements and restores its artwork when both dimensions reach 110 dp. Its icons scale with the square it draws in.

Music chooses its larger layouts by available space and font scale. At the default font scale, rows below 40 dp show only controls. Compact rows hide progress first, then the artist as height decreases. When metadata fits but the row is narrower than 190 dp, it keeps Play/Pause and drops the skip buttons. Android 12+ receives a layout per reported size. Older versions get portrait and landscape layouts.

Turntable starts at 2x2 with a 110 dp minimum on each axis. Resizing keeps its artwork and controls in a centered square. Recognizer requests 4x1 cells with a 250x40 dp fallback; its card wraps its content so taller hosts do not stretch it. Below 250 dp it drops the result artwork and wraps a lone title to two lines, and below 110 dp it shows only the mic.

Playlists below 340 dp wide use the compact layout: the now-playing row, then up to four quick picks, as many as each reported height fits.

Music layouts order Previous, Play/Pause, Next and Like. Play/Pause shows a localized label and follows requested playback during buffering. Colors come from a Material 3 Tonal Spot scheme of the cached album art, else the system Material You scheme: primary for Play/Pause, secondary for Previous, Next and unselected Like, tertiary for selected Like. Android 12+ publications carry light and dark colors. Before Android 12, missing artwork uses the day/night XML colors, and tintable ImageViews keep background shapes without the Android 12 tint APIs. Turntable, playlist and recognizer colors come from `androidApp/src/main/res/values*/widget_colors.xml`.

`MusicService` runs one 10-second progress sampler while a track with a known duration plays, the screen is on and unlocked, and a music or expanded playlist widget has a progress layout. Screen return, seeks and resizes refresh immediately. Progress requires a full publication for the current song first. Music widgets republish full cached RemoteViews because Android does not merge child actions in size wrappers; playlist widgets use partial updates. Neither reloads artwork for progress.

## iOS widgets

The WidgetKit extension in `iosApp/MetrolistWidget` has the same five widgets as Android. Music player supports the small, medium and large Home Screen families and the circular, rectangular and inline Lock Screen families. Expressive supports small and medium, Turntable small and large, Playlists small, medium and large, and Recognizer small, medium and the circular Lock Screen family. The Music player keeps the `MetrolistNowPlayingWidget` kind so placed widgets survive updates.

The app writes JSON snapshots to the app group's `UserDefaults` and square JPEG artwork to the group container's `Widgets` directory, then reloads widget timelines. `IosWidgets` binds the writers while the Compose app is running. `IosNowPlayingWidget` writes playback state and the like state. `IosPlaylistWidget` writes the same quick picks as Android, which `WidgetQuickPicks.kt` ranks for both platforms. `IosRecognitionWidget` writes every recognition result, including Siri's. `IosWidgetLabels` writes the widget text in the app language, because the extension has no string catalog. Each snapshot carries light and dark Material color roles built from the app's theme settings and, when song artwork colors are on, the artwork seed.

Playback, like and playlist buttons are `AudioPlaybackIntent`s that iOS runs in the app process. Their handlers act on the bound controller, so they do nothing until the app has started its Compose content. Recording needs the app in the foreground, so the Recognizer opens `metrolist://recognize` with a random token kept in the app group, which starts a recognition and shows the result as a snackbar. Without that token the link only opens the app, so web pages and other apps cannot start recording. Playlist tiles open `metrolist://playlist/`, `local-playlist/`, `auto-playlist/` or `history` links, and their corner button plays the pick.

## Troubleshooting

- For missing desktop resources, check the source directory and filename case.
- For protobuf errors, initialize `metroproto` and run `./gradlew :shared:desktopTest` to regenerate and test the codecs.
- If the configuration cache is stale, rerun the failing command with `--no-configuration-cache`.
- Never commit heap dumps, traces, account tokens or local configuration. They can contain private data.

Automatic backups are opt-in and keep the ten newest local archives. Android uses WorkManager, desktop runs while the app is open, and iOS requests background processing that the system may defer. Backup creation and retention cleanup are serialized. Failed retention cleanup retries without creating another archive.

MLX preserves primary and inline background word groups inside background-marked rows. Sharing retains distinct foreground and background vocals even when they sing the same phrase.

Desktop automatic backups recheck wall-clock deadlines at most five minutes after resume, rather than waiting for a full interval of awake time.
