# Agent guide

Donnify is a glass-styled Android fork of Metrolist (GPL-3.0). The shipped artifact is `Donnify.apk` built from `androidApp`; `shared` and `desktopApp` remain in the tree, but the upstream iOS host (`iosApp`), packaging and many docs/Make targets were removed. Do not assume upstream workflows or iOS/packaging instructions still apply.

## Start and verify

- Check `git status` first and preserve unrelated work. Read the code you will change and its callers before editing.
- Initialize submodules once: `git submodule update --init --recursive` (`metroproto` and `opusDecoder`'s libopus).
- Enforce Java 25 (at least 25.0.5.1, checked by root `build.gradle.kts`). `gradle.properties` caps the daemon at 4 GB; override locally or pass `-Dorg.gradle.jvmargs=-Xmx8g` as CI does instead of raising the committed cap.
- Run `./scripts/setup-hooks.sh` once per checkout. It sets `core.hooksPath=.githooks`; `commit-msg` validates Conventional Commits (no trailing period), and `pre-commit` runs `git diff --cached --check` plus the Compose resource escape checker.

Run the affected checks from the repository root:

```bash
# Android app
./gradlew :androidApp:assembleStandardDebug
./gradlew :androidApp:assembleStandardBenchmark   # release-pipeline APK; accepts -PappVersion and -PdonnifyBuild
./gradlew :androidApp:testStandardDebugUnitTest
./gradlew :androidApp:lintStandardDebug :androidApp:ktlintCheck

# Shared / desktop
./gradlew :shared:testAndroidHostTest
./gradlew :shared:desktopTest                      # also runs :shared:testServerWithoutReflection
./gradlew :desktopApp:build                        # desktop checks/tests, not shared tests
./gradlew :shared:ktlintCheck :listenTogetherProto:ktlintCheck

# Formatting
./gradlew :androidApp:ktlintFormat                 # or root ./gradlew ktlintFormat
```

- Run debug verification separately from release/benchmark tasks. Shared `BuildConfig.DEBUG` is derived from requested task names, so mixing in a release task can disable logging expected by tests.
- iOS shared sources/tests still exist but compile only on macOS (`:shared:iosSimulatorArm64Test`); the `iosApp` Xcode host is gone. Live YouTube tests are opt-in and never run in CI.
- The only workflow is `.github/workflows/donn3.yml`, triggered manually with `workflow_dispatch`. It runs `:androidApp:testStandardDebugUnitTest`, builds `:androidApp:assembleStandardBenchmark` with `-PappVersion=<next tag> -PdonnifyBuild=<run>`, and publishes `Donnify.apk` as the latest GitHub release. It does not run shared tests, lint, ktlint, desktop checks or PR CI. Without the `DEBUG_KEYSTORE_B64` secret it warns and the APK signing key changes, breaking over-install updates.
- String checks: `python3 scripts/test_compose_resource_escapes.py`, `python3 scripts/check_translation_mechanics.py`, `python3 scripts/test_translation_mechanics.py`, and the related scripts in [strings.md](docs/strings.md#validation).

## Repository invariants

- Keep application/package IDs and module names compatible with installed Donnify builds: `applicationId "com.metrolist.music"`, build type `benchmark`, its `.benchmark` application ID suffix, and `com.metrolist.*` packages/root names. Published `Donnify.apk` is the `standardBenchmark` build and installs as `com.metrolist.music.benchmark`; renaming it breaks updates.
- Keep the updater pointed at Donnify: `UPDATE_REPOSITORY = "donnn67/Donnify"` in `shared/src/commonMain/kotlin/com/metrolist/shared/update/LatestRelease.kt` and asset `Donnify.apk` in `androidApp/src/main/kotlin/com/metrolist/android/update/AppUpdateManager.kt`.
- `appVersion` lives in `gradle.properties`; do not bump it unless release work is explicitly authorized. CI overrides `-PappVersion` and sets versionCode via `-PdonnifyBuild`; local builds fall back to versionCode 156.
- `androidApp` has `standard` and `foss` flavors. `fossRelease` ships without Sentry, the in-app updater or install permissions and is the only enabled `foss` variant; do not break that variant wiring.
- `metroproto` is an upstream schema submodule: do not modify it here. InnerTubeX is an external dependency; `settings.gradle.kts` supports `-PuseLocalInnerTubeX` (sibling `../innertubex`) or `-PuseMavenLocalInnerTubeX`, which are mutually exclusive.
- Treat most upstream docs and the root `Makefile` with care: `iosApp`, flatpak/AUR/packaging files were deleted, and docs reference workflows (`ci.yml`, `pr-ai-disclosure.yml`, `verify-repository-checks.yml`) that are not in `.github/workflows`. Trust module build scripts, `.github/workflows/donn3.yml`, `README.md`, and [strings.md](docs/strings.md). [development.md](docs/development.md) and [checks.md](docs/checks.md) still contain a useful code map and platform checks alongside stale iOS/packaging steps.

### Module map

| Module | Work here for |
| --- | --- |
| `androidApp` | Android UI, lifecycle, playback, widgets, and Donnify Android features. |
| `shared` | Reusable logic/UI in `commonMain`, JVM/SABR in `jvmSharedMain`, Android in `androidMain`, desktop/skiko/FFmpeg in `desktopMain`, and retained iOS sources in `iosMain`. |
| `desktopApp` | Desktop UI and integration; desktop Kotlin is in `src/jvmMain/kotlin/`, resources in `src/desktopMain/resources/`. |
| `listenTogetherProto` | JVM protobuf generation; shared Listen Together models/codecs live in `shared`. |
| `metroproto` | Upstream protobuf schema submodule. Do not modify. |
| `opusDecoder` | Vendored Media3/libopus JNI decoder; `buildOpusJni` builds ARM ABIs only. |

### Fork-specific code

- Glass UI lives in `shared/src/commonMain/kotlin/com/metrolist/shared/ui/navigation/Glass.kt` even though its package is `com.metrolist.shared.ui.glass`. `Modifier.glass` and `glassLens` honor `Settings.liquidGlass`, performance flags, and `PowerSaver.reduceEffects`; `glassPanel` intentionally always blurs. `glassSource` belongs only on main screen content, and blur paths keep null-effect/zero-size guards. Android home-screen glass widgets use a separate Canvas renderer under `androidApp/.../widget/Glass*`.
- `androidApp/.../ui/DonnifyDefaults.kt` applies Donnify defaults once via `Settings.donnifyDefaultsApplied`; do not reapply it over later user choices.
- Streak/profile features are Android-only: `androidApp/.../ui/screens/ProfileAnalytics.kt` (streak and recovery limits), `Achievements.kt`, `StreakShare.kt`, `androidApp/.../streak/StreakReminderWorker.kt`, and `widget/StreakWidgetReceiver.kt` with `widget/GlassWidgets.kt`. Existing tests cover reminder timing and achievement rules.
- Battery-saver suppression uses `PowerSaver.reduceEffects` (`shared`/`androidApp/.../ui/PowerSaverEffect.kt`) to temporarily disable blur/lens/ambient work without changing saved settings; preserve that behavior when adding glass or motion.

## Rejected features

Do not propose or implement these additions:

- Other streaming services as music-playback backends.
- Google Play Store publication or distribution support.
- Comment sections.
- YouTube Shorts.
- Music alarms.
- New-music notifications.
- Multiple queues.
- Listen Together profile pictures taken directly from local storage without uploading them.
- Tizen TV support.
- A web/browser music client (the root `index.html`/`404.html` are only the landing page).
- Audio visualizers.
- Custom app icons (Donnify ships the default Donnify icon).

Explain this policy and ask for a maintainer decision before coding a rejected feature. Do not delete existing functionality. Playlist imports, artwork and scrobbling are separate from streaming backends.

## Contributions and writing

- Keep each PR to one problem or feature, including affected callers, platforms, strings and docs. Leave unrelated refactors, formatting, dependency updates and opportunistic fixes out. Ask when requirements are unclear; do not invent behavior.
- Before starting and before publishing, check the canonical issue and related PRs, including cross-repository references, for assignments and duplicates. Preserve attribution, provenance and license notices; do not take over assigned work.
- Use Conventional Commits and `<type>/<short-kebab-case-description>` branch names. Never force-push `main`; use `--force-with-lease` on other branches if rewriting history is required. Prefer a PR over direct pushes, and do not merge a draft PR.
- Put issue references in the PR body (`fixes: #<issue>` or `related to: #<issue>`, not the commit subject). Keep PR bodies to a few factual sentences of plain prose; omit filler and invented claims.
- Apply [unslop](skills/unslop/SKILL.md) to issues, PR bodies, comments and commit messages. Every PR body needs a visible `AI usage:` line naming all models that authored or modified code or docs, with versions when known; write `AI usage: No AI was used.` if none.

## Code quality constraints

- **No hardcoded user-facing text.** Add English only to `shared/src/commonMain/composeResources/values/strings.xml` and access it with `stringResource(Res.string.<key>)` or `pluralStringResource(...)`. Fork additions under `androidApp` follow the same rule; do not copy existing hardcoded-label code.
- **Never hardcode locale/country defaults or supported-language lists.** When `contentLanguage` or `contentCountry` is `SYSTEM`, use the JVM system locale; otherwise use the selected code. Derive bundled languages from `composeResources/values*/` directories. Never silently fall back to English.
- **Never edit locale catalogs manually.** Only `values/strings.xml` is edited by contributors; translators maintain `values-*/strings.xml` through Weblate. Never add, remove, rename, reorder or copy keys in locale catalogs, except when resolving a Weblate merge as described in [strings.md](docs/strings.md). Do not add translation side tables. Desktop/shared use `com.metrolist.shared.generated.resources.Res`; Android's `generateAndroidStrings` scans source references and generates only the keys it references, failing on missing base keys.
- **Compose string escaping:** use plain apostrophes and single `%` signs; Android-only `\'` and `%%` render literally. For formatting plus a literal percent sign, pass the percent sign as a separate indexed argument.
- **No inline fully qualified class names.** Import classes and use the short name. Define preference keys in `PreferenceKeys.kt` and access them through `Settings.shared.<name>`.
- **Read connected code first.** Reuse existing components and patterns; fix shared causes in shared code. Match surrounding style and comment only non-obvious reasons.
- **Standard player seek bars** must use the stock Material 3 `Slider`; never restyle its thumb/track or dimensions. Passing the player palette through `colors` is the only allowed customization.
- **Android resources:** use `stringResource()`, `colorResource()` and `painterResource()` instead of looking them up through `LocalContext.current`; use `LocalResources.current` for direct access. Add `ExperimentalMaterial3Api`/`ExperimentalMaterial3ExpressiveApi` opt-ins where needed.
- **Desktop Home** must exclude library/local-only sections and `FEmusic_library*` browse IDs; personalized API recommendation sections and Speed Dial are allowed.
- **Listen Together:** keep the upstream schema, JVM generation, shared models and both codecs synchronized, including `PortableMessageCodec`; follow [listen-together.md](docs/listen-together.md#protocol). Do not replace shared models with generated JVM types.

## Tests

Tests are kept deliberately small and CI runs only `:androidApp:testStandardDebugUnitTest`. Add or extend tests only when a silent regression would lose user data, break an external contract, or change Donnify calculation rules that types/review cannot catch:

- Parsers/decoders checked against recorded or reduced fixtures: InnerTube responses, lyrics formats, XML and media containers.
- Database migrations, backup, restore and imports.
- Credential/secret storage, crypto, and Listen Together, Device Connect and cast codecs/protocols.
- Reflection-free server suites in `shared/build.gradle.kts`, opt-in live/LAN probes, and existing streak/achievement/reminder logic tests.

Never add tests that cover view models, UI state, navigation, menus, motion, layout, timing, haptics or polling; mirror the implementation; pin constants/defaults/strings or source text; or exist only to raise coverage. Extend the existing test beside the code instead of adding a new suite for one fix. Do not add or maintain coded UI tests. If a pre-existing test outside these categories breaks because of your change, delete it rather than repairing it.

## Verify and report

- Build affected code and run relevant checks before review; fix failures you introduce and report unrelated blockers without widening scope.
- Format changed Kotlin with `./gradlew :androidApp:ktlintFormat` (or the affected module's `ktlintFormat`). Documentation-only edits need link checks and `git diff --check`, not an app rebuild.
- There are no automatic PR checks in this fork; verify locally and do not claim CI coverage that does not exist. Live YouTube and LAN tests are opt-in and never run in CI.
- Review the final diff for unrelated changes, debug code and secrets. Report the actual commands, results and unverified behavior; never invent verification.
