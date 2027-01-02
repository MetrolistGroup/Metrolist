# Desktop

Desktop Kotlin is in `desktopApp/src/jvmMain/kotlin/`; resources belong in `desktopApp/src/desktopMain/resources/`. Packaging, runtime, logs and platform requirements are below. Native Image builds are in [desktop-native-image.md](desktop-native-image.md).

## Output device

"Audio output device" under Player and audio stores a device ID and the name to show while that device is disconnected. Backups leave both out, because they belong to one computer. An empty ID follows the system default. `audioOutputDevices()` lists the devices and updates while the settings are open. Playback, Mix previews and Wrapped use the chosen device.

On Linux the ID is the PipeWire node name, read from PipeWire's registry and passed as `target.object`. The session manager plays on the default sink while that node is missing and moves the stream back when it returns. The Java Sound fallback plays through an ALSA plugin, which reads its target from `PIPEWIRE_NODE` or `PULSE_SINK`, so Metrolist sets both only while it opens the line. Systems without PipeWire offer only the system default.

On Windows and macOS the ID is the Java Sound mixer name, because Java Sound exposes no other identifier. Devices with the same name get a number in listing order, so two identical devices can swap after a reconnect. Java Sound does not report device changes. While a device is chosen, `MusicPlayer` checks the list every two seconds and reopens the output when the device disappears or returns. It does the same for the Linux Java Sound fallback, using PipeWire's registry instead of a timer. Java Sound refreshes its Windows list at most every three seconds, so playback can pause for about five seconds when the chosen device is unplugged.

## Linux audio setup

Desktop uses bundled FFmpeg to decode audio. On Linux, both JVM and native builds send PCM16 directly to the host's `libpipewire-0.3.so.0` through JNA, requiring PipeWire 1.2.7 or newer. Each player owns a PipeWire stream and thread loop, including both players during crossfade. The renderer writes to a bounded 150 ms PCM ring, and a feeder queues up to 150 ms of native PCM. PipeWire consumes those buffers on its native data loop without entering Java. State and drain callbacks run on the separate thread loop. A newly started stream outputs two graph cycles of silence before its first buffer plays, so a paused player that will take over output starts its empty stream early. This applies to a stream-renewal replacement while it waits to take over, and to the preloaded next track while the current one plays. Pausing stops both early streams. Windows and macOS continue to use Java Sound.

PipeWire uses the system's default sink unless the user chose a device (see [Output device](#output-device)) or `PIPEWIRE_NODE` names a target node or object serial. The desktop player's `setPreferredDevice` accepts the same identifiers and switches output while retaining unplayed audio. The selected device reaches preloads and replacement players. PipeWire session managers can also move an existing stream between sinks.

Linux FFmpeg JARs exclude ALSA, PulseAudio, JACK and PipeWire libraries. JVM distributions, AppImages and native-image builds use the host's audio libraries, configuration and plugins. No Linux target keeps a bundled ALSA fallback. `verifyLinuxAudioLibraries` checks JVM package directories and JARs after packaging, including when other packaging checks are disabled. Native builds check their input classpath before compilation and their output directory before packaging. To check a directory, JAR or tarball directly, run `python3 scripts/desktop-native-image/verify_linux_audio.py <path>`.

When the PipeWire library is too old or the library or daemon is unavailable, Metrolist uses Java Sound for the rest of the session and shows one non-blocking notice. Pure PulseAudio and bare ALSA systems keep this legacy output. A disconnected or stalled PipeWire stream also switches to Java Sound and replays retained unplayed PCM. A failed replacement or drain reports an audio-output error. Restart Metrolist to retry PipeWire.

The legacy path tries named `default`, `pipewire` and `pulse` ALSA mixers. Java Sound's default line is used only when none of those system routes is listed. An explicit `javax.sound.sampled.SourceDataLine` property controls only this legacy path. PulseAudio fallback requires the distribution's ALSA integration; PipeWire's native path does not require `pipewire-alsa`.

Java Sound lines are looked up through its mixer providers, not `AudioSystem`, on every platform. `AudioSystem` asks the volume-control mixers first, and in a native image those throw a `NullPointerException` when an audio device's name contains an emoji. Use the same lookup for any new Java Sound code.

Flatpak grants access to `xdg-run/pipewire-0` for native output and retains `--socket=pulseaudio` for fallback. The host or sandbox runtime must supply libpipewire and its SPA plugins; packages do not bundle them. Check the socket and actual output inside the sandbox, including after device changes.

For microcuts, export the playback event log immediately. Output-underrun records describe the buffer and time between writes; they do not identify the cause by themselves.

## Windows audio scheduling

DirectSound loops a two-second ring. Java Sound silences the part that has played from its own thread every 400 ms, and the renderer keeps 300 ms of audio queued ahead. When busier or higher-priority programs keep all of these threads from running, the ring repeats its last two seconds. Metrolist loses the foreground scheduling boost when it is minimized or in the tray, so this shows up there first.

`WindowsAudioScheduling` registers the decoder, the renderer and Java Sound's event thread with the [Multimedia Class Scheduler Service](https://learn.microsoft.com/en-us/windows/win32/procthread/multimedia-class-scheduler-service) as `Audio` tasks, which run above ordinary threads whatever the priority class of the process. If that service is unavailable, the threads get above-normal priority instead. `Thread.setPriority` is not enough, because Native Image ignores it. While playback is wanted, the process also opts out of [power throttling](https://learn.microsoft.com/en-us/windows/win32/procthread/quality-of-service). Pausing returns that decision to Windows. A failed call logs `Windows audio scheduling call failed.` in `app.log`.

## Linux login

Embedded login requires WebKitGTK. Linux credentials require libsecret, `secret-tool`, `dbus-send` and a running Secret Service. Install these runtime dependencies through your distribution.

Linux launchers default `WEBKIT_DISABLE_DMABUF_RENDERER` and `WEBKIT_DISABLE_COMPOSITING_MODE` to `1` to avoid black-window and GBM failures. Ordinary launchers preserve exported overrides; Flatpak forces both values.

## PO tokens

Desktop mints PO tokens in a hidden page-bound WebView. In tests in December 2026, YouTube's media servers accepted tokens from WebKitGTK and refused every token from the `bgutil` helper process that earlier versions downloaded, so that helper is gone. Each launch deletes the copy it left in the cache directory.

