# Crash recovery

## Database downgrades

The version guard rejects a successfully read newer database version. Missing, corrupt, locked or unreadable databases continue into normal initialization/recovery. The probe never repairs or replaces a database.

Android legacy migration recovery can preserve the unreadable original under `files/legacy-library-recovery/` before continuing with an empty library. Acknowledging a downgrade report cannot open an incompatible database; a compatible app is required.

## Reports

Crash storage is independent of Room and settings. Android uses `files/crashes`, desktop uses the XDG data directory's `metrolist/crashes`, and iOS uses Application Support's `metrolist/crashes`.

Reports record timestamp, app version, platform/device and stack trace. The store keeps the newest 50 and limits stack traces to 256 KiB of characters. It redacts credentials, authorization headers, cookie tails and signed URL queries before atomic publication. Invalid records are ignored. Files stay private until explicit sharing or upload.

Crash UI and export labels use base English resources so maintainers can read reports across locales. Keep the [non-translatable crash keys](strings.md#translation-mechanics) separate from generic translated actions.

Every platform shows the same `CrashScreen` after a crash and the same `CrashLogsScreen` for saved reports, both in `CrashTheme`. They must stay independent of settings, Room and Koin, because any of those can be the cause of the crash. Android 12 and newer use the wallpaper colors, and everything else uses the default theme color.

Crash screens ask users to share the report link or log instead of a screenshot. While visible, Android 14+ observes the activity's screen-capture callback, iOS observes screenshot notifications, and desktop handles Print Screen only in the focused crash window. Older Android versions and desktop OS screenshot tools have no detector. The shared alert reuses copy and share/export actions without uploading reports. The Swing crash prompt has no alert and shows the request in place of its message. In the saved-report list, it uses the selected report or the newest report when none is selected.

## Android handoff

`App.attachBaseContext` installs handling before locale and startup. A pending fatal report bypasses normal initialization. Startup failures save the first report, stop remaining setup and cancel waiting database readers.

The launcher waits for focus and opens private `CrashActivity` in `:crash`. Recovery acknowledges the report before rendering and terminates the damaged main process. The separate public logs entry forwards no caller extras. Recovery avoids ordinary application initialization and can check/install updates independently.

Background uncaught failures may be unable to open an activity immediately. The next launcher start handles the pending report. The recovery process does not install another recovery handler.

## Desktop handoff

The default handler covers uncaught thread, coroutine and AWT errors. It saves the report and offers Reload or Let it crash in Swing. Reload acknowledges and relaunches normally. Let it crash, closing or Escape keeps the report pending and launches a fresh recovery JVM with `--crash-report <id>`.

When native Wayland fails and an X11 display is available, the one-time XWayland retry saves the redacted Java crash report in history without making it pending. Existing pending reports remain pending. Metrolist sets `nucleus.tao.fatalErrorDialog=false` for these sessions and for recovery, because Nucleus otherwise blocks on its own error dialog before the retry can start. Without an X11 display the dialog stays enabled. A failed report write prints the redacted stack before retrying. Packaged Linux restarts retain the wrapper path so extracted AppDirs keep native-failure supervision.

Headless operation or prompt failure takes the recovery path. The damaged process halts without Compose/database cleanup. The recovery window is a Compose window with software rendering. It does not initialize Room or Koin, and it reads settings only for the installed nightly digest during its update check, where a failure counts as a failed check. Update offers use the same desktop updater, including registered Windows installations and writable Linux AppImages. If Compose cannot open the window, a plain Swing window shows the same report and actions. Its labels do not need Skiko. Swing cannot draw under native Wayland, so there the report stays pending until the window appears and a failure relaunches under XWayland. Restart strips recovery arguments and preserves the launcher path/JVM options needed for the installation.

## Settings recovery

Startup repairs legacy enum names even when the settings migration marker is current. Valid ordinals stay unchanged. Unreadable names use the preference's declared default.

Desktop validates main and pending properties snapshots. It preserves corrupt bytes in unique `.corrupt-<timestamp>-<unique>.bak` files, then uses a valid pending snapshot, a valid main file or defaults. It never accepts partial parser output.

If preserving or reading an original fails, keep it and block replacement for that process. Skip migrations that would overwrite an unpreserved file. Encrypted backups retain encrypted bytes. POSIX files use owner-only permissions; Windows retains profile access controls.

Settings writers publish complete snapshots through synced temporary files and atomic replacement where supported. Preserve pending writes on failure. `Properties.store(OutputStream)` and `load(InputStream)` handle Windows paths and Unicode; do not repair them with raw-text substitutions.

Recovery logs file names and exception types, never keys, values, decrypted data or exception messages. Backups can contain credentials and must stay private. See [desktop credentials](desktop.md#credentials-and-settings-files).

## iOS limits

Kotlin and Objective-C exception handlers save a redacted report and pending marker. On the next launch, the crash screen replaces normal initialization until the user taps Continue, which acknowledges the report. Deleting crash logs does not delete the library.

iOS cannot safely present UI in a terminating process or restart itself. Native signals, Swift traps, watchdog/OOM termination and failures before entry require OS diagnostics or, on stable releases with consent, Sentry diagnostics. Nightlies never send Sentry reports. In-app updating is unavailable.
