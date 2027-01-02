# Rendering

## Artwork

Shared collection covers resolve through `LibraryCovers.kt`. Keep user-selected covers ahead of built-in resources. Android widgets and Android Auto use the same artwork provider for offline covers. Android's image loader also falls back to retained download covers when its normal request fails, including in the player and song lists. Retained download covers use a stable identity that ignores cache-busting revisions, query strings, display sizes and video renditions, so a refetched URL keeps resolving to the PNG already on disk. Legacy keys remain readable and are included when pruning.

Player and collection artwork use square, centered crops. Full-player video thumbnails use the same preview source as song rows, including the thumbnail without encoded letterboxing. Dedicated video shelves, episode previews and video playback keep their wide layouts. On iOS, managed playlist-cover identifiers resolve against the current Application Support directory so container relocation does not break covers. Delete only managed files after the database change succeeds.

Apple Music animated covers match versioned tracks against their full catalog titles before using the album artwork. Track and album qualifiers treat brackets and parentheses equally. Consecutive album notes beginning with `+` in trailing parentheses or brackets are ignored before matching names and detecting explicit or clean editions. Single and EP suffixes may differ across catalogs, while release labels such as Taylor's Version and Deluxe remain significant. A trailing label for the regular edition, `正式版`, "Standard Edition" or "Standard Version", is ignored unless Apple lists an album with the same label. A known album must match; only tracks without an album can fall back to a self-titled release. Song results carry artist and album names translated for the storefront. When none match, the service resolves the artist to an Apple ID and compares that artist's album rows, which keep the original album names. An artist written in two scripts, such as `五月天 (Mayday)`, resolves by its first name, then by the name in parentheses. The updated matcher discards stored lookup results from the previous rules. Android also bypasses downloaded Apple Music covers stored before this matcher change.

Spotify Canvas searches in the selected content language because Spotify localizes artist names and search results. It tries tracks from the requested album first, then other releases that pass the same title, artist and duration checks. This lets an EP or album track use a Canvas available on its single. Each Spotify track ID is queried at most once per lookup.

If no track matches in that language, the lookup requests the English metadata of the same video ID through a signed-out session and searches Spotify in English. YouTube Music publishes translated titles only in English, and each service translates different artist names, so the names can differ in the user's language. The English names only find a match: the artist, title and duration checks still apply, and the app never shows them. Version words such as "live" or "instrumental" must be the same on both sides.

Only a complete lookup counts as a miss. Timeouts, rate limits and server errors are not remembered. "Clear animated artwork cache" also forgets lookup results and makes the player drop URLs of deleted clips.

Desktop tries enabled Spotify Canvas and Apple Music providers in the configured source order and stops at the first result. A miss or provider failure starts the next lookup; cancellation stops the request. This avoids unused fallback requests on a preferred-provider hit, while misses wait for the preferred lookup before trying the fallback. Desktop asks Apple Music for the square result without resolving a separate tall variant. Existing complete Apple cache entries remain reusable; square-only results use separate cache keys so they cannot suppress tall artwork for other callers. Android keeps its existing lookup flow and square/tall resolution.

Tapping the small cover beside the title in the portrait player hides the canvas for that song and shows the large cover. Tap the middle third of the large cover to restore the canvas on release. The sides still wait for a second tap to seek backward or forward. A single tap on either side restores the canvas after that wait. In portrait the cover shrinks as soon as the canvas source is known, and the canvas fades in behind it on its first frame. Landscape layouts have no small cover, so they keep the still cover until that frame. If the canvas fails, the large cover returns. The choice is saved per song in `hiddenCanvasSongIdsJson`. Canvas lookups and preloads skip hidden songs, while Apple Music animated covers still play when enabled.

During a Mix blend the shared player hides the animated cover and closes its decoder. The two cookies only redraw while they move, at the start and the end of the blend.

