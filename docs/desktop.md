# Desktop

## Page chrome

The desktop content surface has no tonal elevation. An elevated parent tints nested Scaffold surfaces while top bars draw their raw theme color, leaving a dark band above the tinted body. Keeping the parent at zero elevation makes page bars and bodies use the same theme surface. This applies to every page in the desktop content host. Settings overlays and dialogs keep their own surfaces. Listen Together's lobby omits its top bar when it has no title, navigation or actions; an active room keeps its toolbar.

The layout stays composed beneath the expanded player and settings. After either overlay finishes entering, covered content stops shimmer, visual playback-position collection and animations that honor content visibility. The expanded player also stops this work while settings covers it. Dismissal resumes the underlying visuals as soon as the exit starts. Playback keeps running, and visible progress catches up when uncovered. Live seek-wave motion stops while playback is paused.

Check opening, dismissing and reversing both overlays during playback and loading. Include settings over the expanded player, hidden and minimized windows, workspace changes, and independent focus changes with the detached mini player open. Verify the retained page and scroll position, progress catch-up, lyrics and pause/resume behavior.

Desktop account buttons keep their avatar visible while the popup transforms. Popup bounds use window coordinates measured outside the animated layer. Dismissal waits for the return animation before navigation. Player overflow rows use the same Material menu item shapes as other desktop menus, with rounded ends and small inner corners.

Video statistics, Storage usage and History clock refreshes suspend while their window is hidden or minimized. Visible windows keep their existing refresh intervals, and History refreshes immediately when its window returns.

## Backup file dialogs

Linux backup, restore and playlist-file imports keep FileKit when the XDG file-chooser portal is available, so Flatpak can grant access to files outside its sandbox. When the portal is unavailable, Swing and AWT fallback dialogs run on the Swing event dispatch thread. Onboarding restore uses the same picker. Other platforms keep FileKit. File reads and backup work run off the UI thread.

## Player state

The main desktop window remembers separate preferred widths for the Queue and Lyrics side panels. Drag a panel's resize handle to change its preference or double-click the handle to reset that panel to 360 dp. When both panels are docked, each can use half the space beside the main content plus any unused space from the other panel. The window can temporarily display either panel at a smaller width and restores its preferred width as space becomes available. When the window can only fit one panel, the most recently opened panel stays visible. An overlay uses the panel's saved width up to the available window space.

The desktop queue caches metadata, row labels and total duration until queue entries, metadata or artist aliases change. Like and download selectors publish only IDs in the queue or its suggestions. Flag updates reuse unchanged rows; skipping and selecting tracks reuse the cached presentation.

`DesktopPlaybackController.position` exposes backend position samples separately from `presentationState`. The full `state` combines them only for active collectors, and its synchronous `value` and `replayCache` reads attach the latest position. Callers that need `positionMs` or `canSkipPrevious` must keep using the full state or the position flow. Wrapped uses presentation updates while its soundtrack is disabled and the full state while it needs to detect changes to paused playback. Player and lyrics cast selectors observe connection and buffering flags without observing cast position.

## Fullscreen player

Player style offers Standard, Vintage and Classic. Classic uses the shared Repeat, Previous, Play/Pause, Next and Like row, Share and More beside the title, and Queue, Sleep timer and Lyrics below the desktop actions. Volume, Shuffle, Cast, video and fullscreen controls keep the desktop action group. Classic follows the same stacked and wide layouts, lyrics transition and artwork setting as the other styles. Its video controls also use the Classic transport row. Listen Together guests keep their playback restrictions and the title's Like action. A saved Classic selection stays selected in settings.

The fullscreen player's exit button restores the previous window placement and closes the expanded player. F and Escape keep the expanded player open when leaving native fullscreen. Artwork and video use the same expanded-player state, so switching between them keeps the window fullscreen. The video controls include a video button to return to artwork.

Windows keeps its native borderless style and placement snapshot separate from Compose's placement. Exit restores the saved style, frame, bounds and maximized state. A window restored in native fullscreen exits to its last normal placement instead of saving fullscreen as the restore target. Fullscreen changes the existing window's style and placement; video does not embed a native surface.

On Linux and macOS, restoring a maximized window first clears native fullscreen, then reapplies the saved placement. The player button and macOS menu use the same placement setter.

Windows paints behind the maximized frame insets and applies the theme background to the AWT and Skiko backing components during startup and normal use.

Windows caption hit testing takes its own snapshot of Compose scene layers and reads their `boundsInWindow` property to locate dialog controls under the caption. Native window callbacks must not use Compose's reusable layer-copy cache, because rendering can traverse that cache at the same time. Popup order, focused-popup blocking and passive popup-source observers keep their existing hit-test behavior. On Windows, open Edit lyrics in normal, expanded-player and fullscreen windows, then close it with the back arrow and Escape. The arrow must close the editor without dragging or maximizing the window.

Connected action groups use the shared Material shapes and spacing, with fixed corners during press and selection. The fullscreen artwork player's action buttons are 40 dp tall, and its transport buttons share one height. Overflow sizing includes minimum touch targets and the gap before the overflow button so the last visible action has the trailing corners. The bottom volume button stays round beside overflow, with a 12 dp gap before the volume segment.

Appearance > Player style > Player thumbnail style offers Compact rounded and Full screen. Compact rounded uses the shared player artwork shape and the selected crop setting. Full screen uses the shared mobile artwork backdrop in the expanded player, with a blurred continuation in stacked layouts and artwork beside the controls in wide layouts. Static stacked artwork supplies the title and artist contrast color from their measured bounds. Lyrics restores the compact cover. Bottom-bar and detached mini-player artwork keep their own compact presentation, and music-video playback keeps its aspect ratio and controls.

## Keyboard shortcuts

On non-QWERTY layouts, mapped symbol shortcuts (backquote, minus, equals, numpad plus, comma and slash) match the physical key position while the app window is active; letter shortcuts match the character the layout produces. Windows captures scan codes with a low-level keyboard hook. macOS listens for key events through a listen-only event tap and requires Input Monitoring permission in System Settings > Privacy & Security. Linux captures physical keys only with the X11 toolkit, including XWayland, and requires the Xtst runtime library. Native Wayland has no physical-key capture. When capture is denied or unavailable, those symbol shortcuts fall back to AWT's key code and character; non-QWERTY layouts may then behave according to the produced character. A captured key without a mapped physical position does not match a physical-position shortcut.

## Miniplayer

On Hyprland, enable **Settings → Appearance → Miniplayer → Keep miniplayer visible across workspaces**, then reopen the miniplayer. Hyprland pins the floating window to the workspaces on its monitor. The setting is off by default.

On Linux, drag the bottom-right corner to resize the standard miniplayer. Focus mode keeps its fixed size. Both layouts include a volume button and slider; the button mutes and restores the previous volume, and the mouse wheel over either adjusts volume. Smaller windows hide secondary controls, starting with the volume slider. With lyrics enabled, taller windows show a scrollable list. Dragging the lyrics scrolls the list and leaves the window in place.

