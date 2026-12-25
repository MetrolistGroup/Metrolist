# Checks and CI

Run the commands for each platform your change affects. Changes to common code need Android, desktop and iOS checks. iOS compilation and rendering need macOS.

## Platform checks

```bash
# Android
./gradlew :androidApp:assembleStandardDebug :androidApp:lintStandardDebug :androidApp:testStandardDebugUnitTest :shared:testAndroidHostTest :androidApp:ktlintCheck

# Desktop and shared
./gradlew :desktopApp:build :shared:desktopTest :shared:ktlintCheck :listenTogetherProto:ktlintCheck

# Shared iOS tests, on macOS with Xcode
./gradlew :shared:iosSimulatorArm64Test
```

Run debug checks separately from release packaging. Shared `BuildConfig.DEBUG` depends on the requested task names, so adding a release task disables logging that some backend tests expect.

`:desktopApp:build` runs desktop ktlint and backend tests, but not shared tests. `:shared:desktopTest` also runs `:shared:testServerWithoutReflection`, which owns the embedded-server suites. Select one of them with `:shared:testServerWithoutReflection --tests <suite>`. See [kotlin-reflect.md](kotlin-reflect.md).

Android lint uses `androidApp/lint-baseline.xml`. Lint cannot see every shared Compose resource accessor, so it disables `MissingTranslation`, `MissingQuantity`, `PluralsCandidate` and `UnusedResources`.