Artwork lookups reject title, artist or album fields longer than 4,096 characters before normalization. Album suffix parsing is iterative and does not use recursive regular-expression matching.

In the Full screen style, the player crops wide still images to a centered square before filling the artwork pane. This keeps black side bars out of landscape and wide desktop layouts. Swipe previews and crossfades use the same video thumbnail as the current track. Portrait covers use artwork bleed and skip rendering until both viewport dimensions are positive.

Fullscreen continuation buffers use at most 1080 pixels on their longest side, including the cover used to generate them. The original artwork draws at display resolution; the cache retains only the continuation bitmaps. Blur generation is serialized across crossfading covers to bound temporary allocations during track changes.

Android mini-player video crops to its artwork slot. Expanded-player video fits its aspect ratio within the available space, with the player background outside the frame and controls inside it. The loading artwork keeps its crop through the first-frame fade. Fullscreen video uses fit, including letterboxing when the screen and video have different aspect ratios. Android video has no picture-in-picture mode.

Android full-player artwork uses software bitmaps so Compose and image decoding can share pixels. Export code copies hardware images when a software canvas requires it.

Official YouTube artwork hosts keep system DNS results, including VPN mappings; arbitrary artwork hosts still require public addresses. Android and desktop share the network interceptor that requires HTTPS on port 443, rejects URL credentials and limits artwork responses to 12 MiB. HTTPS certificate checks remain in place.

Notification requests decode at 512 px but fetch the canonical source when they use its disk-cache key, so full-player requests do not reuse a smaller encoded cover. Online requests refresh undersized images left under larger cache keys by earlier notification loads; offline requests and failed online refreshes retain their cached fallback. Refreshes replace the saved disk bytes only after the new response decodes, so an invalid HTTP 200 response cannot destroy a valid offline cover. Successful image decodes record their source in memory and disk metadata. A source that remains small then reuses its verified cache across loads and restarts instead of refreshing again.

Android session artwork also respects a ROM's positive `android:integer/config_maxBitmapSizePx`, capped by Media3's normal bitmap limit. Media3 scales decoded artwork before caching or publishing metadata, avoiding ROM scalers that recycle a bitmap shared by multiple metadata fields. ROMs without that integer retain Media3's normal limit.

Android has no `ColorSpace` for some embedded ICC profiles, and System UI crashes when it scales a bitmap decoded from such a cover. System UI reads the artwork URI before the session bitmap, so both paths are covered: `MediaArtworkProvider` re-encodes those covers as sRGB PNG files, and the session bitmap loader decodes every cover to sRGB. Android 7 has no `ColorSpace` and is unaffected.

Dimension-based recovery requires positive image dimensions. Prefetch requests keep cached bytes without attempting that recovery. Cache lookups preserve explicit precision and bitmap limits, including iOS now-playing artwork at 600 px.

Desktop and iOS decode covers with `FilteredSkiaImageDecoder`, because Coil's own Skia decoder resizes with nearest-neighbor sampling. Artwork composables pass `FilterQuality.Medium`, which adds mipmaps on Skia, so a large cached cover stays smooth in a small slot. Android draws `Medium` the same way as `Low`.

Android, desktop and iOS use the same artwork sizing and cache recovery interceptor. It checks consecutive missing cover sizes on the IO dispatcher and returns to the request context for each cache hit. Only one refresh runs per destination key. Waiting requests check the repaired cache before fetching again.

When skipping in the expanded player, keep the displayed track and decoded cover until the next cover or mini-player preview is ready. First open shows metadata immediately. Failed or missing covers advance to the new track without keeping old metadata. Keep the background fades and crossfade the title and artist together. Android's pause control follows playback intent between tracks, including a pause requested during loading.

