# Development

## Set up a checkout

Use Eclipse Temurin 25.0.5.1+2 or a newer Java 25 update, including for the IDE's Gradle JVM. Android-only builds also accept other JDK 25 vendors, including Debian OpenJDK. Desktop packaging still requires Temurin, or Microsoft OpenJDK on Windows ARM64. Java and Kotlin bytecode target 21; the desktop runtime is Java 25. For a custom JDK location, set Gradle's `org.gradle.java.installations.paths`.

Gradle and desktop packaging reject Java 25 builds older than 25.0.5.1 because of [CVE-2026-114938](https://adoptium.net/news/2026/11/temurin-november-2026-cspu-java4shell/). Upgrade an installed older JDK before building. Daemon provisioning downloads and `scripts/deps.sh` install the patched release. CI installs the exact JDK pinned in the [setup-jdk action](../.github/actions/setup-jdk/action.yml).

JVM tests and desktop launchers enable native access for Skiko, JNA, SQLite and Conscrypt. They allow the Unsafe memory access that protobuf and DataStore use on Java 25.

`gradle.properties` caps the Gradle daemon at 4 GB of heap, 1 GB of metaspace and 512 MB of reserved JIT code cache, runs Kotlin in that daemon, limits builds to 4 parallel workers and stops idle daemons after 30 minutes. Android lint and Kotlin/Native compilation also run inside the daemon, so a full Android, desktop and iOS check with more workers or less heap can fail with `GC overhead limit exceeded` even when the machine has free memory. Override these values in `~/.gradle/gradle.properties` instead of editing the shared file. With less than 6 GB of heap, the root build script compiles one Kotlin JVM target at a time, so Android and desktop fit in one invocation. If combined checks exhaust the heap, increase `org.gradle.jvmargs` for that invocation and use `--no-parallel`.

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

Use macOS with Xcode 27.1 or later, its command-line tools and an installed iOS Simulator runtime. The Swift host reads iPhone Duo reserved regions and bar placement, which need the iOS 27.1 SDK, and apps built with older SDKs do not extend under the iPhone Duo status bar. Boot a simulator before using `--run`.

```bash
./scripts/build_ios.sh --sim --run
```

The script builds the shared Kotlin framework through the Xcode project and copies the simulator app to `dist/Metrolist.app`. Open `iosApp/iosApp.xcodeproj` to debug the Swift host or configure signing. Direct Xcode builds and the script both derive bundle version metadata from `appVersion` through `scripts/ios_version.sh`.

```bash
./scripts/build_ios.sh --ipa
```

This produces `dist/Metrolist.ipa`, signed ad hoc with the app's and widget's entitlements. Sideloading tools grant the app group only to binaries that declare it, and the widget reads playback through that group. The script fails if the archive's central directory exceeds 32 KiB, because ESign 5.0.2 extracted an incomplete app from such an IPA. The IPA still needs signing or a sideloading tool before device installation. Linux can compile shared iOS sources but cannot build or run the Xcode app.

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
- Add or change tests only where [AGENTS.md](../AGENTS.md#tests) allows them. Shared tests live under `shared/src/commonTest/`, `shared/src/jvmSharedTest/` and `shared/src/desktopTest/`; Android and desktop app tests are under their `src/test/` and `src/jvmTest/` directories.
- Run the affected platform's [checks](checks.md). Format changed Kotlin with `ktlint --format` or the module's `ktlintFormat` task, then review the result.
- Use Conventional Commits and `<type>/<short-kebab-case-description>` branch names. Do not bump `appVersion` in a feature or fix; it triggers releases.
- Every PR body needs an `AI usage:` line; see [AGENTS.md](../AGENTS.md#prs-and-commits). The [disclosure workflow](../.github/workflows/pr-ai-disclosure.yml) only comments when the line is missing.

## Mix

Mix blends one song into the next: it renders the transition into the outgoing song's PCM, and the next song starts where the blend leaves it. It is turned on per playlist, Liked songs included, from the playlist's header or menu and applies while the queue plays that playlist in its own order (newest like first for Liked songs that were never reordered), to songs that came from it. Every other queue keeps the normal gapless or crossfade change. While Mix is on, a music video in the playlist plays its own audio, because the stored beats belong to that recording. Android normally swaps it for the album track. It runs on Android 8 and later, iOS, Linux, Windows and macOS. The code keeps the earlier Automix and Mixing names: rendering lives under `shared/src/mixMain/kotlin/com/metrolist/shared/playback/automix/`, on top of [BeatWeave](https://github.com/adrielGGmotion/BeatWeave). See the [bundled notices](../shared/src/commonMain/composeResources/files/licenses/beatweave/NOTICE.md).

Mix downloads its [beat models](mix-model.md) on first use under the Mix mobile data setting. It keeps verified models for offline analysis and runs them in Kotlin. Audio is decoded with the bundled libopus or `MediaCodec` on Android, FFmpeg on desktop and AVFoundation on iOS. `MixingAnalysisQueue` analyzes the current song, the next one and a pair open in the editor. Those three can be downloaded in full, on mobile data only if the user allowed it in the playback settings. Desktop and Android also analyze other songs that are already on the device. Android does this while plugged in and pauses background analysis first when the phone gets hot. Whole-song analysis stops at ten minutes, with one second of tolerance for rounded durations. Desktop Mix limits each temporary download or playback cache copy to 128 MiB and leaves 16 MiB free.

Songs of mixed playlists are analyzed in the background: beats, tempo, key and a loudness waveform, stored in the `song_analysis` table. Playback never runs the model. A pair uses its saved Custom transition (`mixing_transition` table), or else the Auto points that `autoMixSpec` picks from the two stored analyses, which the transition editor shows too. Auto compares two- and four-bar blends near the last sustained loud bars of one song and the first audible bars of the next. It favors less time with both songs at full energy. When both songs have [vocal predictions](mix-model.md#vocal-detection) for the candidate cues, Auto also counts the time both singers would be audible. On a tie, Auto favors blends that start or end at likely phrase boundaries in either song. It looks for a rise or drop of at least 15% of the song's typical loudness across two steady bars on each side. It checks the loudness every 100 ms for gaps and keeps the original cues if the bar grids are unreliable. Clashing keys limit the blend to two bars. Auto swaps the basses on the last beat. Without usable beats or matching tempos, Auto uses a short equal-power crossfade that skips silence. Backup version detection ignores both tables. The editor's preview (`MixingLivePreview`) decodes the part of both songs around the blend into memory and mixes it live through the DSP the render uses, on its own output at the local player volume. Preview pauses local playback once both songs are ready. Leaving the Android app, losing audio focus or resuming local playback stops preview until an explicit restart.

The next song is preloaded before its transition renders, so a transition that is not ready in time leaves a gapless change. A Custom transition can end before the outgoing song does; the track then ends at that point. Offloaded audio and video or live songs skip the blend. On iOS, Gradle compiles BeatWeave's common Kotlin sources from the same version as the JVM libraries. The player queues a temporary WAV file with the blend followed by the remaining incoming audio. It translates file time back to song time for seeks and playback reporting. As with CarPlay crossfades, the incoming song must fit within ten minutes. Mix reserves space for pending captures, temporary audio copies and the WAV file, and leaves 512 MiB free. It limits each temporary source copy to 128 MiB and deletes it when analysis, playback and the editor have all finished with it. The editor uses a separate AVAudioEngine for preview.

On Android and desktop a splice only affects the outgoing song. Dropping the prepared next song disarms it, and the desktop output handoff disarms it and restarts the frame count.

## Icons

Shared UI glyphs in `shared/src/commonMain/kotlin/com/metrolist/shared/ui/icons/` are generated from Google's [Material Symbols](https://github.com/google/material-design-icons) at the revision pinned in `scripts/generate_material_symbols.py`, under the Apache 2.0 license in `assets/material-symbols/LICENSE`. Run `python3 scripts/generate_material_symbols.py regen`, then `verify`. To move to a newer upstream revision, pass `--revision <full-commit-sha>`, update `UPSTREAM_REVISION` and record the SHA in the commit body. Run `python3 scripts/test_generate_material_symbols.py` after changing the generator. Its `taskbar` command refreshes the Windows taskbar ICO glyphs under `desktopApp/src/jvmMain/resources/`.

Bundled alternate launcher icons keep their preference IDs, Android `MainActivity*` aliases and iOS asset names so saved selections survive updates. Source artwork lives in `assets/app-icons/`. The shared `AppIcon` enum is the only list of icons: Android derives each alias from the entry name, and iOS uses the name as the asset name. `generateLauncherAliases` in `androidApp/build.gradle.kts` writes the Android aliases from the `ic_launcher_*.xml` files in `mipmap-anydpi`, so a new icon needs no manifest entry. Only `MainActivityOriginal` is enabled in the manifest. Enabling another alias there gives everyone who picked their own icon a second launcher icon after the update. Android closes a task when the alias that opened it is disabled, so `IconUtils` first points the running task at `MainActivity`, which works only while that activity is `singleTask` and sets `relinquishTaskIdentity`. The picker offers seasonal icons only on the dates in `AppIcon.isInSeason`, and nothing applies them automatically. The iOS build includes every app icon set in the asset catalog, so a new icon needs no Xcode project change. Android foregrounds are lossless WebP in `drawable-nodpi`. The adaptive icon XML insets them by 12%, and the icon for Android versions before 8.0 uses the bare foreground because those versions cannot read a percentage inset. Solid backgrounds are colors in `values/colors.xml`, and icons with a plain white glyph share `app_icon_white_glyph_foreground`. The Android picker draws the launcher icon itself, so it needs no preview artwork. Each monochrome vector keeps the scale and translation of its foreground. iOS uses opaque 1024 px PNGs, compressed with `oxipng -o max --strip safe`. Android's Original icon matches `fastlane/metadata/android/en-US/images/icon.png` and uses wallpaper colors from `values-v31/colors.xml` on API 31 and later. Desktop has no icon picker.

## Persistence

The database uses [Room 3](https://developer.android.com/jetpack/androidx/releases/room3) with the Android system SQLite driver, the desktop JDBC driver and the iOS bundled driver. All platforms share one migration chain, exported under `shared/schemas/`. Shared callbacks and migrations belong in `configureMusicDatabase`, which every platform builder calls. Migration tests build fixtures from schema 62 and the historical Room 2 exports on every platform, so never replace or regenerate old exports. `scripts/check_released_schemas.py` rejects a change to any schema that a stable release shipped; add a new version and a migration instead. Keep migrations compatible with existing installs; Android SQLite before 3.23 needs numeric boolean defaults.

Preserve duplicate queue occurrences and revision-bound checkpoints. Commit the full queue before its position checkpoint so an interrupted write cannot combine two queues.

Backup restore must roll back to the exact prior settings, and exports must reject destinations that point at the live database or its SQLite sidecars. Restore validates the staged database against a fresh Room schema before writing anything; `BackupDatabaseValidationTest` covers this. `prepareRestoredDatabase` runs the version checks, conversion and migration for all three platforms. Legacy database conversion is also shared with Android onboarding.

Before creating an automatic backup, Metrolist records the new destination and the last completed archive in app state outside the archive directory. Cleanup protects the first recorded archive that exists, plus up to nine others by modification time. Without an existing recorded archive, cleanup keeps the ten most recently modified. If the record is malformed, cleanup waits for a successful export before removing any archives.

iOS keeps every key in `secureSettingsKeys` in one Keychain item, so a restore or an account switch is saved completely or not at all. The item is readable after the first unlock that follows a restart. Until then secrets read as absent and `credentialsPending` is true, so do not treat a missing cookie as a sign-out.

Settings that describe one device, such as the update install method and automatic installs, belong in `nonPortableKeys`. They stay out of exports, and a restore ignores them.

Restore skips settings that this version does not have, so removing a setting cannot break older backups. Add a removed key to `convertedPortableSettingTypes` only when `importSettings` converts it to a replacement.

### Import from another app

In **Backup & import**, choose **Import from another app** to merge a raw SQLite database, a ZIP backup or a BitChord JSON export. The importer keeps existing library entries and ignores app settings and local audio files. It identifies databases by their tables and columns. A fork can use the same reader even if it renames the database or backup file.

**Merge a Metrolist backup** uses the same importer. Version 14 keeps likes in `settings.json`, so the importer reads them from the backup ZIP, and a raw `song.db` has no current likes. It ignores all other settings. A ZIP whose manifest names a newer database version is rejected. A play counts once when both devices recorded it at the same millisecond, which covers devices restored from one backup. YouTube history rows keep their account and match by token or day, as in a history sync. Playlists keep their ID, so two devices can merge each other's backups repeatedly without copies.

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

## Diagnostics and privacy

`SENTRY_DSN` selects the Sentry project that receives crash reports. Gradle reads it from the Gradle property, the environment or the untracked `local.properties`, in that order, and compiles it into the shared `BuildConfig`. The build fails on a malformed value. It is empty by default: the app then never initializes Sentry, and onboarding and settings omit crash reporting. FOSS builds always leave it empty. To test reporting, use the DSN of your own Sentry project and build a stable version.

Builds whose version contains `+` build metadata, including nightlies, never initialize Sentry and keep the saved consent for later stable builds. Android and desktop share event scrubbing and playback error capture in `jvmSharedMain`, which reports failures caused by the connection, HTTP 403 or 429, or a partly cached song as warnings; Android debug builds use no-op adapters. Every platform passes reports and breadcrumbs through `redactDiagnosticText` and `redactDiagnosticUrl`. Route new diagnostics through them, and never log cookies, tokens, account names or response bodies.

Android ANR reports carry the system's reason in up to three tags, which `AnrReason.kt` derives from the `ApplicationExitInfo` description. The description itself is never sent, because it can hold window titles, other apps' package names and intent data.

- `anr.type` is a fixed category such as `input_dispatching`, `broadcast` or `executing_service`. It is `unknown` when the text matches no category. Android 11 to 12L do not store the reason, so their reports are `unknown`.
- `anr.component` is the class name of the activity, service or receiver, if the app's merged manifest declares it. Any other window or component is `other`. Categories that never name a component omit the tag.
- `anr.action` is the intent action of a broadcast, if it is an `android.*` or `com.metrolist.*` constant. Any other action is `other`.

## Troubleshooting

- For missing desktop resources, check the source directory and filename case.
- For protobuf errors, initialize `metroproto` and run `./gradlew :shared:desktopTest` to regenerate and test the codecs.
- If the configuration cache is stale, rerun the failing command with `--no-configuration-cache`.
- Never commit heap dumps, traces, account tokens or local configuration. They can contain private data.