`make ios-test` parses the Swift host sources with the iOS Simulator SDK on macOS. Live YouTube tests are opt-in and never run in CI; see [InnerTube live tests](innertube.md#live-tests). The test policy is in [AGENTS.md](../AGENTS.md#tests).

## Repository scripts

The CI selection job runs the repository checks on every PR and scheduled run, including docs-only changes. The list is the `Check scripts and hooks` step in [ci.yml](../.github/workflows/ci.yml); run the same commands locally after changing scripts, hooks, translations or workflows, plus `actionlint`.

Other script tests run in their own jobs or not at all:

| Command | Where it runs |
| --- | --- |
| `python3 scripts/test_generate_android_strings.py` | Android debug CI |
| `python3 -m unittest discover -s scripts -p 'test_collect_android_apks.py'` | Android debug CI |
| `python3 scripts/test_desktop_smoke.py`, `python3 scripts/test_dmg_packaging.py` | Desktop verification |
| `python3 scripts/test_generate_material_symbols.py`, `python3 scripts/test_find_unused_strings.py` | Not in CI |

The isolated Gradle tests (`test_generate_android_strings.py`, `test_dmg_packaging.py`) accept `GRADLE` to choose the Gradle command. Dispatch `verify-repository-checks.yml` to parse the Flatpak manifest and dry-run its Makefile targets.

The escape check rejects Android-only `\'` and `%%`, which Compose renders literally. Crowdin and catalog pruning are in [strings.md](strings.md).

## Hooks

Enable both hooks with `./scripts/setup-hooks.sh` in each checkout. Python 3 must be on `PATH`.

`pre-commit` runs `git diff --cached --check`, then validates staged `shared/src/commonMain/composeResources/values*/strings.xml` files from the index. It rejects malformed XML and Android-only escapes. It never formats, stages or discards work.

`commit-msg` requires a Conventional Commit subject: `<type>[optional scope][!]: <description>`, with no trailing period. Allowed types are `feat`, `fix`, `docs`, `style`, `refactor`, `perf`, `test`, `build`, `ci`, `chore` and `revert`. It also rejects `fixup!`, `squash!`, `amend!` and plain merge or revert subjects.

## Packaging failures

Build tasks run their integrity checks automatically, except gated release packaging, which sets `metrolist.verifyPackaging=false` and relies on the [release gate](build-performance.md#release-verification-gate). When one fails, read its diagnostic instead of bypassing it:

- Android string generation rejects referenced keys missing from the shared catalog. APK verification requires the Compose `strings.commonMain.cvr` asset and the [Mix notices](../shared/src/commonMain/composeResources/files/licenses/beatweave/NOTICE.md).
- Desktop checks require compiled application classes, readable JARs, the target platform's natives and the Java 25 runtime with its CDS archive and launcher options. They reject QuickJS, reflection and pinyin dependencies. See [desktop.md](desktop.md) and [kotlin-reflect.md](kotlin-reflect.md).
- `:shared:verifyDesktopJarIntegrity` checks the shared desktop JAR for retired romanization assets and bundled licenses, including [glyphmind](romanization.md) and BeatWeave. `:desktopApp:verifyReleaseDistributableJars` checks the final packaged JARs. The native backend smoke test checks the Mix model and notices inside the executable.

## Desktop smoke test

Manual packaging jobs run `scripts/desktop_smoke.py` against the final AppImage, extracted Windows ZIP or mounted DMG. Stable releases run it only for the x64 Native Image packages; JVM release packages skip it, and PR verification never runs it. It uses temporary XDG directories, completes onboarding, disables Sentry and enables detailed logging. Linux runs under Xvfb with software rendering. After 45 seconds it takes a screenshot and requests shutdown. Early exit, HotSpot reports, fatal or uncaught exceptions, native linkage errors and failed shutdown fail the step; ordinary network errors do not. Windows packaging runners have no interactive desktop, so the GUI launch is skipped there with a warning.

Each JVM package launch uploads a `desktop-smoke-<platform>-<arch>` artifact with the screenshot, logs and result. Native Image smoke output goes into the `desktop-native-<platform>-evidence` artifact instead. The job log also contains the screenshot as base64, because uploads fail when the artifact quota is full:

```bash
sed -n '/BEGIN SCREENSHOT/,/END SCREENSHOT/p' job.log | sed '1d;$d' | base64 -d > shot.jpg
```

The smoke test does not exercise playback or every lazily loaded native library.

## CI

[ci.yml](../.github/workflows/ci.yml) runs on PRs, daily at 02:00 UTC on main and on manual dispatch. Pushes to main start no CI. Draft PRs skip CI until they are ready for review. New runs cancel unfinished runs for the same PR or branch.

`.github/scripts/ci_paths.py` owns the path rules. Common production code and Compose resources select Android, desktop and iOS. Common tests and JVM shared sources select Android and desktop. Platform source sets select their platform. Gradle scripts, catalogs, wrapper files, shared actions, release workflows, unknown paths and unreadable diffs select every platform. Docs-only changes stop after the repository checks.

Android runs ktlint, lint and unit tests, and PRs also assemble the debug APK. Desktop runs Linux x64 ktlint, shared and desktop tests and integrity checks. iOS runs Swift validation and simulator tests on macOS. PRs run iOS only for iOS, Apple, build-input or iOS workflow changes, because macOS minutes cost about ten times Linux minutes; common-code changes get iOS coverage from the daily and release runs.

ARM64 desktop, Windows JVM packaging, Arch builds, Flatpak validation and packaged launch checks run only through manual workflows or releases. Dispatch `build-desktop.yml`, `verify-aur-package.yml` or `verify-repository-checks.yml` when you change their inputs. Run `python3 -m unittest discover -s .github/tests` and `actionlint` after workflow edits.

Runner sizes, Blacksmith scheduling, cache rules and the release gate are in [build-performance.md](build-performance.md).

## PR AI disclosure

The [disclosure workflow](../.github/workflows/pr-ai-disclosure.yml) uses `pull_request_target` so it can comment on PRs from forks. It reads PR text through the GitHub API. Never check out or run contributor code in this workflow.

GitHub [blocks this event by default](https://docs.github.com/en/actions/reference/security/securely-using-pull_request_target#default-policy-for-pull_request_target) in public repositories. If a run reports `startup_failure` before any job starts, check the run annotations. The repository's `PR AI disclosure` Actions policy allows only `pull_request_target` for `.github/workflows/pr-ai-disclosure.yml`. Update the policy path if you rename the file.