Expanded-player artwork swipes show neighboring queue covers in portrait, tablet and landscape layouts, with directions mirrored in RTL. Swiping is enabled by default and respects the saved gesture setting, TV and touch-exploration restrictions, and Listen Together guest lock. Navigation stays available when neighboring covers match or are missing, and Android next-track availability includes unloaded playlist pages. Next-swipe availability follows the playback controller, including iOS autoplay restrictions and settings changes while paused. Repeat All previews wrap within the playback queue, excluding recommendations displayed after it. Android omits the next preview when another playlist page must load before repeat wrapping. Repeated Next requests during that load share one deferred skip, which applies only to the original queue entry. A swipe keeps its starting queue-entry identity and recenters without navigating if playback changes during the drag or settle. Restart detection checks the backend queue entry so an early position reset during a track change does not release the preview. A new swipe can cancel the artwork hold once playback confirms the new entry. If a queue change selects a different cover, release the frozen preview immediately. Seek feedback draws above the held cover, and landscape clips the swipe lane even with zero edge padding. A matching preview follows the queue entry until replacement artwork is ready or the five-second artwork wait expires; restarting the same song or cancelling a gesture releases it.

Transport buttons, seek bars, playback progress and their time labels stay left to right in RTL layouts in every player, mini-player and widget, because they follow playback time and not reading direction. Use `Arrangement.Absolute` for rows that hold them. `PlaybackProgressSlider` sets its own left-to-right direction.

## Widget layouts

`WidgetLayout.kt` in `shared` holds the buttons, groups and content each home screen widget shows, with the limits of every design. Settings stores only changed layouts. `fitting` hides buttons in reverse `WidgetControl` order when space runs out. The turntable applies that order separately to the top and bottom rows so each group stays in its chosen corner.

Android turns a launcher size into a number of slots in `musicWidgetSizePolicy` and `WidgetButtonSize`, and `bindWidgetButtons` adds one RemoteViews per button. iOS widgets have fixed families, so `IosWidgetLayouts` computes the buttons for each family and writes them to the app group for the extension.

Buttons in one group follow the Material connected button group on both platforms: each has its own background, a 2dp gap, full outer corners and small inner corners, and a selected like, shuffle or repeat button is fully round. `bindSegment` draws this on Android and `WidgetSegment` on iOS. Change both together.

The mini player widget copies `ExpressiveMiniPlayer`: its colors, sizes and artwork shape setting. Change both together. Its progress ring is smooth because widgets cannot animate the in-app wave.

The settings previews use the same renderers as the home screen. Android applies the widget's RemoteViews, and the iOS app target compiles the WidgetKit views and hosts them through `WidgetPreviewHost.swift`. Pass `WidgetFamily` to those views as a parameter, because only WidgetKit sets the environment value.

## Android artwork blur

`supportsNativeBlur()` reports RenderEffect support from API 31. Compose blur modifiers do not blur on API 30 or lower, including Android 10, API 29. Artwork backgrounds use the expanded player's `BlurredArtworkBackground` fallback there. API 31 and 32 retain native blur; API 33 and newer retain the existing artwork shader and progressive blur shaders.

`LegacyArtworkBlur.kt` copies and downsizes artwork to at most 128 pixels on its longest side, then calls the existing `blurArtworkPixels` on `Dispatchers.Default`. A four-entry cache shares results by source bitmap, generation and radius. Concurrent requests share the same calculation. Radius changes use the existing crop-based radius buckets. The reduced Coil request has a separate cache key and requests software pixels on old Android. Neither resizing nor pixel blur runs in a draw callback. The cache holds up to four source bitmaps as well as their small blurred copies.

The following audit covers API 29 and 30. A missing or failed artwork request still leaves the container or loading state; it does not supply an image to blur.