The Linux miniplayer and player top bar use the main window's X11 drag handler, which avoids Compose's JBR window-move lookup. When Java does not export its X11 peer APIs, the handler falls back to pointer-based window positioning. The player top bar uses it with both system and custom window frames. Both JVM and native packages use this handler. Linux keeps the miniplayer window opaque, because some backends stop drawing transparent undecorated windows, so both layouts use square corners there.

Check both layouts on a Linux desktop with the packaged JVM AppImage and native AppImage. Verify dragging, playback buttons, seeking, opening and closing, focus-mode control fades and pressed-button springs. Repeat on X11 and XWayland with OpenGL and software rendering.

## Windows taskbar

The thumbnail toolbar keeps its COM object on one STA thread and pumps native messages while waiting for updates, as required by [COM's STA message loop](https://learn.microsoft.com/en-us/windows/win32/com/single-threaded-apartments). Registration waits for `TaskbarButtonCreated`, as [Win32 requires](https://learn.microsoft.com/en-us/windows/win32/shell/taskbar-extensions). Registration, updates and cleanup share one background thread and use the captured HWND without asking AWT for the peer from that worker.

The [Nucleus JNI implementation](https://github.com/NucleusFramework/Nucleus/blob/8801e033d0080f595611d95dc3790e79f915b330/launcher-windows/src/main/native/windows/nucleus_launcher_windows.cpp) calls COM synchronously on its caller's thread. The app's window procedure receives thumbnail clicks and posts playback actions to the EDT, so Nucleus does not install a competing subclass from the worker. The window procedure accepts a null settings-group pointer in `WM_SETTINGCHANGE`.

With logging enabled, `WindowsWindow` records native minimize and restore sizes and whether restore reaches the EDT.

## System media controls

Linux MPRIS publishes position anchors once per second while playing. Playback, seek, rate and track changes still publish immediately. [MPRIS clients extrapolate position from Rate](https://specifications.freedesktop.org/mpris/latest/Player_Interface.html#Signal:Seeked), so paused playback needs no periodic anchors.

## System tray

On Linux and Windows, Metrolist uses `ComposeNativeTray` to integrate with native system notification areas (StatusNotifierItem/D-Bus on Linux and Shell_NotifyIcon on Windows). Left-clicking the tray icon toggles window visibility when `desktopTrayToggleOnClick` is enabled, and right-clicking opens the tray context menu.

The native tray uses the packaged PNG on Linux and ICO on Windows through the library's file-path overload. Its Painter overload queries the native theme detector again, which can crash the tray after the startup observer has caught a native linkage failure. The app keeps the configured theme and the last detected system appearance when that observer is unavailable.

On macOS, Metrolist uses Compose Multiplatform's stock `Tray` backed by OpenJDK's `java.awt.SystemTray` (`CTrayIcon`) to avoid AWT/AppKit event loop deadlocks. On macOS, left-clicking opens the native status bar menu, and right-clicking triggers the window toggle action when `desktopTrayToggleOnClick` is enabled. Template rendering is explicitly enabled via the `apple.awt.enableTemplateImages` system property so macOS automatically adapts icon contrast to the menu bar appearance. Native macOS images register `CTrayIcon` and `CMenuItem` callbacks for JNI accessibility.

The tray menu toggles miniplayer visibility independently of the main window. Closing the main window to the tray does not stop miniplayer controls.

## Linux audio setup

Desktop uses bundled FFmpeg to decode audio. On Linux, both JVM and native builds send PCM16 directly to the host's `libpipewire-0.3.so.0` through JNA, requiring PipeWire 1.2.7 or newer. Each player owns a PipeWire stream and thread loop, including both players during crossfade. The renderer writes to a bounded 150 ms PCM ring, and a feeder queues up to 150 ms of native PCM. PipeWire consumes those buffers on its native data loop without entering Java. State and drain callbacks run on the separate thread loop. A newly started stream outputs two graph cycles of silence before its first buffer plays, so a paused player that will take over output starts its empty stream early. This applies to a stream-renewal replacement while it waits to take over, and to the preloaded next track while the current one plays. Pausing stops both early streams. Windows and macOS continue to use Java Sound.

The native buffer pool holds up to 32 graph quanta, capped at 150 ms of queued PCM. One feeder thread per stream refills it independently of the decoder. Each refill deadline is half the remaining native audio duration, capped at 20 ms, and subtracts elapsed time if the runtime pauses before waiting.

The feeder waits for more PCM or an end-of-track drain when only a partial quantum remains. Keeping normal buffers at the requested quantum preserves playback position and retained-audio recovery. Native queued PCM can keep playing through brief runtime pauses without a Java callback on each graph cycle.

PipeWire uses the system's default sink unless `PIPEWIRE_NODE` names a target node or object serial. The desktop player's `setPreferredDevice` accepts the same identifiers and switches output while retaining unplayed audio. The selected device reaches preloads and replacement players. PipeWire session managers can also move an existing stream between sinks.

Linux FFmpeg JARs exclude ALSA, PulseAudio, JACK and PipeWire libraries. JVM distributions, AppImages and native-image builds use the host's audio libraries, configuration and plugins. No Linux target keeps a bundled ALSA fallback. `verifyLinuxAudioLibraries` checks JVM package directories and JARs after packaging, including when other packaging checks are disabled. Native builds check their input classpath before compilation and their output directory before packaging. To check a directory, JAR or tarball directly, run `python3 scripts/desktop-native-image/verify_linux_audio.py <path>`.

When the PipeWire library is too old or the library or daemon is unavailable, Metrolist uses Java Sound for the rest of the session and shows one non-blocking notice. Pure PulseAudio and bare ALSA systems keep this legacy output. A disconnected or stalled PipeWire stream also switches to Java Sound and replays retained unplayed PCM. A failed replacement or drain reports an audio-output error. Restart Metrolist to retry PipeWire.

The legacy path tries named `default`, `pipewire` and `pulse` ALSA mixers. Java Sound's default line is used only when none of those system routes is listed. An explicit `javax.sound.sampled.SourceDataLine` property controls only this legacy path. PulseAudio fallback requires the distribution's ALSA integration; PipeWire's native path does not require `pipewire-alsa`.

Flatpak grants access to `xdg-run/pipewire-0` for native output and retains `--socket=pulseaudio` for fallback. The host or sandbox runtime must supply libpipewire and its SPA plugins; packages do not bundle them. Check the socket and actual output inside the sandbox, including after device changes.

For microcuts, export the playback event log immediately. Output-underrun records describe the buffer and time between writes; they do not identify the cause by themselves.

At the end of a track, PipeWire drains the PCM ring and waits for the stream's drained event. A five-second timeout reports an output error; pause suspends that timeout. Position accounting subtracts PipeWire's queued frames, resampler buffering and device delay. The Java Sound path retains its wait for the remaining PCM buffer duration plus 250 ms, so mixers that never report an empty buffer can still advance.

Music-video buffering follows audio-buffer changes and decoded frame timestamps, sampled at whole media seconds, without a polling timer. Hidden video clears the buffer indicator. The stall watchdog arms only while visible video expects frames and audio is playing, after loading or seeking completes. Pausing cancels its deadline; resuming or completing a seek starts a fresh deadline. It waits until the last frame's eight-second deadline, or sixteen seconds before the first frame, before checking for recovery.

For music, the incoming track becomes current when its prepared player starts playing. Next skips past it. The outgoing player fades on its own playback clock and closes after its queued audio plays. Pause, seek, a new track request or an output change stops the outgoing player. When either track is a podcast episode, the handoff waits until the fade ends so SponsorBlock can still seek within the episode. On that path, Next shortens the remaining fade to 300 ms and keeps the incoming position. Same-album gapless playback skips the fade.

## Linux login

Embedded login requires WebKitGTK. Linux credentials require libsecret, `secret-tool`, `dbus-send` and a running Secret Service. Install these runtime dependencies through your distribution.

Linux launchers default `WEBKIT_DISABLE_DMABUF_RENDERER` and `WEBKIT_DISABLE_COMPOSITING_MODE` to `1` to avoid black-window and GBM failures. Ordinary launchers preserve exported overrides; Flatpak forces both values.

## PO tokens

The hidden PO-token WebView is created on first use and reused until shutdown. Idle release navigates it to `about:blank`; the next request loads a fresh attestation document. This bounds native views and contexts because Wry 0.54.2 can retain them after disposal. One idle WebKit process can remain resident. Login and Last.fm views keep their own lifecycles.

After three page-bound minter failures in a row on one network, the provider stops advertising webpage attestation and serves tokens from the bundled sidecar until the next network change, so clients that accept sidecar tokens keep playing. SABR requests use only providers their client accepts, even if the provider changes while a request waits. When the sidecar cannot start, the WebView minter is used again.

On Windows, native WebView creation failures disable embedded browsers until restart. A login or browser view then shows an error dialog that points to the WebView2 Runtime; the raw error goes to the log. Failures in the hidden PO-token and Last.fm WebViews only log. Pending PO-token requests fail without waiting for the browser timeout, and playback can continue without a PO token. WebView2 error `0x80070002` means the runtime could not be found. Install or repair the [Microsoft Edge WebView2 Runtime](https://developer.microsoft.com/en-us/microsoft-edge/webview2/). The PO-token browser profile uses `%LOCALAPPDATA%/Metrolist/WebView2`, outside the portable ZIP or installation directory. Backup restore imports settings before startup; it does not create a WebView or validate login. Windows YouTube login runs in `metro-wv2-helper`, not the hidden PO-token WebView. When the helper cannot create a WebView2 environment, it exits with code 3 and the login dialog says WebView2 is missing or blocked and offers Token login. Runtime repair is not possible when a group policy blocks WebView2. The bundled bgutil PO-token sidecar writes its output to the playback log as debug entries with secrets redacted.

## Discord login

Hiding the window to the tray keeps Discord presence while playback continues. Loading and buffering show the track without a pause indicator or running timestamp. Paused tracks show ⏸ and clear after ten seconds, including while a window is visible. Reopening a window or refreshing RPC does not restore an expired paused track; resuming playback restores presence. Dismissing playback shows Browsing instead. Quit, SIGTERM and the JVM shutdown hook clear presence before closing the connection. A fresh connection sends an empty presence before publishing the current activity. A forced process kill cannot run cleanup; Discord controls how long the disconnected Gateway session remains visible. Track-end timestamps describe playback progress and do not guarantee presence expiry.

Presence updates follow track, play/pause, seek, speed, duration, artwork and integration-setting changes. Discord renders elapsed time from playback timestamps, so ordinary progress does not rebuild presence. Disabled integration skips playback updates. Gateway heartbeats keep their protocol schedule.

Desktop Discord login opens the default browser with a PKCE authorization URL and the `metrolist-auth://discord/callback` redirect. The waiting dialog offers Cancel and Open again. Callbacks use the saved two-minute session, require the exact redirect and state, and consume the verifier before token exchange. macOS open-URI events and second-launch arguments on Windows and Linux enter the desktop URL handler. A callback can restore a pending session after an app restart.

Windows registers `metrolist-auth` under `HKCU\Software\Classes` for the running packaged executable, including portable ZIPs. The macOS bundle declares the scheme beside `metrolist`. AppImage, Arch, Nix and Flatpak desktop entries advertise `x-scheme-handler/metrolist-auth`. Linux login refreshes a hidden per-user callback entry for the running install and verifies its `xdg-mime` association. It replaces the entry atomically so failed writes preserve the previous handler. An existing package association may point to a moved or deleted AppImage, so its desktop-entry name alone does not establish that callbacks work. AppImage registration uses the persistent AppImage path; native Linux packages use the launcher wrapper. Nix sets `METROLIST_LAUNCHER` to its outer package wrapper so callbacks retain the FHS environment and libraries. Installed Flatpak uses its exported desktop entry.

The embedded login is used when registration fails, when a macOS launch lacks a bundle or open-URI support, or when an unpackaged JVM launch has no native launcher. When Flatpak owns the Linux callback association, other installs use embedded sign-in and leave that association intact. Linux registration requires working `xdg-mime` and writable user application data. Browser launch failure keeps the waiting dialog available for retry.

## Matugen colors

Appearance's Matugen colors switch replaces the app's color scheme with the one [Matugen](https://github.com/InioX/matugen) generates from the wallpaper. It is off by default, and nothing reads or watches the palette file while it is off. While it is on, Material You, the theme color, song artwork colors and palette style are disabled. Light, dark and pure black still follow the theme setting.

Copy [`matugen-template.properties`](matugen-template.properties) into Matugen's templates directory and add it to Matugen's `config.toml`:

```toml
[templates.metrolist]
input_path = "~/.config/matugen/templates/metrolist.properties"
output_path = "~/.config/metrolist/matugen.properties"
```

The output path follows `XDG_CONFIG_HOME` on every platform, like `settings.properties`. Flatpak reads `~/.var/app/com.metrolist.desktop/config/metrolist/matugen.properties`. Run `matugen image /path/to/wallpaper`; the app reloads the file when Matugen rewrites it. A file with a missing or malformed color is logged and ignored, keeping the last valid palette. Deleting the file restores the normal theme.

## Display density

Linux JVM and native launchers preserve `XCURSOR_THEME` and `XCURSOR_SIZE`. They prefer a positive `Xcursor.size` X resource before querying the desktop's cursor size. In KDE sessions they read Plasma's `kcminputrc` through `kreadconfig6` or `kreadconfig5`, without applying GNOME cursor defaults. Missing or automatic cursor sizes stay unset for the toolkit to resolve.

Appearance's Display density scales text, icons and controls on top of the system scale. Desktop uses the same 55% to 200% presets and saved preference as Android. Changes apply live to the main window, mini player, Compose dialogs and popups. Library grid columns controls only the library column count.

Linux selects native Wayland whenever `WAYLAND_DISPLAY` or `$XDG_RUNTIME_DIR/wayland-0` is available, including sessions that also expose `DISPLAY`. Both JVM and GraalVM native-image builds use Nucleus's Tao backend (`nucleus.window-runtime`) through GTK 3 and EGL, with `GDK_BACKEND=wayland` and no AWT or X11 connection. GTK initialization is checked before entering Tao's native loop. If the Wayland process fails unexpectedly and an X11 display is available, Metrolist retries once in a fresh XWayland process. Packaged Linux launchers also detect native process failures, but retry only after the application records an actual Wayland selection. JVM overrides `-Dmetrolist.useWayland=false` and `-Dmetrolist.useWakefield=false` therefore keep the X11 recovery path. The fallback covers startup failures and later crashes. Normal exits and intentional termination skip the retry. Intentional shutdown clears fallback eligibility before cleanup starts. SIGKILL, including an OOM kill, also exits without retry because the launcher cannot distinguish it from an intentional forced stop. Subsequent external launches and in-app restarts try Wayland again; internal JVM re-execs preserve the current launch's fallback. An explicit `METROLIST_USE_WAYLAND=0` still forces X11 across restarts. In native Wayland mode, sign-in and the other embedded pages use a WebKitGTK 4.1 view that Tao embeds as a GTK widget (`web/WebKitGtkView.kt`), because wry can only attach WebKitGTK to an X11 window. `DesktopBrowser` picks that view or wry, so callers share one API for cookies, JavaScript and navigation filters.

Scale setup runs before AWT window identity, URL-handler registration and Swing dispatcher initialization. In Wayland sessions under Xwayland, scale detection checks the compositor before toolkit environment variables, so a neutral `GDK_SCALE=1` cannot hide KDE's fractional output scale. Without compositor tools, detection uses `QT_SCALE_FACTOR`, the product of `GDK_SCALE` and `GDK_DPI_SCALE`, `XDG_SCALE`, Xft DPI from `xrdb -query`, or `[KScreen] ScaleFactor` in `kdeglobals`. Configuration follows `XDG_CONFIG_HOME`. X11 sessions also use these fallbacks.

KDE's Xwayland clients use one global scale, the largest output scale. When `[KScreen] XwaylandClientsScale=false`, KWin scales legacy windows itself, so Metrolist leaves client density at 100% before applying the user's preset. See [KWin's Xwayland scale selection](https://github.com/KDE/kwin/blob/master/src/workspace.cpp). GNOME uses per-monitor correction in physical layout, and one shared integer Xwayland scale in logical layout: on Mutter 50+, the rounded positive `org.gnome.mutter.wayland` `xwayland-scaling-factor` or `ceil(maxScale)` when automatic (`0`); on older Mutter without that key, `ceil(maxScale)` when both `xwayland-native-scaling` and `scale-monitor-framebuffer` are enabled in `org.gnome.mutter` `experimental-features`, or `1` otherwise. Hyprland and Sway use per-monitor correction and monitor refresh. Native Wayland (Tao), Windows and macOS use the toolkit's density before applying the user's preset.

Visible Xwayland windows check the cached monitor scale every 200 ms during a move or resize and for one second after the last bounds change. Settled windows check every three seconds to catch compositor changes without AWT events. Existing monitor refresh requests and the thirty-second monitor-probe fallback remain active while a window is visible; hidden windows stop both scale checks and monitor probes.

Disable Wayland scale fix bypasses Linux's automatic scale probes and per-window correction in Wayland sessions. It requires a restart because startup also configures the JVM and Skiko scale. It does not disable the user's Display density preset. X11 system-scale changes require a restart; Wayland monitor changes refresh while the app runs.

X11 detection leaves automatic AWT scaling intact so saved window sizes, minimum sizes and fixed-size dialogs keep their native geometry. The user's density preset multiplies the toolkit density.

## Scrolling

Desktop scroll containers use Compose Foundation's built-in wheel animation. Startup leaves `compose.scrolling.smooth.enabled` at its enabled default, including on Windows. The shared carousel modifier lets the container handle wheel input, so lists, rows, grids and scroll pages share Foundation's tick accumulation and precise-input handling. Foundation also settles carousel and pager snapping after wheel input. Android uses its own wheel handler and settling delay.

Foundation recognizes fractional wheel rotation as precise input on Linux and macOS, but on Windows it classifies all AWT wheel events as non-precise so free-spinning and high-resolution wheels animate. Do not override this on Windows: those wheels report fractional rotation, and treating them as precise applies each delta without animation, which makes scrolling jump. See `DesktopScrollable.desktop.kt` in the Foundation sources.

Mouse drags continue scrolling at the release velocity with the container's fling behavior. This also applies to Linux touchscreens that report touches as mouse input. Lists, grids and scroll columns use Compose's default deceleration; carousels and pagers keep their snap behavior. Movement thresholds and direction locking preserve taps and gestures handled by child controls. Precise touchpad input must track the gesture directly.

### Horizontal scrolling

Horizontal Home rows show arrow buttons at each edge that has more content. The buttons fade at the scroll limits and animate scrolling. Artwork and video shelves use Material carousel snapping; Speed Dial and song grids scroll freely. Home chips and moods use the same controls. Android and iOS do not show these buttons.

Compose 1.13.0-rc01's `CarouselState` inherits scroll flags that always return true. The controls read its internal pager's measured limits so arrows follow scrolling, window resizing and content changes. Check this accessor when upgrading Compose.

Desktop category pages such as Moods & genres fit as many columns as the available width allows, with a minimum chip width of 240 dp. Chips in the final row share its full width. Category-only pages use 6 dp gaps in both directions.

Scrolling changes need checks with physical wheel, touchpad and touchscreen input, including Shift+wheel and rows nested in vertical pages, on each desktop platform.

## Hyprland rendering

`desktopApp/src/jvmMain/kotlin/com/metrolist/desktop/window/HyprlandRenderVisibility.kt` tracks each window's workspace visibility. Before hiding a GL layer, it copies the retained frame to Java-owned pixels for compositor transitions. Live rendering resumes when visible or when compositor state is unknown. Pinned windows and windows visible on another monitor keep rendering.

Retained-image changes need a Hyprland session to check native compositor and driver behavior.

## Linux ARM64

Build on ARM64 with ARM64 Temurin 25. Gradle builds the Compose WebView native from pinned Rust sources and packages it at JNA's `linux-aarch64` resource path. Renaming an x64 package cannot produce it.

Ubuntu build prerequisites include `build-essential`, `pkg-config`, `libgtk-3-dev`, `libwebkit2gtk-4.1-dev`, `libxdo-dev` and the Rust toolchain pinned by `scripts/build_linux_webview.sh`.

## Windows ARM64

Build on Windows ARM64 with Microsoft Build of OpenJDK 25 for ARM64, Visual Studio's MSVC ARM64 build tools and the Rust toolchain pinned by `scripts/build_windows_webview.ps1`. CI uses GitHub's `windows-11-arm` runner; cross-building from x64 cannot produce the jpackage launcher or the base CDS archive. Adoptium publishes no Windows ARM64 JDK 25, so the Gradle toolchains select Microsoft's build on that host only, and the daemon JVM criteria accept any JDK 25 vendor.

Bytedeco publishes no `windows-arm64` FFmpeg natives. The [FFmpeg cache workflow](../.github/workflows/build-ffmpeg-cache.yml) builds FFmpeg 8.1.4 and generates its ARM64 JNI libraries from the pinned Bytedeco preset. The desktop FFmpeg action restores or builds that verified artifact in CI. Source builds outside CI use the existing BtbN/JNI build. Gradle also builds the Compose WebView DLL for `win32-aarch64`. The PO token sidecar has no Windows ARM64 binary, so tokens come from the WebView minter only.

`metro-wv2-helper/build_helper.bat` builds x64 only. For ARM64, publish the helper with `--runtime win-arm64` as the Windows workflow does.

## Native packages

Desktop JVM and Native Image CI jobs run the [desktop FFmpeg action](../.github/actions/desktop-ffmpeg/action.yml). It restores a platform-specific JAR from Actions cache, or builds and probes it on a miss, then exports `METROLIST_FFMPEG_JAR`. Gradle uses that file and retains its configuration hash in the packaged JAR name so JavaCPP cannot reuse an older extracted FFmpeg. Linux continues to use host audio libraries. A missing file or a CI desktop task without the variable fails with a clear error.

Local builds and source recipes outside CI use Bytedeco's Maven natives automatically, including the existing Windows ARM64 BtbN/JNI build. To use a locally built minimal JAR, set `METROLIST_FFMPEG_JAR` to its path. No Gradle fallback property or release download is needed. See [FFmpeg cache](build-performance.md#ffmpeg-cache) for rebuilding, source pins and cache scoping.

```sh
./scripts/build_appimage.sh
./gradlew :desktopApp:packageReleaseDmg
```

The AppImage script writes `dist/Metrolist.AppImage` and accepts `GRADLE` to select the Gradle command. The DMG task requires macOS and writes under `desktopApp/build/compose/binaries/main-release/dmg/`. The bundle declares macOS 15.0 as its minimum because Bytedeco's FFmpeg dylibs target macOS 15; older systems could open the app but failed to load FFmpeg at playback. Packages include their own runtime.

The AppImage script and Windows and macOS release workflows pass `-Pmetrolist.debug=false` so release packages use the release title and settings.

On launch, JVM and native AppImages install a per-user `Metrolist.desktop` with the persistent AppImage path and a copied icon. Pinned launchers can reopen it after the temporary mount disappears. An installed system `Metrolist.desktop` takes precedence. Moving the AppImage requires launching it once from its new location to update the entry.

JVM installer packages register Metrolist as a handler for M3U, M3U8, CSV and TSV files so "Open with" can pass a playlist to the importer. Their file associations in `desktopApp/build.gradle.kts` become Windows registry entries, macOS document types and Linux MIME types through jpackage. The AppImage, native AppImage, Arch and Flatpak desktop entries list the matching MIME types, and the native macOS `Info.plist` declares the document types. Windows portable ZIPs do not register playlist file types; open the file from the importer or pass its path to Metrolist. Windows and macOS deliver the file through the open-file event or a command-line argument. A file opened while Settings is already showing switches the window to Backup & Restore and opens the import dialog.

The Arch recipe is in [`aur/`](../aur/). `make aur-install` builds from the local tree. Standalone recipes fetch remote source. `bash aur/test-recipe.sh` checks recipe behavior without building the app.

Windows login uses `metro-wv2-helper`. With the .NET SDK selected by `metro-wv2-helper/global.json`, run `metro-wv2-helper/build_helper.bat`. It copies the self-contained x64 helper into desktop resources. Run `dotnet run --project metro-wv2-helper/tests/LoginCompletion.Tests.csproj` for backend checks.

Desktop Settings > Content > Account includes Switch YouTube channel for signed-in users. If Windows cannot load the channel list, Sign in again opens the helper and retries discovery with fresh cookies before saving a selected channel. Cancelling the helper returns to the picker without replacing the saved session. Account-list logs record HTTP status, exception class and parsed/selectable counts, without response bodies or credentials. The helper deletes its browser cookies after extraction, so stored sessions cannot rotate those cookies.

On Android, iOS, Linux and macOS, an unavailable channel list falls back to browser selection. The page explains how to select a channel from the profile picture menu before choosing Complete sign-in. The parser keeps channels with blank optional IDs distinct and tolerates null optional fields.

Sidecars under `desktopApp/src/desktopMain/resources/{linux,macos,windows}/` are gitignored. `generateSidecarChecksums` records the files present during packaging.

### macOS package verification

x64 packaging uses `-Pmetrolist.desktop.arch=x86_64` for natives and `-Pmetrolist.desktop.javaHome=<x64 JDK>` for jlink, jpackage and the runtime. Cross-architecture macOS builds unpack the target Skiko dylib and checksum into the packaging inputs because Compose selects Skiko natives for the Gradle host. CI verifies the mounted DMG's launcher, JRE and native architectures, and requires a loose Skiko dylib when the launcher sets `skiko.library.path`. Packages are unsigned and unnotarized.

A manual `build-desktop.yml` run verifies Linux and builds both DMGs as artifacts. `macos-x64-use-intel-runner=true` selects Intel instead of Apple Silicon with Rosetta. The repository variable `MACOS_X64_USE_INTEL_RUNNER` also controls that choice.

Linux cannot validate DMG packaging or Rosetta. Before release, inspect Finder background, icon placement and volume/file icons, then test launch, playback and login on a Mac.

### Flatpak

The local manifest is `flatpak/com.metrolist.desktop.yaml`, with app ID `com.metrolist.desktop`. It builds the committed `main` branch with its submodules, so commit changes before building.

```sh
make flatpak-deps
make flatpak-install
make flatpak-run-installed
make flatpak-bundle
```

`make flatpak-run` uses the build directory without installation. Keep the manifest's GNOME runtime version and `FLATPAK_RUNTIME_VERSION` in `Makefile` synchronized. The [distribution reference](distribution.md#flatpak) covers flatpark, which ships the Flatpak users install.

## Runtime and CDS

`desktopApp/build.gradle.kts` defines launcher options. Packaging generates a Java 25 base CDS archive with the target jlinked VM and the launcher's module options, without running the app. [AutoCreateSharedArchive](https://docs.oracle.com/en/java/javase/25/docs/specs/man/java.html#creating-dynamic-cds-archive-file-with--xxautocreatesharedarchive) saves an optional `appcds-<bundle-id>.jsa` dynamic archive on normal exit and reuses it on later launches.

The packaging JDK must be Java 25.0.5.1 or a newer Java 25 update, including when supplied through `metrolist.desktop.javaHome`. This fixes [CVE-2026-114938](https://adoptium.net/news/2026/11/temurin-november-2026-cspu-java4shell/) in the bundled runtime. The existing C1 launcher setting also blocks the affected C2 intrinsic, but does not replace the runtime update.

Windows JVM packages include `jdk.accessibility` so Windows can load Java Access Bridge when assistive technology is enabled and `jdk.crypto.mscapi` for the [Windows root store](#startup), and Linux JVM packages include `jdk.security.auth` for D-Bus portal authentication. Native-image builds use the full GraalVM JDK and the existing AWT AccessBridge metadata rather than a jlink module list.

| OS | CDS cache |
| --- | --- |
| Linux | `$XDG_CACHE_HOME/metrolist`, default `~/.cache/metrolist` |
| macOS | `~/Library/Caches/com.metrolist.desktop` |
| Windows | `%LOCALAPPDATA%/Metrolist/cache` |

Archives stay outside read-only app mounts and installation directories. On Windows, both portable ZIP and installer launchers use `%LOCALAPPDATA%`, which [JDK 25's launcher expands](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jpackage/share/native/applauncher/CfgFile.cpp). Close the app before removing a corrupt archive. An unwritable cache can cause a nonzero exit when HotSpot saves it at shutdown. Use `-Xlog:cds=info` to check archive mapping.

AppImage packaging uses `createReleaseRuntimeImage`. A second jpackage runtime link would omit the base CDS archive and `jdk.localedata`, so the launcher finalizer compares the packaged module image and archive with the configured runtime before compression.

[JavaCPP caches extracted libraries](https://github.com/bytedeco/javacpp/blob/1.5.14/src/main/java/org/bytedeco/javacpp/Loader.java) under `~/.javacpp/cache`, with JAR/resource subdirectories and size/timestamp checks, so native libraries are not extracted on every launch.

Downloads use the playback loader before installing FFmpeg callbacks, so native-cache loading failures follow the failed-download path while retaining their cause. Successful loading is reused without repeating native network initialization. A failed native class initializer stays unusable until the app restarts.

### Startup

`Main.kt` runs crash-report handoff, JVM crash-file configuration, allocator setup, CDS cache creation, platform/display checks and the single-instance lock before the window. Pending backup restore and settings/credential migration finish before database access or logging. Saved locale, geometry, window frame and Wayland scale also apply before creating the window. Secure-store reads stay in this settings step; they must not race restore or credential migration.

Windows startup enables the [JDK system proxy selector](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/net/doc-files/net-properties.html) before creating network clients. This lets shared HTTP clients use the Windows proxy configuration, including a local proxy configured by Clash/Mihomo. Explicit JVM proxy properties take precedence, and an explicit `java.net.useSystemProxies` value is preserved. When the proxy answers an HTTPS `CONNECT` with a `Negotiate` or `NTLM` challenge, `WindowsProxyAuthenticator` on `sharedOkHttpClient` answers it through SSPI as the logged-on Windows user. Clients built from `sharedOkHttpClient` or `sharedHttpEngine` inherit it. The app never asks for or stores a proxy password. Test Home, search, sign-in and playback on Windows with the reporter's proxy mode and port before treating a TLS connection reset as resolved.

On Windows, HTTPS clients also trust the current user's Windows root store (`Windows-ROOT` from SunMSCAPI), as Edge and Firefox do. Networks that inspect HTTPS deploy their own root certificate there, and the JDK trust store alone then fails with `PKIX path building failed`. `WindowsTrustStore` accepts a chain that either the JDK roots or the Windows roots validate, and reports the JDK failure otherwise. The shared OkHttp client, the Listen Together CIO client and the default `SSLContext`, installed after logging starts, use it. An explicit `javax.net.ssl.trustStore` or `javax.net.ssl.trustStoreType` keeps the JDK behavior without the Windows roots. If the store cannot be read, a `TrustStore` warning is logged and the JDK roots stay in use. The Windows native image includes SunMSCAPI, so the same trust applies there.

The CDS directory is created before crash recovery or a JVM relaunch can exit. Otherwise HotSpot fails with `Unable to create shared archive file` followed by an unrecoverable archive-loading error. The Linux wrapper resolves the HotSpot error-file path from an absolute `XDG_STATE_HOME` before starting the VM, which avoids a crash-path relaunch for custom profiles. Other launcher overrides keep the relaunch guard. Windows uses `$USERPROFILE/.local/state/metrolist/logs` by default and guards custom profiles.

Initial Linux scale detection has a shared 2 s command-probe budget before AWT, including `xrdb`, `gsettings` and compositor queries through `gdbus`. These results configure JVM/Skiko scaling; deferring them would initialize AWT at the wrong scale. The Swing application scope stays lazy until after this step. Monitor refresh runs on a background watcher. Both the loading frame and full window use `DesktopDensityProvider`, so the user's density preset also applies to the first frame. Linux URL-handler registration waits for the full app frame.

The loading window draws the Home shimmer under the saved theme and locale-aware system font. `DesktopStartup` initializes SQLite, Koin, Room and its downgrade check on IO concurrently while the loading window opens, then binds song metadata and loads scrobble accounts, content region, cache, download, playback and Home state in parallel on IO. The song cache loads and validates its index before playback starts. Cache size reconciliation, automatic backup scheduling and orphan cleanup wait for the full app frame, then run under the same download mutex and index lock as cache writes. Download and Listen Together HTTP clients initialize on first use. The normal app frame appears without waiting for Home's network response.

The Linux loading shell and full app share the custom caption controls. Minimize, maximize/restore and close stay available during initialization when system decorations are disabled. The shell frame must not access `PlayerState`. Fullscreen hides the custom controls.

After that frame, consent-controlled Sentry on stable releases, enabled Discord integration, native media controls, tray and miniplayer start. Nightlies never initialize Sentry and preserve the saved consent. Windows registry registration runs after the shell and must finish before SMTC attaches. The process AppUserModelID applies before any UI, as [Microsoft requires](https://learn.microsoft.com/en-us/windows/win32/api/shobjidl_core/nf-shobjidl_core-setcurrentprocessexplicitappusermodelid). Taskbar icons fill their cache on IO; taskbar registration uses its COM worker and delayed retry. The Rust WebView/WebView2 paths load on demand for login, token minting or Last.fm browsing, as [Microsoft advises for WebView2](https://learn.microsoft.com/en-us/microsoft-edge/webview2/concepts/performance). FFmpeg loads when playback or a download needs decoding. Downloaded fonts load on IO; the first frame uses the locale-matched system font.

`METROLIST_STARTUP_TRACE=1` with detailed logging enabled writes process ID and JVM uptime for `main`, `settings`, `shell-frame`, `runtime`, `database`, `backend` and `app-frame` to stdout/app.log. Frame markers mean Compose draw completion, not display presentation. Leave this variable unset for normal launches.

## Portable mode

At startup, `PortableMode` looks for `portable.txt` next to the launcher: the AppImage file, `Metrolist.app` bundle or executable. When it exists, `XdgUtils` maps the data, cache, state and config homes to `data`, `cache`, `state` and `config` under a `.metrolist` directory beside that file. The animated artwork cache and the JavaCPP cache follow the same root on every OS. WebView profiles stay in the user profile because the login WebView keeps Google cookies there. The directory must be writable. Download, custom download directory, song cache and custom cover paths saved under another location or copy of `.metrolist`, such as another drive letter, are remapped to the current one when read. The Discord callback desktop entry, URI handler registration, Windows app identity, the JVM CDS cache and OS credential protection stay with the system and user account. Portable copies keep their secrets file in the user's `$XDG_STATE_HOME/metrolist`, defaulting to `~/.local/state/metrolist`, as `secrets-portable-<digest>.properties`, where the digest is the SHA-256 of the `.metrolist` path. The Linux journal and the fallback stores used while a keyring is unavailable hold plaintext, and portable media may not enforce owner-only access. On Linux the keyring entry uses the same digest. Moving the directory requires signing in again. On every OS, credentials do not carry over to another computer or user account.

## Credentials and settings files

`shared/src/desktopMain/kotlin/com/metrolist/shared/settings/PlatformSettings.desktop.kt` owns settings persistence. Public preferences use `$XDG_CONFIG_HOME/metrolist/settings.properties`, defaulting to `~/.config/metrolist/settings.properties`. A complete pending snapshot takes precedence after failed replacement. See [corrupt-file recovery](crash-recovery.md#settings-recovery).

Windows protects credentials with DPAPI. macOS uses AES-GCM with a Keychain key. An unavailable Keychain is retried; never replace an existing encrypted file with plaintext. Authentication failure preserves a unique encrypted backup. Only the original key can decrypt it.

Linux uses the credential backend selected by libsecret. Inside Flatpak, the Secret portal can select an encrypted app keyring file. Reads, writes and verification use that backend without querying the host Secret Service. When libsecret selects Secret Service, duplicate selection and collection locking checks still apply. Missing tools, locked collections, timeouts and failed reads leave recovery pending. They do not imply sign-out. The account menu explains that a running, unlocked keyring and the package providing `secret-tool` are needed instead of showing an indefinite loading indicator. Recovery retries automatically without restart. macOS shows an unlock message while its Keychain is unavailable.

Linux records pending mutations in owner-only `secrets.properties` before acknowledging them. The journal keeps values and deletion markers through restart. Keyring I/O stays outside the settings lock. Remove the journal only after writing and reading back matching values. Truncated writes and unreadable duplicates must leave it intact. Store the keyring payload as one prefixed Base64 line, because some Secret Service providers keep only the first line of a secret. Unprefixed multi-line items from older builds are still read.

When Linux recovery and synchronization finish, the recovery worker waits for the next journaled credential change. Failed attempts retain exponential retry delays up to 30 seconds. macOS stops its recovery worker after Keychain recovery succeeds.

Automatic backups wait for credential recovery state changes instead of polling while recovery is pending.

Select the newest readable matching keyring item. Unlock a locked match if it could outrank that item. A clear marker prevents an old duplicate from restoring cleared data. Do not overwrite unread entries or log credential values.

### Isolated Linux credential verification

`scripts/verify_linux_credentials.py` runs production settings code in isolated JVMs against a throwaway Secret Service and portal. It uses fake credentials and temporary profile directories. Requirements are `dbus-run-session`, `dbus-send`, `dbus-monitor`, `stdbuf`, `secret-tool`, `gnome-keyring-daemon`, Python with PyGObject and the project JDK.

Create `/tmp/credential-probe.init.gradle` to export the test runtime classpath:

```groovy
gradle.projectsEvaluated {
    def shared = gradle.rootProject.project(':shared')
    shared.tasks.register('writeCredentialProbeClasspath') {
        dependsOn(shared.tasks.named('desktopTestClasses'))
        doLast {
            new File('/tmp/credential-probe.classpath').text = shared.tasks.named('desktopTest').get().classpath.asPath
        }
    }
}
```

Set `GRADLE` to the Gradle command, such as `./gradlew`, then run:

```sh
"$GRADLE" --no-configuration-cache -I /tmp/credential-probe.init.gradle :shared:writeCredentialProbeClasspath
python3 scripts/verify_linux_credentials.py --classpath-file /tmp/credential-probe.classpath --java "$JAVA_HOME/bin/java"
```

A successful run prints `PASS isolated Secret Service` and `PASS isolated Secret portal`. The Secret Service probe monitors `Session.Close` calls for session cleanup and checks credential recovery in a JVM kept alive across a daemon restart. The portal probe uses libsecret's shared Snap/Flatpak backend selection with a synthetic portal and no host keyring. It checks persistence through the file backend, updates, removal, clear, interrupted saves, stalled portal discovery and JVM restarts. Packaged Flatpak and Native Image remain unverified. KDE Wallet, macOS Keychain and Windows DPAPI need checks on their platforms.

## Render backend

The hidden desktop Devtools page has a Render backend setting and a Restart app action. Auto keeps the platform defaults, including OpenGL on Linux and Metal on macOS. Launchers and Gradle run tasks leave `SKIKO_RENDER_API` unset unless the user supplies it, so their defaults do not block the preference. Direct3D appears only on Windows, Metal only on macOS, and OpenGL is hidden on Windows ARM64. Software is available on each desktop platform. Skiko maps `SOFTWARE` to `SOFTWARE_COMPAT` on macOS and `SOFTWARE_FAST` elsewhere. In Linux playback measurements, COMPAT costs about three times the CPU per frame because it copies each frame through Java2D.

The preference takes effect on restart, before AWT and Skiko initialize. An explicit `SKIKO_RENDER_API` or `-Dskiko.renderApi` takes priority. Skiko uses its own fallback when a selected renderer cannot initialize. With logging enabled, the first painted window logs the requested and actual APIs as `Skiko render API: requested=... actual=...`. Include that line when reporting backend comparisons.

Skiko's GPU resource-cache budget defaults to 64 MiB per context (`skiko.gpu.resourceCacheLimit=64m`). JVM launchers set it through `desktopMemoryJvmArgs`; both Native Image entry points set the default before calling application or probe code, before `SkikoProperties` reads system properties. Native executables preserve an explicit runtime `-Dskiko.gpu.resourceCacheLimit=...` override. This is a cache budget, not a limit on total GPU memory or resources still in use.

On native Wayland, Nucleus reads `skiko.gpu.resourceCacheLimit` for context creation and restores the same budget after purges, so Metrolist's existing 64 MiB setting also applies there. Without a valid setting, Nucleus uses its 256 MiB default. Registering a borrowed-context consumer disables idle purging while that consumer owns GPU resources.

## Logs and profiling

Sanitized warnings and errors go to `$XDG_STATE_HOME/metrolist/logs/app.log`, defaulting to `~/.local/state/metrolist/logs/app.log`. On Windows the default is `%USERPROFILE%\.local\state\metrolist\logs\app.log`. Detailed logging adds lower severities. Rotation keeps five 10 MiB archives.

With detailed logging enabled before launch, Skiko logs its selected renderer and GPU when it initializes a rendering context. An explicit `skiko.hardwareInfo.enabled` property overrides this behavior. After the first visible frame, `Runtime` records the JVM vendor, build, architecture, VM mode, selected JIT/CDS arguments and requested Skiko backend. HotSpot's `emulated-client` mode describes its C1 configuration, not CPU emulation. Requested options do not prove which backend or CDS archives are active. Use Skiko's `Renderer info` for the active backend and `-Xlog:cds=info` for archive mapping. These diagnostics leave rendering and JVM defaults unchanged.

The logger flushes buffered writes about 250 ms after an entry arrives and waits without a timer when the buffer is empty. Failed writes retain their buffered entries for retry. Export or normal shutdown also flushes them; native termination can lose pending records. Playback exports use a separate in-memory buffer. Capture browse failures from `app.log` and its archives after retrying the page.

Packaged JVMs write fatal HotSpot reports as `hs_err_pid<PID>.log` in the log directory. A termination outside HotSpot's fatal handler may produce no file.

Desktop playback installs FFmpeg's native log callback. Warnings and errors go to both `app.log` and the playback event log; the file logger flushes these records immediately. FFmpeg runs inside the JVM, so it has no separate process exit code or stderr pipe. Unexpected demuxer errors and video decoder errors include the native return code. Desktop tempo and pitch processing uses float samples and combines both settings into one `atempo` ratio; it skips WSOLA when the ratio is one, as in varispeed. FFmpeg decodes video into Skia bitmap storage. Video teardown joins decoder threads and uses draw locking; keep both, along with padded scaler rows.

Each video decoder reuses three bitmap holders for drawing, the published frame and the next decode. Hardware downloads, seeking, resizing and BGRA fallback conversion share the same serial producer. Drawing copies the mutable planes under the holder lock, and recorded draws retain those images after holder reuse. Animated covers apply their first nonzero viewport size before playback preparation; later size changes wait 320 ms to avoid repeated reallocations during resizing.

Animated covers keep one decoder at a time per artwork slot. Track changes wait for the previous load, decoder and draw to finish before creating the next cover player. Failed loads or ended playback clear the animated frame so static artwork remains visible. Cover cancellation aborts pending downloads and waits for native cleanup off the UI thread.

Desktop downloads animated artwork before FFmpeg opens the local file. It combines consecutive ranges from the start of one file into a single request. For separate segments it downloads up to six at once and writes them in playlist order. Loops use the artwork cache or a temporary file that the player deletes on close. If preparation fails, the player retries the original URL unless the load was cancelled.

Player artwork keeps its video drawing node mounted when switching between static and animated covers. With animated covers enabled, shared-element bounds and player fades still animate, but artwork draws in its owning tree rather than the shared transition overlay. Static artwork keeps the overlay when animated covers are disabled. Video paints and shader builders belong to each draw, so composition disposal cannot close them before a queued draw runs. The renderer copies mutable decoder bitmaps into Skia images under the frame lock; recorded draws retain those images after decoder reuse or teardown. Backend tests cover deferred shader replay and disposal ordering, not Windows GPU rendering. Retest rapid expansion, collapse and track changes with Canvas and music video enabled on Windows. Native packages write fatal diagnostics to `native_err_pid*.log` in the same log directory; see [Native Image diagnostics](desktop-native-image.md#test-and-inspect).

Spotify returns no Canvas to anonymous sessions. Canvas lookups find the track with an anonymous Spotify search, then ask Spotify for the Canvas when the playlist import sign-in saved a session. Otherwise, or when Spotify returns none, they read the Canvas URL from the public Spicy Lyrics canvas store and then canvas.auramusic.site. Both are third-party services that see the Spotify track ID. The video itself streams from Spotify's CDN.

`session-running.txt` records an active desktop session. Normal app shutdown removes it. On the next start, a remaining marker or an unreported `hs_err_pid` file produces a diagnostic in both logs. On stable releases, when crash reporting is enabled and an unreported crash file exists, the Sentry client sends a previous-exit event with `previous-desktop-exit.txt` attached. The attachment contains the session description and a bounded, redacted summary of each crash header and native stack. It omits VM arguments, environment variables and memory dumps. The original crash files stay on disk; `.reported` files prevent repeated uploads. An unfinished shutdown alone also covers forced termination and power loss, so it does not prove a native crash. Sentry events include `desktop.os`, `desktop.os_version` and `desktop.arch` tags.

`scripts/metromem --help` lists profiling modes. Keep heap dumps and traces private; they can contain account data.

### Crash reports

After a crash, restart the app once so the previous-exit diagnostic is written. Then collect `app.log`, its recent archives, any `hs_err_pid<PID>.log`, and `session-running.txt` if present. On Windows these are in `%USERPROFILE%\.local\state\metrolist\logs`, or `%XDG_STATE_HOME%\metrolist\logs` when `XDG_STATE_HOME` is set. After a video-load failure, export the playback event log. Include the build ID, exact failure time, track link, OS version, GPU and driver version. On Windows, also include the Event Viewer Application Error entry.

### Account sync failures

Android, desktop and iOS show YouTube Music sync failures through a snackbar. Library, playlist, account, liked-song and history reads offer Retry. Confirmed account rejection and explicit logged-out responses use the expired-session prompt. A browse-only HTTP 403 must pass account revalidation before it can expire a session.

Partial library scans keep cached items, skip removal reconciliation and leave the successful-refresh timestamp unchanged. They show an error even when some items remain visible. The desktop playlist picker keeps its previous remote list after a failed refresh. Playlist membership repair also reports failures. Optional playlist-count lookups do not determine sync success.

Desktop player titles resolve missing or invalid album links through the shared resolver. Album pages keep the first track page and offer Retry if a continuation fails. Successful loads prepare the complete track list before enabling playback.

For an empty library, capture startup, one library refresh and one title click in `app.log`. `DesktopAuth` records credential availability, the account index and whether a channel identity exists. `Account browse` records the endpoint, HTTP status, continuation stage and auth availability. `LibrarySync` records completeness and item counts. `Song album` and `Album browse` record the supplied/resolved IDs and the failing parse or track stage. These records omit cookies, visitor data, account names, emails and response bodies. Collect the log after normal shutdown or export so buffered records reach disk.

A useful report also includes the app version, the song's YouTube Music URL, the album URL, the selected channel, whether the official YouTube Music library contains those items, and whether signing in again changes the result. Android can contain local library entries that the remote account does not contain.

## Updates and restore

Desktop checks the public Metrolist release list and keeps cached notes after failures. Registered Windows installations can download and verify stable installers. Portable installations, other systems and prereleases open the release page.

Song listening-time totals receive a versioned, atomic repair on the first database open on each platform. Later opens read the completion marker without scanning event history. Backup staging and legacy conversion clear the marker so restored totals are checked again; imports of measured history repair totals within the import transaction. Failed repairs leave the marker incomplete and retry on the next open.

Restore accepts `.zip` and `.backup` with the same validation. Preserve original databases, sidecars and settings until installation succeeds or rollback completes. Failed restart-helper launch disarms restore and reports the error. Use disposable profiles for recovery checks.

Packaged macOS restarts use LaunchServices through `/usr/bin/open -n -a` so the new process retains its app and Dock identity. Application arguments follow `--args`; profile and JVM environment values are passed as `--env NAME=VALUE`, after removing `_JPACKAGE_LAUNCHER`. On macOS, verify a restart after restore with a custom profile directory and check that crash-log configuration survives.