The provider advertises webpage attestation when the WebView libraries are installed, and loads them only when a token is requested. At launch the app mints a token ahead of time only when audio would start with the web clients, see [PO tokens](innertube.md#po-tokens). The hidden WebView is created on first use and reused until shutdown. Idle release navigates it to `about:blank` after fifteen seconds; the next request loads a fresh attestation document. This bounds native views and contexts because Wry 0.54.2 can retain them after disposal. One idle WebKit process can remain resident after fallback. Login and Last.fm views keep their own lifecycles. The runtime loads pages and runs scripts through the native view, not through Compose state, because a window hidden to the tray renders no frames and never recomposes. A request that times out fails on its own and does not disable the WebView.

On Windows, the event dispatch thread creates both the hidden WebView2 parent window and its browser. The parent has no owner. Attaching the browser to the main AWT frame can deadlock the toolkit and event dispatch threads when an input method such as Weasel positions its candidate window.

After three page-bound minter failures in a row on one network, the provider stops advertising webpage attestation until the next network change, and playback uses clients that need no token.

On Windows, native WebView creation failures disable embedded browsers until restart. A login or browser view then shows an error dialog that points to the WebView2 Runtime; the raw error goes to the log. Failures in the hidden PO-token and Last.fm WebViews only log. Pending PO-token requests fail without waiting for the browser timeout, and playback can continue without a PO token. WebView2 error `0x80070002` means the runtime could not be found. Install or repair the [Microsoft Edge WebView2 Runtime](https://developer.microsoft.com/en-us/microsoft-edge/webview2/). The PO-token browser profile uses `%LOCALAPPDATA%/Metrolist/WebView2`, outside the portable ZIP or installation directory. Backup restore imports settings before startup; it does not create a WebView or validate login. Windows YouTube login runs in `metro-wv2-helper`, not the hidden PO-token WebView. When the helper cannot create a WebView2 environment, it exits with code 3 and the login dialog says WebView2 is missing or blocked and offers Token login. Runtime repair is not possible when a group policy blocks WebView2.

## Discord login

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

## Keyboard shortcuts

Buttons in `DesktopPlayerConnectedButtonGroup` show their name and shortcut after one second of hover or immediately on keyboard focus. A press or pointer exit hides the tooltip. Escape dismisses it while the button has focus. Volume opens its slider instead. During video playback, keyboard focus keeps the fullscreen controls visible until focus moves away or the user clicks.

The Video viewer button omits `V` outside fullscreen while the viewer is opening or video is active. In fullscreen it omits `V` until video is active. The video overlay omits `F` when leaving fullscreen because the button also closes the expanded player.

UI zoom uses the Display density presets (55% to 200%, defaulting to 100%). Press `Cmd`+`=`/`+` (or numpad `+`), `Cmd`+`-` (or numpad `-`), and `Cmd`+`0` (or numpad `0`) on macOS, or the `Ctrl` equivalents on Windows and Linux. macOS also exposes Actual size, Zoom in, and Zoom out in the View menu. Changes apply immediately and persist in Display density; `Window > Zoom` remains the window maximize/restore toggle on macOS.

On non-QWERTY layouts, mapped symbol shortcuts (backquote, minus, equals, numpad plus, comma and slash) match the physical key position while the app window is active; letter shortcuts match the character the layout produces. Windows captures scan codes with a low-level keyboard hook. macOS listens for key events through a listen-only event tap and requires Input Monitoring permission in System Settings > Privacy & Security. Linux captures physical keys only with the X11 toolkit, including XWayland, and requires the Xtst runtime library. Native Wayland has no physical-key capture. When capture is denied or unavailable, those symbol shortcuts fall back to AWT's key code and character; non-QWERTY layouts may then behave according to the produced character. A captured key without a mapped physical position does not match a physical-position shortcut.

Escape and the mouse Back button go back one level: the topmost popup, dialog, panel or page closes first, and holding Escape closes only one. A text field, search overlay or input method that uses the key keeps it. Compose's AWT window turns an unused Escape into a back event. Nucleus's Tao window does not, so `TaoBackInput` in `window/DesktopWindow.kt` does it on native Wayland for every window and dialog window. Remove it when Nucleus sends back events itself, or one press would go back twice. On native Wayland the mouse Back and Forward buttons do not reach the app while the pointer is over an in-window dialog or popup, because `DesktopShortcutLayer` sits below those layers.

## Wayland and display scale

Linux selects native Wayland whenever `WAYLAND_DISPLAY` or `$XDG_RUNTIME_DIR/wayland-0` exists, even when `DISPLAY` is also set. JVM and native builds then use Nucleus's Tao backend (`nucleus.window-runtime`) through GTK 3 and EGL, with no AWT or X11 connection. If Wayland startup throws and an X11 display is available, Metrolist retries once in a fresh XWayland process. Native crashes are retried only by the packaged Linux launchers, and only after the app has recorded a Wayland selection; `./gradlew :desktopApp:run` has no launcher supervisor. Normal exits, intentional termination and SIGKILL skip the retry. Without an X11 display, as in flatpark's Flatpak in Wayland sessions, a failure while the first window opens restarts the app once on native Wayland with `METROLIST_WAYLAND_SOFTWARE=1`. That selects Mesa's llvmpipe renderer and drops the `MESA_*` driver and version overrides that would outrank it. Set the variable yourself to skip the failing first attempt. If software rendering fails too, a GTK message appears, which needs no EGL. Java exceptions restart the same process through `execve`. For driver crashes, the launchers fork a helper that reads `METROLIST_WAYLAND_STATUS_PIPE` and does the restart, or starts the app with `--wayland-failed`, when the pipe closes before the window has drawn two frames. The app keeps the launcher's process ID, because Flatpak grants its tray name by PID. If GTK cannot connect to the compositor, the message only reaches stderr. `METROLIST_USE_WAYLAND=0` forces X11, and the JVM overrides `-Dmetrolist.useWayland=false` and `-Dmetrolist.useWakefield=false` keep the X11 path. On native Wayland, embedded pages use the WebKitGTK 4.1 view in `web/WebKitGtkView.kt`, because wry attaches WebKitGTK only to X11 windows. `DesktopBrowser` picks that view or wry behind one API.

Linux JVM and native launchers preserve `XCURSOR_THEME` and `XCURSOR_SIZE`. They prefer a positive `Xcursor.size` X resource before querying the desktop's cursor size. In KDE sessions they read Plasma's `kcminputrc` through `kreadconfig6` or `kreadconfig5`, without applying GNOME cursor defaults. Missing or automatic cursor sizes stay unset for the toolkit to resolve.

Scale setup runs before AWT window identity, URL-handler registration and Swing dispatcher initialization. In Wayland sessions under Xwayland, scale detection checks the compositor before toolkit environment variables, so a neutral `GDK_SCALE=1` cannot hide KDE's fractional output scale. Without compositor tools, detection uses `QT_SCALE_FACTOR`, the product of `GDK_SCALE` and `GDK_DPI_SCALE`, `XDG_SCALE`, Xft DPI from `xrdb -query`, or `[KScreen] ScaleFactor` in `kdeglobals`. Configuration follows `XDG_CONFIG_HOME`. X11 sessions also use these fallbacks.

Under Xwayland, KDE uses one global client scale, the largest output scale, unless `[KScreen] XwaylandClientsScale=false` makes KWin scale legacy windows itself; Metrolist then leaves client density at 100%. GNOME uses per-monitor correction in physical layout and one integer Xwayland scale in logical layout, read from Mutter's `xwayland-scaling-factor` or derived from its experimental features. Hyprland and Sway use per-monitor correction. Native Wayland, Windows and macOS use the toolkit density. The user's Display density preset multiplies the result everywhere.

Disable Wayland scale fix bypasses Linux's automatic scale probes and per-window correction in Wayland sessions. It requires a restart because startup also configures the JVM and Skiko scale. It does not disable the user's Display density preset. X11 system-scale changes require a restart; Wayland monitor changes refresh while the app runs.

Tao has no blank pointer icon, so on native Wayland `Modifier.hidePointerCursor` blanks the cursor through GDK. Tao replaces it when the hovered Compose icon changes, which is how the pointer comes back. Its JNA type and `AwtCursor.getCursor`, which Tao reads by reflection, are registered in the Linux reachability metadata. Drop the GDK call once Nucleus exposes a hidden icon.

X11 detection leaves automatic AWT scaling intact so saved window sizes, minimum sizes and fixed-size dialogs keep their native geometry. The user's density preset multiplies the toolkit density.

## Implementation notes

Mouse-wheel notches scroll through `smoothWheelScroll` on Linux, macOS and Windows. `verticalScrollWithDrag`, `DragScrollableColumn`, `DragScrollableGrid` and `carouselScroll` apply it. Containers that must not scroll by mouse drag, such as selectable crash reports, use the modifier directly. `DesktopWindow` provides `LocalScrollConfig` and `LocalSmoothWheelStep` from one `DesktopWheelScrollConfig`. Vertical containers with `reverseScrolling = true`, carousels, pagers, page scrolling and touchpads keep Foundation's handling. Android and iOS provide no `LocalSmoothWheelStep`, so the modifier does nothing there.

A critically damped spring with a rate of 26 per second follows the distance the wheel asked for. One notch covers 90% of its distance in 150 ms, and the first frame already moves. Notches in the same direction extend the target and keep the current speed, so a quick flick slows down over about 300 ms after the last notch without passing the requested distance. An opposite notch drops the rest of the old direction and starts from rest. A drag, or grabbing the scrollbar, cancels the animation. When the motion scale is zero or `rememberReducedMotion` is true, each notch applies in one frame.

Foundation's distances stay on Linux and macOS. Its Windows config scrolls one twentieth of the container height per wheel line, so a maximized window moves hundreds of pixels per notch. `DesktopWheelScrollConfig` replaces only that distance with Chromium's line height (100 dp per three lines), multiplied by the system's lines-per-notch setting.

`TouchpadDetector` decides whether a wheel event is a notch. Touchpad deltas are already small and may include the system's momentum, so they apply at once. The evidence differs by platform:

- Native Wayland asks GTK for the device through `GtkScrollSource`. GDK rotation is the compositor's distance divided by ten, and many compositors send 15 per notch, so Foundation's check for a whole number would call a wheel a touchpad.
- macOS compares AWT's integer rotation with the precise one. `CPlatformResponder` rounds every mouse delta on its own and never to zero, but accumulates touchpad deltas.
- Windows accepts multiples of an eighth of a notch, which high-resolution wheels report. Other fractions come from a touchpad.
- X11 and XWayland send whole notches for every device, so touchpads are animated too.

Without device information, one touchpad step makes the next 150 ms of wheel events count as touchpad input.

On native Wayland GDK reports each notch twice, as an emulated click and as the smooth event with the real distance, and Tao forwards both. `GtkScrollSource` takes the click's one unit off the smooth event through a GTK emission hook. Remove that part when Tao drops the emulated event. Its JNA types are registered in the Linux reachability metadata.

The innermost `smoothWheelScroll` container that can scroll claims a wheel event in the Initial pass without consuming it, and the scroll config reports no distance to a Foundation scrollable of the claimant's size, which is the container's own. The container scrolls in the Main pass only if no child consumed the event first. Controls such as the volume button, and nested scrollables of another size, therefore keep their wheel handling. Do not put padding between `smoothWheelScroll` and the scroll modifier, because their sizes would differ and Foundation would take the event. Animated deltas go through nested scrolling with `NestedScrollSource.UserInput`, so connections such as the lyrics view's manual-scroll detection see them. Rows that wheel through `smoothWheelScroll` do not run the snap settle afterwards.

Compose 1.13.0-rc01's `CarouselState` inherits scroll flags that always return true. The controls read its internal pager's measured limits so arrows follow scrolling, window resizing and content changes. Check this accessor when upgrading Compose.

`DesktopPlaybackController.position` exposes backend position samples separately from `presentationState`. The full `state` combines them only for active collectors, and its synchronous `value` and `replayCache` reads attach the latest position. `PlaybackUiState.canSkipPrevious` reads `positionMs`, so callers that need it must use the full `state`; `presentationState` carries a stale position. For the position alone, use the position flow. Wrapped uses presentation updates while its soundtrack is disabled and the full state while it needs to detect changes to paused playback. Player and lyrics cast selectors observe connection and buffering flags without observing cast position.

Windows caption hit testing takes its own snapshot of Compose scene layers and reads their `boundsInWindow` property to locate dialog controls under the caption. Native window callbacks must not use Compose's reusable layer-copy cache, because rendering can traverse that cache at the same time. Popup order, focused-popup blocking and passive popup-source observers keep their existing hit-test behavior. On Windows, open Edit lyrics in normal, expanded-player and fullscreen windows, then close it with the back arrow and Escape. The arrow must close the editor without dragging or maximizing the window.

`DisplayWakeLockEffect` applies the shared Keep screen on setting on Windows, macOS and Linux. While playback runs and the window is shown, not minimized and not covered by Settings, it keeps the display awake for the expanded player or the lyrics panel as the setting selects, and always while a music video is visible, matching mobile. All platform calls run on one dedicated thread.

- Windows calls `SetThreadExecutionState` with `ES_DISPLAY_REQUIRED`, which belongs to the calling thread. `powercfg /requests` lists the app under `DISPLAY` while the lock is held.
- macOS runs `/usr/bin/caffeinate -d -w <pid>`, which exits with the app. `pmset -g assertions` lists it under `PreventUserIdleDisplaySleep`.
- Linux asks `org.freedesktop.ScreenSaver`, then `org.gnome.SessionManager`, then the desktop portal's `Inhibit` interface, and uses the first that accepts. Flatpak reaches only the portal. The D-Bus connection stays open while the lock is held, because closing it releases the request. On X11 it also calls `XScreenSaverSuspend` from `libXss`, when that library is installed, for window managers without a session service. Wayland compositors whose idle daemon offers none of these services, such as Sway with only swayidle, still blank the screen, because Metrolist does not implement the Wayland `idle-inhibit` protocol. `dbus-monitor --session "member='Inhibit'"` shows the requests.

The thumbnail toolbar keeps its COM object on one STA thread and pumps native messages while waiting for updates, as required by [COM's STA message loop](https://learn.microsoft.com/en-us/windows/win32/com/single-threaded-apartments). Registration waits for `TaskbarButtonCreated`, as [Win32 requires](https://learn.microsoft.com/en-us/windows/win32/shell/taskbar-extensions). Registration, updates and cleanup share one background thread and use the captured HWND without asking AWT for the peer from that worker.

Launching with `--minimized` starts Metrolist in the tray on every platform, for example from a login entry. A first launch that still needs onboarding ignores the flag. The main window is created invisible and stays on its loading shell, since a hidden window renders no frames and never recomposes. Startup completes the stages that wait for a window frame (`firstFrame`, `windowShown` and `appFrame`) itself. The tray, media controls, remote API, single-instance restore, URL handling, the macOS Dock reopen listener and the Windows PO-token WebView live outside the window, so they work while it is hidden. On Linux and macOS the PO-token WebView needs the composed main window, so the page-bound runtime reports itself unavailable and playback uses clients that need no token until the window is first shown. A saved open miniplayer stays closed until the window is shown or the tray opens it. The tray's show action, the Dock icon, media controls or a second launch show the window, and the app content composes then. `--minimized` is not forwarded to a running instance.

The native tray uses the packaged PNG on Linux and ICO on Windows through the library's file-path overload. Its Painter overload queries the native theme detector again, which can crash the tray after the startup observer has caught a native linkage failure. The app keeps the configured theme and the last detected system appearance when that observer is unavailable.

If Metrolist cannot extract the tray icon, it ignores `--minimized` and minimizes the window to the taskbar when close to tray is enabled. On Windows, a missing playback icon disables the thumbnail toolbar for that window.

With the system window frame off, macOS keeps a decorated window and extends the app under a transparent title bar. `DesktopWindow` sets the `apple.awt.*` root pane properties for this in `SwingWindow`'s `init`, before AWT creates the native window. Do not set them later: AWT then changes the style mask of a visible window, and one restored to fullscreen never enters it and gets stuck with an opaque title bar.

On macOS, Metrolist uses Compose Multiplatform's stock `Tray` backed by OpenJDK's `java.awt.SystemTray` (`CTrayIcon`) to avoid AWT/AppKit event loop deadlocks. On macOS, left-clicking opens the native status bar menu, and right-clicking triggers the window toggle action when `desktopTrayToggleOnClick` is enabled. Template rendering is explicitly enabled via the `apple.awt.enableTemplateImages` system property so macOS automatically adapts icon contrast to the menu bar appearance. Native macOS images register `CTrayIcon` and `CMenuItem` callbacks for JNI accessibility.

The Linux miniplayer and player top bar use the main window's X11 drag handler, which avoids Compose's JBR window-move lookup. When Java does not export its X11 peer APIs, the handler falls back to pointer-based window positioning. The player top bar uses it with both system and custom window frames. Both JVM and native packages use this handler. Linux keeps the miniplayer window opaque, because some backends stop drawing transparent undecorated windows, so both layouts use square corners there.

`desktopApp/src/jvmMain/kotlin/com/metrolist/desktop/window/HyprlandRenderVisibility.kt` tracks each window's workspace visibility. Before hiding a GL layer, it copies the retained frame to Java-owned pixels for compositor transitions. Live rendering resumes when visible or when compositor state is unknown. Pinned windows and windows visible on another monitor keep rendering.

Linux backup, restore and playlist-file imports use FileKit on native Wayland or when the XDG file-chooser portal is available, so Flatpak can grant access to files outside its sandbox. Under X11 or XWayland without the portal, Swing and AWT fallback dialogs run on the Swing event dispatch thread. Onboarding restore uses the same picker. Other platforms keep FileKit. File reads and backup work run off the UI thread.

## Linux ARM64

Build on ARM64 with ARM64 Temurin 25. Gradle builds the Compose WebView native from pinned Rust sources and packages it at JNA's `linux-aarch64` resource path. Renaming an x64 package cannot produce it.

Ubuntu build prerequisites include `build-essential`, `pkg-config`, `libgtk-3-dev`, `libwebkit2gtk-4.1-dev`, `libxdo-dev` and the Rust toolchain pinned by `scripts/build_linux_webview.sh`.

## Windows ARM64

Build on Windows ARM64 with Microsoft Build of OpenJDK 25 for ARM64, Visual Studio's MSVC ARM64 build tools and the Rust toolchain pinned by `scripts/build_windows_webview.ps1`. CI uses GitHub's `windows-11-arm` runner; cross-building from x64 cannot produce the jpackage launcher or the base CDS archive. Adoptium publishes no Windows ARM64 JDK 25, so the Gradle toolchains select Microsoft's build on that host only, and the daemon JVM criteria accept any JDK 25 vendor.

Bytedeco publishes no `windows-arm64` FFmpeg natives. The [FFmpeg cache workflow](../.github/workflows/build-ffmpeg-cache.yml) builds FFmpeg 8.1.4 and generates its ARM64 JNI libraries from the pinned Bytedeco preset. The desktop FFmpeg action restores or builds that verified artifact in CI. Source builds outside CI use the existing BtbN/JNI build. Gradle also builds the Compose WebView DLL for `win32-aarch64`.

`metro-wv2-helper/build_helper.bat` builds x64 only. For ARM64, publish the helper with `--runtime win-arm64` as the Windows workflow does.

## Native packages

Desktop JVM and Native Image CI jobs run the [desktop FFmpeg action](../.github/actions/desktop-ffmpeg/action.yml). It restores a platform-specific JAR from Actions cache, or builds and probes it on a miss, then exports `METROLIST_FFMPEG_JAR`. Gradle uses that file and retains its configuration hash in the packaged JAR name so JavaCPP cannot reuse an older extracted FFmpeg. Linux continues to use host audio libraries. A missing file or a CI desktop task without the variable fails with a clear error.

Local builds and source recipes outside CI use Bytedeco's Maven natives automatically, including the existing Windows ARM64 BtbN/JNI build. To use a locally built minimal JAR, set `METROLIST_FFMPEG_JAR` to its path. No Gradle fallback property or release download is needed. See [FFmpeg cache](build-performance.md#ffmpeg-cache) for rebuilding, source pins and cache scoping.

```sh
./scripts/build_appimage.sh
./gradlew :desktopApp:packageReleaseDmg
```

The AppImage script writes `dist/Metrolist.AppImage` and accepts `GRADLE` to select the Gradle command. When `METROLIST_APPIMAGE_UPDATE_INFORMATION` is set, both the JVM and `--native-appdir` builds embed it as the AppImage [update information](https://github.com/AppImage/AppImageSpec/blob/master/draft.md#update-information). Local builds leave it unset, so they embed none. The DMG task requires macOS and writes under `desktopApp/build/compose/binaries/main-release/dmg/`. The bundle declares macOS 15.0 as its minimum because Bytedeco's FFmpeg dylibs target macOS 15; older systems could open the app but failed to load FFmpeg at playback. Packages include their own runtime.

The AppImage script and Windows and macOS release workflows pass `-Pmetrolist.debug=false` so release packages use the release title and settings.

The Linux app ID is `com.metrolist.desktop`, or `com.metrolist.desktop.nightly` when `appVersion` ends in `+<commit>` as nightly versions do. It names the desktop entry and metainfo, and it is the `StartupWMClass`, the X11 window class and the Wayland app ID, so desktops can match windows to the entry. The nightly entry is called `Metrolist (nightly)`. `desktopApp/build.gradle.kts` writes the ID into `nucleus-app.properties`, which JVM builds send to Wayland. Nucleus ignores that setting in native images, and GTK then sends the executable name, so `WaylandScale` sets GLib's program name to the ID after initializing GTK. Never give an executable a name that ends in `.desktop`: `deepin-turbo` registers a `binfmt_misc` handler for that extension and the kernel then runs `deepin-turbo-invoker` instead. Keep the version rule in both files the same. The paths below are for stable builds.

JVM and native AppImages ship their desktop entry as `usr/share/applications/com.metrolist.desktop.desktop`, linked from the AppDir root, and AppStream metadata as `usr/share/metainfo/com.metrolist.desktop.metainfo.xml`. The metadata is the Flatpak's `flatpak/com.metrolist.desktop.metainfo.xml` with the app version and the UTC build date filled in. AppStream validation requires the desktop file to be named after the component ID. appimagetool 1.9.1 derives the metainfo name by replacing `.desktop` inside the desktop file name and looks for `com.metrolist.appdata.xml.appdata.xml`, so both builds pass `--no-appstream`. Check the AppDir with `appstreamcli validate-tree` after changing either file.

On launch, JVM and native AppImages install a per-user `<app ID>.desktop` with the persistent AppImage path and a copied icon. Pinned launchers can reopen it after the temporary mount disappears. An installed system entry with the same name takes precedence, including a Flatpak export, and removes the per-user one on the next launch. Stable also defers to a system `Metrolist.desktop`. AppImages up to 14.2.0 installed `Metrolist.desktop` in both channels. Stable replaces that entry, and the nightly removes it only when it starts the same AppImage. Stable and nightly share settings, library and the single-instance lock, so they do not run at the same time. Moving the AppImage requires launching it once from its new location to update the entry.

The Arch recipe is in [`aur/`](../aur/). `make aur-install` builds from the local tree. Standalone recipes fetch remote source. `bash aur/test-recipe.sh` checks recipe behavior without building the app.

Windows login uses `metro-wv2-helper`. With the .NET SDK selected by `metro-wv2-helper/global.json`, run `metro-wv2-helper/build_helper.bat`. It copies the self-contained x64 helper into desktop resources. Run `dotnet run --project metro-wv2-helper/tests/LoginCompletion.Tests.csproj` for backend checks.

The helper turns off [Device Bound Session Credentials](https://developer.chrome.com/docs/web-platform/device-bound-session-credentials) in WebView2, which are on by default on Windows. They tie short-lived login cookies to a key that only that browser can use. Metrolist closes the browser after login and sends the cookies itself, so it could not renew them. Cookies pasted into Token login from Chrome or Edge on Windows can be bound this way and expire early.

For a sign-in that ends early, compare `Credentials saved`, `DesktopAuth: Restore` and `YouTube refused the session twice` in `app.log`. They record the time, the reason and which login cookies were present, without values.

The built helper is gitignored. `generateLoginHelperChecksum` records its SHA-256 when it is present during packaging.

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

The packaging JDK must be Java 25.0.5.1 or a newer Java 25 update, including when supplied through `metrolist.desktop.javaHome`. This fixes [CVE-2026-114938](https://adoptium.net/news/2026/11/temurin-november-2026-cspu-java4shell/) in the bundled runtime.

Windows JVM packages include `jdk.accessibility` so Windows can load Java Access Bridge when assistive technology is enabled and `jdk.crypto.mscapi` for the [Windows root store](#startup), and Linux JVM packages include `jdk.security.auth` for D-Bus portal authentication. Native-image builds use the full GraalVM JDK and the existing AWT AccessBridge metadata rather than a jlink module list.

| OS | CDS cache |
| --- | --- |
| Linux | `$XDG_CACHE_HOME/metrolist`, default `~/.cache/metrolist` |
| macOS | `~/Library/Caches/com.metrolist.desktop` |
| Windows | `%LOCALAPPDATA%/Metrolist/cache` |

Archives stay outside read-only app mounts and installation directories. On Windows, both portable ZIP and installer launchers use `%LOCALAPPDATA%`, which [JDK 25's launcher expands](https://github.com/openjdk/jdk/blob/jdk-25-ga/src/jdk.jpackage/share/native/applauncher/CfgFile.cpp). Close the app before removing a corrupt archive. An unwritable cache can cause a nonzero exit when HotSpot saves it at shutdown. Use `-Xlog:cds=info` to check archive mapping.

AppImage packaging uses `createReleaseRuntimeImage`. A second jpackage runtime link would omit the base CDS archive and `jdk.localedata`, so the launcher finalizer compares the packaged module image and archive with the configured runtime before compression.

[JavaCPP caches extracted libraries](https://github.com/bytedeco/javacpp/blob/1.5.14/src/main/java/org/bytedeco/javacpp/Loader.java) under `~/.javacpp/cache`, with JAR/resource subdirectories and size/timestamp checks, so native libraries are not extracted on every launch.

### Startup

`Main.kt` runs crash-report handoff, JVM crash-file configuration, allocator setup, CDS cache creation, platform/display checks and the single-instance lock before the window. Pending backup restore and settings/credential migration finish before database access or logging. Saved locale, geometry, window frame and Wayland scale also apply before creating the window. Secure-store reads stay in this settings step; they must not race restore or credential migration.

Windows startup enables the [JDK system proxy selector](https://docs.oracle.com/en/java/javase/25/docs/api/java.base/java/net/doc-files/net-properties.html) before creating network clients. This lets shared HTTP clients use the Windows proxy configuration, including a local proxy configured by Clash/Mihomo. Explicit JVM proxy properties take precedence, and an explicit `java.net.useSystemProxies` value is preserved. `SystemProxySelector` wraps that selector because the JDK offers a proxy without a protocol prefix, such as `127.0.0.1:7890`, as SOCKS to plain sockets, which sent the connection to the HTTP proxy through the proxy itself. Plain sockets, including those to cast devices, now connect directly, and a SOCKS-only proxy still applies to web requests. When the proxy answers an HTTPS `CONNECT` with a `Negotiate` or `NTLM` challenge, `WindowsProxyAuthenticator` on `sharedOkHttpClient` answers it through SSPI as the logged-on Windows user. Clients built from `sharedOkHttpClient` or `sharedHttpEngine` inherit it. The app never asks for or stores a proxy password. Test Home, search, sign-in and playback on Windows with the reporter's proxy mode and port before treating a TLS connection reset as resolved.

On Windows, HTTPS clients also trust the current user's Windows root store (`Windows-ROOT` from SunMSCAPI), as Edge and Firefox do. Networks that inspect HTTPS deploy their own root certificate there, and the JDK trust store alone then fails with `PKIX path building failed`. `WindowsTrustStore` accepts a chain that either the JDK roots or the Windows roots validate, and reports the JDK failure otherwise. The shared OkHttp client, the Listen Together CIO client and the default `SSLContext`, installed after logging starts, use it. An explicit `javax.net.ssl.trustStore` or `javax.net.ssl.trustStoreType` keeps the JDK behavior without the Windows roots. If the store cannot be read, a `TrustStore` warning is logged and the JDK roots stay in use. The Windows native image includes SunMSCAPI, so the same trust applies there.

The CDS directory is created before crash recovery or a JVM relaunch can exit. Otherwise HotSpot fails with `Unable to create shared archive file` followed by an unrecoverable archive-loading error. The Linux wrapper resolves the HotSpot error-file path from an absolute `XDG_STATE_HOME` before starting the VM, which avoids a crash-path relaunch for custom profiles. Other launcher overrides keep the relaunch guard. Windows uses `$USERPROFILE/.local/state/metrolist/logs` by default and guards custom profiles.

Initial Linux scale detection has a shared 2 s command-probe budget before AWT, including `xrdb`, `gsettings` and compositor queries through `gdbus`. These results configure JVM/Skiko scaling; deferring them would initialize AWT at the wrong scale. The Swing application scope stays lazy until after this step. Monitor refresh runs on a background watcher. Both the loading frame and full window use `DesktopDensityProvider`, so the user's density preset also applies to the first frame. Linux URL-handler registration waits for the full app frame.

Startup must not wait for the XDG desktop portal, because a stuck portal service leaves each synchronous call blocked for 25 seconds. `LinuxPortalStartup` covers three such calls. Compose Resources asked the portal for the color scheme through Skiko on every `getString`, so Linux uses an environment that reads only the locale and density. Compose UI asked again when composition first read the system theme, so `desktopApplication` provides a fixed value there. On Linux, `isSystemInDarkTheme()` therefore does not report the desktop theme; read `Settings.shared.systemInDarkTheme`, which `ThemeUtils` updates in the background, or `getCurrentThemeIsDark()` for the theme that the app shows. GTK creates an `Inhibit` portal proxy on native Wayland when the session has no GNOME or Xfce session manager, as on KDE. A GDBus message filter makes those calls fail at once and is removed when the first composition runs. Two calls inside libraries remain. Tao reads the color scheme once when it creates a window, with a 5 second limit, and under X11 Compose UI reads it once from its own window class, with a 25 second limit. To test this, start the app under `dbus-run-session` with a service that owns `org.freedesktop.portal.Desktop` and never replies.

`METROLIST_STARTUP_TRACE=1` with detailed logging enabled writes process ID and JVM uptime for `main`, `settings`, `shell-frame`, `runtime`, `database`, `backend` and `app-frame` to stdout/app.log. Frame markers mean Compose draw completion, not display presentation. Leave this variable unset for normal launches.

## Portable mode

At startup, `PortableMode` looks for `portable.txt` next to the launcher: the AppImage file, `Metrolist.app` bundle or executable. When it exists, `XdgUtils` maps the data, cache, state and config homes to `data`, `cache`, `state` and `config` under a `.metrolist` directory beside that file. The animated artwork cache and the JavaCPP cache follow the same root on every OS. WebView profiles stay in the user profile because the login WebView keeps Google cookies there. The directory must be writable. Download, custom download directory, song cache and custom cover paths saved under another location or copy of `.metrolist`, such as another drive letter, are remapped to the current one when read. The Discord callback desktop entry, URI handler registration, Windows app identity, the JVM CDS cache and OS credential protection stay with the system and user account. Portable copies keep their secrets file in the user's `$XDG_STATE_HOME/metrolist`, defaulting to `~/.local/state/metrolist`, as `secrets-portable-<digest>.properties`, where the digest is the SHA-256 of the `.metrolist` path. The Linux journal and the fallback stores used while a keyring is unavailable hold plaintext, and portable media may not enforce owner-only access. On Linux the keyring entry uses the same digest. Moving the directory requires signing in again. On every OS, credentials do not carry over to another computer or user account.

Portable copies stage restores under the same user state directory in `metrolist/portable-<digest>/pending-restore`. Imported settings and rollback snapshots can contain credentials. They stay with the user and copy that started the restore. The live database and its recovery marker stay together on the portable drive. If another profile opens the drive during an interrupted restore, it can recover the original database and sidecars. The initiating profile finishes its own settings rollback when it next opens the drive.

If an older version stopped after replacing the database, Metrolist recovers the original database and its sidecars. It deletes the old staged credentials without importing them, even if database recovery needs another attempt. If a file is locked, Metrolist retries on the next launch. Select the original backup again to restart an unfinished restore.

Metrolist skips cleanup if `.metrolist` or any directory in `.metrolist/state/metrolist/pending-restore` is a symbolic link or junction. Check the original staging location for extracted settings and rollback snapshots that may still contain credentials.

## Credentials and settings files

`shared/src/desktopMain/kotlin/com/metrolist/shared/settings/PlatformSettings.desktop.kt` owns settings persistence. Public preferences use `$XDG_CONFIG_HOME/metrolist/settings.properties`, defaulting to `~/.config/metrolist/settings.properties`. A complete pending snapshot takes precedence after failed replacement. See [corrupt-file recovery](crash-recovery.md#settings-recovery).

Windows protects credentials with DPAPI. Metrolist retries file access for 300 ms. Startup waits up to one second for the worker to read and decrypt the file. If the read takes longer, recovery picks up its result unless the user has already saved a new sign-in. If the file is locked or DPAPI cannot decrypt it, Metrolist keeps the file in place and retries in the background. The account and playback resume when the credentials become available. A new YouTube sign-in checks the old file again. If Windows can read the file but still cannot decrypt it, Metrolist saves an encrypted backup before replacing it. Background updates cannot replace an unreadable file.

macOS uses AES-GCM with a Keychain key. An unavailable Keychain is retried; never replace an existing encrypted file with plaintext. Authentication failure preserves a unique encrypted backup. Only the original key can decrypt it.

Linux uses the credential backend selected by libsecret. Inside Flatpak, the Secret portal can select an encrypted app keyring file. Reads, writes and verification use that backend without querying the host Secret Service. When libsecret selects Secret Service, duplicate selection and collection locking checks still apply. Missing tools, locked collections, timeouts and failed reads leave recovery pending. They do not imply sign-out. The account menu explains that a running, unlocked keyring and the package providing `secret-tool` are needed instead of showing an indefinite loading indicator. Recovery retries automatically without restart.

Startup reads the keyring for at most one second on a worker thread and never opens a password prompt. It does not save pending changes, because an abandoned save could finish late and overwrite a newer one. Recovery saves them after launch. libsecret can wait forever for a provider to report that a cancelled prompt closed, so startup must not call it on the main thread. After the window opens, recovery opens the prompt on a separate thread without a time limit and keeps checking the keyring meanwhile. A prompt that the user closes stays closed until they choose Unlock keyring in the account menu or restart. If the prompt disappears without reporting that it closed, Unlock keyring can open one replacement while the original request is outstanding. A first save can also prompt to unlock or create the default keyring. It must finish before another save starts. A provider failure does not count as a closed prompt, so recovery keeps retrying it.

macOS shows an unlock message while its Keychain is unavailable.

Linux records pending mutations in owner-only `secrets.properties` before acknowledging them. The journal keeps values and deletion markers through restart. Keyring I/O stays outside the settings lock. Remove the journal only after writing and reading back matching values. Truncated writes and unreadable duplicates must leave it intact. Store the keyring payload as one prefixed Base64 line, because some Secret Service providers keep only the first line of a secret. Unprefixed multi-line items from older builds are still read.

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

A successful run prints `PASS isolated Secret Service`, `PASS isolated Secret portal`, `PASS isolated keyring-prompt`, `PASS isolated empty-keyring-prompt` and `PASS isolated empty-keyring-abandoned-prompt`. The sessions run in parallel. The prompt sessions serve a locked keyring, with and without an item, whose prompt ignores `Dismiss`. They check that startup returns without opening it, that Unlock keyring can replace an unanswered prompt, that a failed first save is retried, and that a prompt that never finishes does not block saving after the keyring is unlocked elsewhere. The Secret Service probe monitors `Session.Close` calls for session cleanup and checks credential recovery in a JVM kept alive across a daemon restart. The portal probe uses libsecret's shared Snap/Flatpak backend selection with a synthetic portal and no host keyring. It checks persistence through the file backend, updates, removal, clear, interrupted saves, stalled portal discovery and JVM restarts.

## Render backend

The hidden desktop Devtools page has a Render backend setting and a Restart app action. Auto keeps the platform defaults, including OpenGL on Linux and Metal on macOS. On Windows x64 it uses Direct3D, except when an Intel Xe-LP integrated GPU (Iris Xe, UHD Graphics 7xx, or plain UHD Graphics, a name some 10th generation chips share) drives the primary display. There it uses OpenGL, because Skia's Direct3D 12 renderer reads empty blocks of uploaded textures as filled and draws boxes around lyrics glyphs and the wavy seek bar. Launchers and Gradle run tasks leave `SKIKO_RENDER_API` unset unless the user supplies it, so their defaults do not block the preference. Direct3D appears only on Windows, Metal only on macOS, and OpenGL is hidden on Windows ARM64. Software is available on each desktop platform. Skiko maps `SOFTWARE` to `SOFTWARE_COMPAT` on macOS and `SOFTWARE_FAST` elsewhere. In Linux playback measurements, COMPAT costs about three times the CPU per frame because it copies each frame through Java2D.

The preference takes effect on restart, before AWT and Skiko initialize. An explicit `SKIKO_RENDER_API` or `-Dskiko.renderApi` takes priority. Skiko uses its own fallback when a selected renderer cannot initialize. With logging enabled, the first painted window logs the requested and actual APIs as `Skiko render API: requested=... actual=...`. Include that line when reporting backend comparisons.

Skiko's GPU resource-cache budget defaults to 128 MiB per context (`skiko.gpu.resourceCacheLimit=128m`). JVM launchers set it through `desktopMemoryJvmArgs`; both Native Image entry points set the default before calling application or probe code, before `SkikoProperties` reads system properties. Native executables preserve an explicit runtime `-Dskiko.gpu.resourceCacheLimit=...` override. This is a cache budget, not a limit on total GPU memory or resources still in use.

On native Wayland, Nucleus reads `skiko.gpu.resourceCacheLimit` for context creation and restores the same budget after purges, so Metrolist's existing 128 MiB setting also applies there. Without a valid setting, Nucleus uses its 256 MiB default. Registering a borrowed-context consumer disables idle purging while that consumer owns GPU resources.

## Logs and profiling

Sanitized warnings and errors go to `$XDG_STATE_HOME/metrolist/logs/app.log`, defaulting to `~/.local/state/metrolist/logs/app.log`. On Windows the default is `%USERPROFILE%\.local\state\metrolist\logs\app.log`. Detailed logging adds lower severities. Rotation keeps five 10 MiB archives.

With detailed logging enabled before launch, Skiko logs its selected renderer and GPU when it initializes a rendering context. An explicit `skiko.hardwareInfo.enabled` property overrides this behavior. After the first visible frame, `Runtime` records the JVM vendor, build, architecture, VM mode, selected GC/JIT/CDS arguments and requested Skiko backend. Requested options do not prove which backend or CDS archives are active. Use Skiko's `Renderer info` for the active backend and `-Xlog:cds=info` for archive mapping. These diagnostics leave rendering and JVM defaults unchanged.

Packaged JVMs write fatal HotSpot reports as `hs_err_pid<PID>.log` in the log directory. A termination outside HotSpot's fatal handler may produce no file.

Desktop playback installs FFmpeg's native log callback. Warnings and errors go to both `app.log` and the playback event log; the file logger flushes these records immediately. FFmpeg runs inside the JVM, so it has no separate process exit code or stderr pipe. Unexpected demuxer errors and video decoder errors include the native return code. Desktop tempo and pitch processing uses float samples and combines both settings into one `atempo` ratio; it skips WSOLA when the ratio is one, as in varispeed. FFmpeg decodes video into Skia bitmap storage. Video teardown joins decoder threads and uses draw locking; keep both, along with padded scaler rows.

`session-running.txt` records an active desktop session. Normal app shutdown removes it. On the next start, a remaining marker or an unreported `hs_err_pid` file produces a diagnostic in both logs. On stable releases, when crash reporting is enabled and an unreported crash file exists, the Sentry client sends a previous-exit event with `previous-desktop-exit.txt` attached. The attachment contains the session description and a bounded, redacted summary of each crash header and native stack. It omits VM arguments, environment variables and memory dumps. The original crash files stay on disk; `.reported` files prevent repeated uploads. An unfinished shutdown alone also covers forced termination and power loss, so it does not prove a native crash. Sentry events include `desktop.os`, `desktop.os_version` and `desktop.arch` tags.

`scripts/metromem --help` lists profiling modes. Keep heap dumps and traces private; they can contain account data.

### Crash reports

After a crash, restart the app once so the previous-exit diagnostic is written. Then collect `app.log`, its recent archives, any `hs_err_pid<PID>.log`, and `session-running.txt` if present. On Windows these are in `%USERPROFILE%\.local\state\metrolist\logs`, or `%XDG_STATE_HOME%\metrolist\logs` when `XDG_STATE_HOME` is set. After a video-load failure, export the playback event log. Include the build ID, exact failure time, track link, OS version, GPU and driver version. On Windows, also include the Event Viewer Application Error entry.

### Windows media controls

If Windows media controls do not appear, look for `SystemMediaManager` warnings in `app.log`. They name the Windows call that failed and its error code. Nucleus itself reports nothing.

If the controls appear but their buttons do nothing, enable logging, restart, press a button and look for `SystemMediaManager` in `app.log`. `Windows media controls started` means that the setup calls succeed and the callback was registered in the multithreaded apartment. Each button press that the app handles adds a `Received` line with the command and the play state at that moment. If the line is missing in an exported log and the window still responded, the command did not get through Windows or Nucleus. Windows also drops commands that do not fit the reported state, such as pause while paused, even though it reports them as accepted to the caller.

Nucleus keeps the process's multithreaded COM apartment alive. A fresh worker can still enter a single-threaded apartment during setup. When that worker exits, Windows can no longer deliver commands to its callbacks. `SystemMediaManager` calls [`RoInitialize`](https://learn.microsoft.com/en-us/windows/win32/api/roapi/nf-roapi-roinitialize) on the worker before configuring Nucleus to register the callbacks in the multithreaded apartment. It calls `RoUninitialize` on the same thread after registration.

### Account sync failures

For an empty library, capture startup, one library refresh and one title click in `app.log`. `DesktopAuth` records credential availability, the account index and whether a channel identity exists. `Account browse` records the endpoint, HTTP status, continuation stage and auth availability. `LibrarySync` records completeness and item counts. `Song album` and `Album browse` record the supplied/resolved IDs and the failing parse or track stage. These records omit cookies, visitor data, account names, emails and response bodies. Collect the log after normal shutdown or export so buffered records reach disk.

A useful report also includes the app version, the song's YouTube Music URL, the album URL, the selected channel, whether the official YouTube Music library contains those items, and whether signing in again changes the result. Android can contain local library entries that the remote account does not contain.

## Updates and restore

Desktop checks the public Metrolist release list and keeps cached notes after failures. Registered Windows installations can download and verify stable installers, and on x64 the nightly installer. Linux AppImages can install stable releases and matching nightlies through Settings or crash recovery. Other installations open the release in a browser.

On Linux, Metrolist records the AppImage file identity at startup. The updater checks that the same file is still in place before offering or installing an update. Both the file and its directory must be writable. Metrolist downloads the full AppImage and checks its size and SHA-256 digest against the GitHub release. The updater preserves the file permissions, starts a helper and atomically replaces the AppImage. The helper waits for Metrolist to exit before it restarts the app.

Restore accepts `.zip` and `.backup` with the same validation. Windows retries credential recovery before taking the rollback snapshot. If the file remains locked, a new restore stays staged for the next launch. If an install was interrupted and credentials remain locked, Metrolist rolls back the database, sidecars and public settings before startup continues. Metrolist saves the original credentials and removes the private rollback snapshot before it commits a new sign-in. If either step fails, the snapshot stays available for retry. Preserve original databases, sidecars and settings until installation succeeds or rollback completes. Failed restart-helper launch disarms restore and reports the error. Use disposable profiles for recovery checks.

Packaged macOS restarts use LaunchServices through `/usr/bin/open -n -a` so the new process retains its app and Dock identity. Application arguments follow `--args`; profile and JVM environment values are passed as `--env NAME=VALUE`, after removing `_JPACKAGE_LAUNCHER`. On macOS, verify a restart after restore with a custom profile directory and check that crash-log configuration survives.