| Drawing | Before this fix | Current behavior |
| --- | --- | --- |
| Android standard and modern miniplayer, including its wide layout | Sharp artwork under the existing scrim | Expanded-player software blur with the same scrim and a 200 ms artwork fade |
| Shared standard and modern miniplayer | Sharp artwork under the existing scrim | Same software fallback and fade |
| Expressive miniplayer | Solid Material container and sharp artwork slot by design | Same by default; its Blurred artwork background uses the shared software fallback |
| Expanded player and lyrics artwork backgrounds | Software-blurred artwork, with a stronger scrim while processing | Same blur, now cached across background instances |
| Fullscreen player backdrop | Sharp artwork at 35 percent opacity | Software-blurred artwork at the same opacity, with an artwork fade |
| Fullscreen thumbnail backdrop and bottom extension | Software blur and software-generated progressive artwork bleed | Unchanged rendering and motion |
| Artist page and photo viewer backdrops | Software-blurred artwork | Same blur, now cached |
| Search top-result card | Sharp artwork at 38 percent opacity under its surface tint | Software-blurred artwork with the same opacity and tint, with an artwork fade |
| Liquid background | Animated layers with a downsampled software stack blur | Unchanged, including its existing per-frame renderer |
| Lyrics-share preview and exported image | Precomputed software-blurred artwork | Unchanged |
| Queue bottom and lyrics text edge modifiers | Sharp live content because the blur modifier has no effect | Unchanged; these are live-content effects, not artwork backgrounds |
| Wide player artwork edge modifier | Sharp artwork with the existing edge fades | Unchanged; the fullscreen artwork bleed has its own software blur |
| Seek feedback | White arrow without the optional blurred shadow icon; text keeps its shadow | Unchanged; the unsupported icon blur is explicitly gated |
| Lyrics text shadows and glow masks | Text rasterizer shadows and cached glyph masks | Unchanged; these do not require RenderEffect |

The background-style settings still select solid, gradient or blurred artwork. The Expressive mini player stores its choice separately from the other two styles and defaults to its Material container. Lyrics progressive blur retains its existing setting and API 31+ behavior.

## Mini player customization

`MiniPlayerCustomization.kt` stores one ordered button list per layout: Expressive, Modern, Vintage and the wide bar that replaces Vintage on tablets with a mouse. A blank list means the user has not edited it, so it follows the on/off switches of older versions. `MiniPlayerButtons` draws every layout's row. A row with a transport button stays left to right in RTL, and a row that does not fit scrolls instead of taking the title's space.

The settings preview draws the platform's own renderer. `SharedSettingsHost.miniPlayerPreview` supplies it, with actions that do nothing, and the preview pane drops pointer and focus input.

"Blur content behind the player" is separate from the Blurred artwork background, which blurs the cover. `contentBackdropSource` records the app content into a graphics layer, and the player sheet draws that layer again with a blur under a 75 percent tint. The sheet turns opaque in the first fifth of its expansion. The player must stay outside the recorded content, or it would draw itself.

The live blur needs API 32. API 31 has RenderEffect but does not redraw a layer that is drawn in two places when only its children change, so the blur would freeze while a list scrolls. Battery Saver on Android and Reduce Transparency on iOS pause it, and the player is then opaque. Video that plays in a `SurfaceView` behind the player cannot be captured.

## Desktop artwork blur

`ArtworkBlur.desktop.kt` keeps one viewport-sized raster snapshot per drawing node for expanded-player, lyrics-drawer and mini-player artwork blurs. A 1080 by 720 RGBA snapshot uses about 3 MB; a 4K snapshot about 32 MiB. Artwork, painter animation, crossfade, size, density and theme changes redraw the snapshot. Other redraws reuse it. Replacing the snapshot or detaching the node releases the previous image. The first blur and each invalidation still pay the full rasterization cost.

The cache applies Compose's `BlurEffect` filter, including its radius-to-sigma conversion, and draws the scrim into the snapshot. It keeps the original crop, scale, saturation, source background and clip. Apply the modifier directly to artwork drawing; child graphics layers can update independently of their raster parent. The shared mini-player uses this cache on desktop, native blur on Android API 31+ and iOS, and the artwork bitmap fallback on older Android. Shared shader backgrounds use their own preblurred texture cache.

On GPU backends the raster path can differ from the GPU filter by one channel step from rounding.

Wavy, Squiggly and Now Playing bars advance their phase from monotonic time at 30 updates per second. A phase write schedules its own rendering; waiting on the frame clock first schedules another render of the previous phase. Liquid, artwork-shape rotation and animated gradients write their drawing state after a monotonic delay, without requesting an intermediate frame. Their repaints share the playback clock's grid. Lifecycle and window visibility suspend hidden work.

Desktop live-badge pulses and Wrapped's decorative loops step at 20 updates per second. Visible unfocused windows reduce these loops, artwork-shape rotation, animated gradients and Liquid to 5 updates per second; each detached mini player uses its own window's focus. Playback progress, lyrics timing and user-driven transitions retain their cadence. Other platforms keep their existing decorative animation cadence. The Wrapped Home card's badge uses artwork-shape rotation: it spins only while music plays and settles when paused.

Turn covers and badges with `Modifier.turn`. Compose clips its layers through an outline, which Android's renderer ignores when it works out what to repaint, so one turning cover used to repaint the whole window on every step. On API 29 and later `turn` draws the layer into a platform `RenderNode` that clips to its bounds, and a step repaints only the area between the turning elements. Older Android versions still repaint the window. This only helps layer property changes such as rotation. Redrawing the content of a layer still repaints the window. Artwork-shape rotation also stops under the expanded player and other content that covers it.

## Desktop software rendering

Skiko's `SOFTWARE_*` backends rasterise the whole window on the CPU for every repaint, including each seek bar step. `softwareRendering` records the backend the main window actually got. When it is set, the Liquid background uses the 128 px blur cache in place of the artwork shader, which costs about 95 ms per 1080 by 720 frame on one core, and static artwork backdrops draw the shader once into a downscaled raster snapshot until artwork, size or style change. On GPU backends, desktop Liquid (capped at 160 px on the longest side) and non-mirror static blurred shader backdrops (downscaled up to 4x and capped at 512 px) rasterize into a reused downscaled snapshot that the GPU upscales linearly, while full-resolution mirror-seam backdrops reuse a cached picture shader; this avoids running full-viewport shader passes and prevents 20 Hz Liquid ticks from churning the Skiko GPU cache.

## Icons and attribution

Shared glyphs come from Google's [Material Symbols](https://github.com/google/material-design-icons/tree/10ecc14790612ca8fd164e3f4ffe9c16fc50d5b7/symbols/web) under [Apache 2.0](../assets/material-symbols/LICENSE). `scripts/generate_material_symbols.py` pins the source revision and glyph mapping. Keep weight 400, grade 0, optical size 24, fill and mirroring consistent with that mapping.

Run `python3 scripts/generate_material_symbols.py regen`, then `verify`. For an upstream refresh, pass `--revision <full-sha>`, update `UPSTREAM_REVISION` and record the SHA in the commit body. `taskbar` regenerates Windows ICOs with `rsvg-convert` and Pillow. Run `python3 scripts/test_generate_material_symbols.py` after generator changes.

Gradient artwork lives in `assets/app-icons/gradient/`; the alternate icons are by Kayé and Tenzor. Launcher, brand and tray art are separate from Material Symbols. Preserve their source artwork and notices. Last.fm artist biographies keep their attribution link to Last.fm.

## Motion and visibility

Use the theme's MotionScheme and respect system animation duration scale. Keep enter and exit transitions mounted until they finish. Interrupted transitions must resume from their current state.

Settings, History, Statistics, About and Listen Together settings use one title that moves and shrinks into the toolbar as the app bar collapses. Its position and typography follow the scroll fraction directly, so reversing a drag reverses the title motion. Material still handles the app bar's height, fling and background. Drags starting on controls update the same scroll state and use its fling handler to settle. The expanded title uses the width below the controls; their full widths are reserved before the title enters their row. Long titles ellipsize, including in RTL layouts, and constrained bars keep the title inside their measured height.

Shared dialogs and button popups use the theme's fast effects spec for opacity and fast spatial spec for a 0.95-to-1 scale. They do not register shared bounds or hide the opening control. Animation values are read in `graphicsLayer`, without frame-by-frame composition or measurement. Page transitions and bottom-sheet slides use their own motion. Android's devices sheet wraps its content. Devices found while it slides in retarget the slide, and later changes animate its height through `animateSettledContentSize`.

Popup input guards belong to each popup session. Completion and cancellation release them in `finally`; disposal clears the session. A superseded animation cannot release a newer request's guard. The closing popup is removed after its animation, while sheets keep their own dismissal lifetime. Sheets dispose their modal window once they move out of view, even while PopupContent retains the parent through its exit animation. Dismissal observation stays active when a new presentation reuses that retained sheet state. Programmatic hide calls keep the parent menu alive until Details or Equalizer takes over. A held drag can still reverse at the hidden anchor.

The portrait player's canvas controls fade and expand or shrink. Its queue toolbar fades and slides; title and seek rows follow canvas and fullscreen-lyrics state. Queue-toolbar alpha uses drawing modulation so Screen-blended controls can sample the artwork.

Player expansion clips both content layers to the moving container. Check reversing expansion and collapse, short drags and navigation insets. DEFAULT seek sliders must follow the [agent rule](../AGENTS.md#implementation-rules).

On iOS, the navigation scaffold stays in layout behind the player. It skips drawing only when the opaque player has settled at full height. Dragging the player restores drawing.

Animated artwork and lyrics run only while their content is visible. Hidden players must release frame work while keeping playback. Check resumption at the current position after backgrounding, minimizing or switching workspaces. Hyprland window handling is in [desktop rendering](desktop.md#implementation-notes).

Desktop seek bars update their progress value once per pixel of travel, based on duration, measured width and playback speed, within 16 to 250 ms. Time labels read the same clock as the seek bar and update when the displayed second changes, so a label change shares a repaint with a progress step. WAVY and SQUIGGLY tracks keep their playing animation; lyrics have their own frame rate. Bottom-bar titles and artists scroll once per track, like the mobile mini-players; the expanded player title scrolls continuously. Android and desktop marquees move in whole pixels at most 30 times a second on the playback animation clock, and stop while the window is hidden. Each step records the text into one layer, draws it twice and repaints the whole window.

The expressive mini-player title and artist stay on one line and show an ellipsis when space runs out, before and after their marquee pass, including with custom fonts.

## Lyrics

Shared lyrics live under `shared/src/commonMain/kotlin/com/metrolist/shared/ui/components/lyrics/`. Read the selected renderer and its position/visibility inputs before changing timing. Keep song offsets, global offsets and retimed timestamps consistent with tap-to-seek diagnostics.

Lyrics and player lyric captions disable standard font ligatures so letters such as `fi` stay separate. Background vocals, translations and romanization inherit this text style.

Scrolling Add buttons keep trailing padding outside the animated label so expansion and collapse keep an inset. Their width, label fade and scroll-driven slide animate.

Expressive and Braccato active lines request wall-clock frames only while playing. Their positions are snapshot state, so a paused line still redraws after a seek. Animation visibility is separate from playback ownership. Pausing or hiding a view must not alter the queue or playback clock. Test line changes, word timing, scrolling, selection and returning from a covered player with the affected style.

Lyrics animations start inside `withLyricsMotion`, which fixes the motion duration scale. On Linux and macOS desktop builds, it also paces animations on displays above about 83 Hz: each step waits for the next 16 ms grid tick after the last frame, the same grid that the smooth lyrics position uses. Without it, every word, line and scroll animation steps on each vsync, so a 180 Hz display runs the animation work three times as often as the position changes. Each animation starts unpaced and measures its first three frames to recognize a fast display. Slower displays stay on vsync, because a wait for the grid ends too late for some vsyncs and the scroll then skips frames, most of all when the UI thread is busy. Windows skips the pacing because Swing timer delays round up to the system's ~15.6 ms tick, which makes frames miss vsync. Start new lyrics animations inside `withLyricsMotion` instead of calling `withFrameNanos` directly.

The lyrics list uses one frame callback for all moving rows. Each shift keeps its own start time, delay and spring curve so a second scroll can start before the first settles. The clock stops when the last shift ends.

Progressive lyrics blur creates its boundary animations only while blur is supported, enabled and visible, outside manual scrolling and selection. Its 350 ms transitions use `withLyricsMotion`, and the platform modifiers read the boundaries during layer updates instead of composition.

Romanized word wipes reuse padded glyph masks and cache their gradient by colors and band width. Moving the band translates the mask overlay; it does not rebuild the gradient. Masks are rasterized on first use and retained with the line layout. Main-text wipes keep their existing joining-script rendering.

Player lyric captions have a separate alignment setting, centered by default. They reserve two line heights and center shorter text vertically. Keep the text crossfade without a size transform and measure the full content height so incoming lines, translations and romanization remain visible.

## Themes

Dynamic is the default palette for new installs. Updates preserve the saved palette style.

Generated palettes use MaterialKolor 6's upstream color engine, which corrects Expressive primary and on-primary colors for warm and pale seeds. Tonal spot, Vibrant, Expressive and Neutral use `SPEC_2025`; the other bundled styles resolve to `SPEC_2021` upstream. The 2026 specification applies to CMF, a separate palette that requires a second seed color. The selected palette style and accessibility contrast still apply to artwork, custom colors and Samsung wallpaper palettes. Other Android system palettes use the platform's color roles.

The color scheme and typography are static composition locals, so a new instance of either recomposes the whole app. `MetrolistTheme` must not read state that changes while the player or a page animates. The status bar icon color follows the player and artist headers from its own composable for this reason. A color change takes at most eight steps at any refresh rate, and both ends of the animation return their original scheme, because each new scheme recomposes the whole app. The first scheme and light or dark switches are generated at once, and new artwork seeds run on a background dispatcher because generating one can take over 100 ms on slow phones.

Android publishes system dark mode to shared settings before palette resolution. Check Auto mode after a system theme change. Player action groups use Screen blending over non-solid dark backgrounds and SrcOver in light mode or over solid backgrounds. Filled player controls pair surface-variant containers with on-surface-variant icons, including over artwork in light mode.

Static fullscreen artwork uses normal compositing for player controls so bright covers cannot wash out their containers and icons. In portrait, the title, artist and seek bar timers stay white on every cover, while the seek bar and buttons keep the player palette. The artwork bleed draws a scrim in the cover's darkened shadow tone instead: it fades in above the measured title, deepens toward the bottom edge, and a lighter one sits under the status bar and top buttons.

Android status bar icons follow the full player's foreground contrast while the player is visible. When the portrait queue sheet expands, its themed surface fades in behind the status bar inset and status bar icons follow that surface once the sheet is at least half expanded. When a sheet such as Details opens over the player, the status bar keeps the player contrast and the navigation bar follows the sheet theme. Collapsing the player or pausing the activity releases its override, so the app theme and artist header control the icons again.

Artwork palettes request a fixed source and decode at 128 px with a separate memory-cache key. Google artwork uses 256 px sources; YouTube video thumbnails use the bar-free `mqdefault` source. Palette requests do not reuse larger display thumbnails, so artwork load order and URL size variants cannot change the sampled colors. Animated covers do not supply palette frames.

Seeds use Material's Score over exact color counts from samples of up to 128 pixels per side. Keeping the sampled colors avoids merging sparse accents into neutrals. Grayscale artwork uses Material's blue fallback. Desktop samples the current track once, independently of displayed artwork. Track changes cancel the previous palette request and keep the current colors until the next palette loads. The main window, player controls, dialogs, snackbars and detached mini player share one animated scheme. Windows accent colors apply only when a system palette is requested and no artwork seed is active; they never replace a custom or artwork seed that happens to match the default color.

Car lights take the primary, secondary and tertiary roles of the scheme the app is showing, but resolve it in `CarLights` without the UI so the lights keep following the music while the screen is off. The tracker repeats the scheme selection of `MetrolistApp` and `MetrolistTheme` from the artwork seed, the theme settings, Android's contrast setting and system configuration changes. Change both places together when theme selection changes. A configuration change also writes the system dark mode to shared settings, as `MetrolistApp` does. Vivid colors keep the hue of a role and raise its saturation, because pale Material tones show as near white on RGB LEDs.

On desktop, the Full screen thumbnail style keeps its cover while lyrics are open. In wide windows the cover shrinks towards the top start corner and fades out above the controls, which move over its faded end, and the lyrics take the controls' place. In narrow and portrait windows the cover blurs and darkens behind the lyrics, which sit above the controls. The Compact style shows a small cover over the controls, beside the lyrics in wide windows and above them otherwise.

On iOS, wide windows can show artwork beside the controls. Portrait windows keep the single-column layout for canvas playback, the active lyric line and full lyrics. In landscape the lyrics get the wider pane, with the playback and queue controls grouped alongside them.

The landscape TV player uses Liquid's own shading behind the controls. Fullscreen covers and other artwork backgrounds keep the TV scrim. Solid backgrounds keep their surface and content color pair. Both color changes animate with the theme motion scheme.

The full-screen artwork style also applies to audio tracks in immersive landscape mode. Immersive mode hides system bars without changing the selected artwork style. Playing music videos retain their inline surface and fullscreen controls.

Current-song rows use a pill container, scalloped artwork and matching content colors. Color transitions run in both directions. Preserve playing/paused accessibility descriptions without a repeating list animation.

## Contrast

Light-theme Liquid backgrounds use a white wash with dark controls. Fullscreen video backdrops retain light controls. Lyrics use the same foreground polarity for blending and contrast scrims; additive blending applies only to light text.

The landscape fullscreen contrast wash covers only the controls half in phone landscape, so the artwork keeps its brightness. Tablet layouts and an open queue stack the controls over the artwork, so the wash fades in over the artwork too. Canvas backdrops in phone landscape use the same horizontal wash with the Vintage and Classic players. On Android phones the Modern player instead fills the screen with the canvas, uses the portrait top and bottom gradient, and places the title, a compact transport, the seek bar, the connected buttons and the overflow along the bottom edge. Fullscreen lyrics there keep the cover beside the lyrics, with the title, compact transport, exit and overflow buttons on it. During playback, the canvas seek bar, like, share and connected buttons and the cover exit and overflow buttons fade out after 15 seconds without a touch or key press, or after the longer system accessibility timeout. The countdown waits while a finger is down and stays off during touch exploration. Any touch brings the controls back.

## Foldables

`currentWindowPosture()` in `ui/navigation/WindowPosture.kt` is the fold posture for shared layouts. Android reads it from Jetpack WindowManager. On iOS, `IosDisplayRegionsHost` reports active iPhone Duo fold regions from `UIView.reservedRegions(kind: .division)`, so a half-open book posture splits `AdaptivePanes` at the hinge and tabletop uses the bottom bar, as on Android.

When iOS lays bars out vertically and the status bar sits in one top corner, as on the iPhone Duo inner display in landscape, UIKit still insets the whole top edge. `IosDisplayRegionsHost` replaces that top inset with a column under the status bar through the root controller's `additionalSafeAreaInsets`, so content keeps the full height beside it. It changes nothing while the status bar is hidden, spans the top edge or sits away from the side edges.
