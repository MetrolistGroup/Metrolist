# Build performance

## Release verification gate

A version-only bump and its release metadata skip automatic platform verification. Before any packaging or staging, the release gate checks the equivalent source revision. It accepts only successful GitHub Actions check runs from the expected main-branch workflows, including the actual verification jobs. Missing, failed, pending and skipped required checks block the release. The gate retries transient API failures twice. Workflow display names do not affect it; renaming a workflow file requires updating the tested `CHECKS` mapping in `.github/scripts/release_verification.py`. See [releasing](releasing.md#reuse-verification) for recovery.

Release callers pass `run-verification: false` only after the gate passes. `-Pmetrolist.verifyPackaging=false` then drops verification-only Gradle dependencies from the task graph. Manual package builds keep all verification.

| Work skipped in release packaging | Where it runs |
| --- | --- |
| Desktop JVM tests and Windows login-completion tests | Linux desktop verification and manual Windows packages |
| Packaged launch smoke tests | Manual Linux, Windows and macOS packages |
| iOS simulator backend tests | iOS verification and manual IPA builds |
| Windows manager tests and payload installation | `build-desktop.yml` with `windows-manager=true` |
| Shared JAR integrity checks | Linux verification; manual packaging also checks final distributables |

Packaging jobs always keep the macOS architecture inspection, APK signature checks, archive existence and version checks, provenance, Sentry uploads, staging and publication. The stable x64 and ARM64 Windows manager installers build after their portable packages, which they install during verification.

## Caches

Blacksmith routes the upstream `actions/cache` and Gradle setup requests to its [colocated cache](https://docs.blacksmith.sh/blacksmith-caching/dependencies-actions). Keep the pinned upstream actions; no cache fork, extra cache step or sticky disk is needed. Preserve these rules when changing workflows:

- Stable apps use the declared version. Only nightly builds append the first seven commit characters as version metadata.
- The [setup-jdk action](../.github/actions/setup-jdk/action.yml) downloads each JDK 25 archive from its release URL, checks its SHA-256 and caches it from main. It does not query api.adoptium.net. New Java updates are not picked up automatically: change the URL and checksum together, along with `gradle/gradle-daemon-jvm.properties`, `scripts/deps.sh` and the Flatpak manifest.
- Give each distinct task graph its own `prepare-ci-gradle` cache scope. Android debug and release, and iOS tests and packaging, must not overwrite each other's caches.
- Do not persist the configuration cache for builds that read credentials during configuration, including Android debug and iOS jobs. Release Android and desktop packaging use `--no-configuration-cache` to avoid serializing secrets into a cache entry.
- Pull requests may restore caches but must not save them. Keep native cache keys specific to runner architecture, OS and toolchain. iOS caches `~/.konan` separately for tests and packaging, with a dependency fingerprint so changed dependencies can save an updated cache. Fallback restores must keep the full OS, architecture, Kotlin, Xcode and task-graph prefix. Releases reuse verified tests through the gate; manual IPA builds run tests and packaging. Windows caches NuGet packages by SDK and project dependencies. Rust toolchain caches include the pinned version, OS and architecture. Linux WebView compilation keys include the actual distribution and native library versions.
- Runtime task caching fingerprints the full packaging JDK, OS, host architecture, module options and CDS JVM flags. Do not cache a jlink output using only a Java major version. Manual packaging runs the integrity checks after restoration. Gated releases set `metrolist.verifyPackaging=false`; Linux x64 verification runs `:shared:verifyDesktopJarIntegrity`, which checks compiled classes, retained glyphmind licenses and retired romanization assets in the shared JAR. It does not run `:desktopApp:verifyReleaseDistributableJars` against a release package.
- Release Android skips `lintVitalStandardRelease` with `-x` because debug verification already runs lint. Do not replace this with `checkReleaseBuilds = false`, which unregisters the task.
- Measure cache changes on hosted runners with a cold run and repeated warm runs. Local timings do not show CI speedups.

Room's schema argument is an `InputDirectory` with relative path sensitivity, following the [Room schema export example](https://developer.android.com/training/data-storage/room/migrating-db-versions#export-schemas), so KSP does not treat the checkout's absolute path as an input. Compare every file under `shared/schemas` after generation. Android string catalogs and shared Compose accessors are cacheable Gradle tasks.

Gradle setup restores dependencies and the local task cache, including WebView outputs. Configuration-cache keys include the runner, cache scope, a configuration fingerprint and the commit SHA; restores fall back only within the same fingerprint. Compiled Windows helper outputs are not cached.

Compose disables jlink caching because it does not declare the JDK tools as inputs, so the runtime task supplies the fingerprint described above. Do not substitute timestamps or credentials to get cache hits.

[Sticky disks](https://docs.blacksmith.sh/blacksmith-caching/dependencies-sticky-disks) are not used because they allow PR writes unless dashboard branch protection is enabled, which workflow code cannot enforce.

## FFmpeg cache

The [desktop-ffmpeg action](../.github/actions/desktop-ffmpeg/action.yml) restores a minimal FFmpeg JAR for Linux x64/ARM64, Windows x64/ARM64 or macOS x64/ARM64. Its Actions cache key contains the runner OS and architecture, the compiler identity (Apple clang on macOS, the Visual Studio version on Windows; Linux uses the container image pinned in `config.json`), the JavaCPP platform and `hashFiles` over `scripts/ffmpeg/**`, the action and the Linux audio-library verifier. It uses the repository's pinned `actions/cache` v6. Blacksmith runners route that action to Blacksmith's cache backend automatically. Sticky disks are Linux-only and are not used.

Every desktop CI and packaging job runs the action before Gradle. A miss installs the platform toolchain, builds FFmpeg and runs the existing ABI, component and JNI probes, then saves the JAR, checksums and exact source bundle unless the run is a pull request. A hit skips the toolchain installers and build. The action exports the absolute JAR path as `METROLIST_FFMPEG_JAR`; Gradle repackages that file and fails if it is missing. A CI desktop task without that variable fails with an instruction to run the action. Local and source builds outside CI, including AUR and Flatpak recipes, use Bytedeco's Maven FFmpeg by default. Windows ARM64 keeps its existing BtbN/JNI source-build path.

[build-ffmpeg-cache.yml](../.github/workflows/build-ffmpeg-cache.yml) warms all six platforms after changes to the build inputs on main, weekly, or by manual dispatch. The weekly restore refreshes cache access before eviction; a missing entry rebuilds. All jobs use `contents: read` and create no releases or tags.

[GitHub cache scoping](https://docs.github.com/en/actions/reference/workflows-and-actions/dependency-caching#restrictions-for-accessing-a-cache) limits caches written by PR runs to that PR's merge ref. Main and tag builds can read main's caches and cannot read PR caches. Pull request runs restore main's entries but never save, so a recipe change rebuilds FFmpeg in each PR run until it merges and the warmer saves it on main. A branch dispatch warms only that branch's cache. The cache never contains credentials or app outputs. Cache eviction can cause any job to rebuild, so packaging does not depend on a warmer finishing first.

[config.json](../scripts/ffmpeg/config.json) pins FFmpeg 8.1.4, zlib 1.4, OpenSSL 4.1.1, every source archive and the original Bytedeco `8.1.2-1.5.14` JNI JARs by SHA-256. The 8.1.4 source patch preserves the preset's library ABI. The configuration starts with `--disable-everything` and keeps shared libraries and the API entry points imported by the preset JNI. It disables programs, documentation and all devices. Windows ARM64 generates JNI against the same reduced FFmpeg headers; other targets reuse the preset's JNI. A cold macOS x64 build on Apple Silicon cross-compiles with Clang and Meson and runs its x64 JNI probe through Rosetta. Linux builds use a digest-pinned Ubuntu 22.04 container to retain the upstream glibc 2.35 floor. The build rejects any higher per-library glibc requirement or Linux `DT_NEEDED` entry absent from the same upstream library, checks every JNI FFmpeg import against the reduced libraries' exports with `nm` or LLVM's COFF tools, and loads all seven JNI libraries in a Java probe. That probe also checks the required decoders, download muxers, AAC encoder and audio filters. Each binary has a checksum and a bundle containing its exact source archives and build recipes.

Windows uses the OS SChannel TLS backend; Linux and macOS use static OpenSSL. Windows builds use MSYS2 make and Bash with MSVC. Windows ARM64 builds dav1d with its supported clang-cl backend and keeps MSVC for FFmpeg and JNI. Linux x64 retains the upstream libva/libva-drm/libdrm bundle; ARM64 keeps those host dependencies. The removed audio-device and Broadcom/MMAL components bring no bundled libraries. The build also verifies that each classifier bundles exactly the remaining upstream support libraries.

ZIP entries have fixed timestamps, permissions and ordering. The cache keeps each binary beside its SHA-256 file and exact source bundle. The checked-in recipe pins the upstream source archives for license and source access.

The retained components follow `FFmpegFrameGrabber`, `VideoPlayer`, `AudioTempoProcessor` and `AudioDownloadTranscoder`:

| Use | Components |
| --- | --- |
| YouTube and cached streams | Matroska/WebM, MOV/MP4/M4A, Ogg, HLS and MPEG-TS demuxers; file, pipe, HTTP, HTTPS, TCP, TLS, crypto and data protocols. UDP supplies the helper symbols required by FFmpeg 8.1.2's TLS backends. Custom AVIO remains part of libavformat's public API. |
| Audio and local containers | Opus, AAC, Vorbis, MP3/MP2, FLAC, ALAC, PCM and ADPCM variants, WavPack, APE, TTA, TAK, Windows Media Audio, AMR, AC3/EAC3, DTS, TrueHD/MLP and DSD. WAV, AIFF, ASF and the corresponding standalone audio demuxers remain enabled. The exact parser and demuxer lists are in the configuration. |
| Video and animated covers | H.264, HEVC, VP8, VP9, AV1 with static dav1d, MPEG-1/2/4, MJPEG, PNG/APNG, GIF, WebP, BMP and raw video; swscale remains enabled. Linux retains VAAPI and CUDA/NVDEC, with VDPAU/Xlib disabled to match the upstream dependency set; Windows retains D3D11VA and DXVA2; macOS retains VideoToolbox. |
| Audio processing | swresample, atempo, asetrate, aresample and aformat. FFmpeg always includes its public abuffer/abuffersink sources and sinks. |
| Downloads | Ogg/Opus and M4A/AAC stream copy through the Ogg and ipod/MP4 muxers; the native AAC encoder for fallback transcoding. Other encoders and muxers are disabled. |

To update FFmpeg, change `shared/build.gradle.kts` and `config.json` together when the preset changes. A source-only patch update requires an explicit reviewed pair in `build.py check`; the current exception is source 8.1.4 with preset 8.1.2-1.5.14. Refresh source/JNI URLs and SHA-256 values, keep the library majors compatible, and review the component lists against their callers. Changes to the hashed inputs select a new cache automatically. Push the inputs to main or dispatch `gh workflow run build-ffmpeg-cache.yml --ref <branch>`, then repeat the run to verify all six platforms hit the cache.

After an FFmpeg update, test the packages on every platform, including Native Image and Windows ARM64, with YouTube audio and video, tempo and pitch, local formats and tagged downloads. The JNI probe does not test playback.

## Runners

Android release packaging uses 8 vCPUs for compilation and R8; debug verification uses 4. Linux packaging uses 4 vCPUs on x64 and 8 on ARM64. Windows x64 packaging uses 4. Windows ARM64 packages natively on GitHub's `windows-11-arm` runner; the `WINDOWS_ARM64_RUNNER` repository variable selects a larger native runner. macOS packaging and iOS use 6, with bounded iOS workers. iOS release links the device framework in its own step before Xcode packaging; the simulator and device frameworks target different architectures and cannot share a link.

## Blacksmith scheduling

Scheduled Nightly jobs and the monthly [AI model update](ai-translation-models.md) opt into [Flex scheduling](https://docs.blacksmith.sh/blacksmith-runners/flex-scheduling). The reusable build workflows default to standard scheduling, so PR checks, stable releases and manual builds keep on-demand runners. Each queued Flex job can take up to 24 hours to start; the workflow's dependent stages can extend the total wait beyond a day.

Use [right-sizing](https://docs.blacksmith.sh/blacksmith-runners/rightsizing) metrics before changing runner sizes. Review the last seven days with `blacksmith jobs diagnose rightsize --org MetrolistGroup --repo MetrolistGroup/Metrolist --since 7d --objective cost`. Keep runner sizes when no safe downsizing is recommended. Speed recommendations can increase cost and need a separate decision. New Apple nightly jobs need their own run history before right-sizing them.

## Native Image runners

Native jobs run for nightlies, stable releases and manual dispatch, never for PRs. Linux x64, Linux ARM64 and Windows x64 use 8 vCPUs; macOS ARM64 uses the 6-vCPU Apple Silicon tier. CI passes `--dedicated-host` to the builder, so Native Image uses every processor and [up to 85% of system memory](https://www.graalvm.org/jdk25/reference-manual/native-image/overview/BuildOutput/#glossary-build-resources). Its peak RSS on these runners is 11 to 17 GiB. On Linux, the Gradle daemon and Native Image also request transparent huge pages, which Ubuntu grants only on request.

Blacksmith assigns AMD EPYC or Intel Xeon hosts to the same Linux label, and the same commit can take 30% longer on EPYC. Compare `user_cpu_seconds` in the evidence artifact and the host's `lscpu` model before crediting a change with a speedup.

The job compiles the desktop code in a [background step](https://docs.github.com/en/actions/reference/workflows-and-actions/workflow-syntax#jobsjob_idstepsbackground) while later steps install GraalVM, system packages and the Windows login helper. On Linux ARM64 the WebView toolchain is installed first, because the compilation builds the WebView library. `prepareNativeImage` then reuses those outputs in the same Gradle daemon, and `./gradlew --stop` frees its memory before Native Image starts. Do not run two composite actions that share a nested action, such as `generate-icons` and `desktop-ffmpeg`, in the background at once: both download the nested action to the same path, and the runner fails with a missing `action.yml`.

The workflow caches checksum-verified GraalVM archives. No other job on main saves Windows x64 Gradle dependencies, so that native job saves its own Gradle home; the other platforms restore theirs read-only. The build passes `--no-build-cache`, which keeps compiled outputs with generated credentials out of the saved Gradle home. Keep that flag. Images, traces and profiles are never cached. See [Native Image](desktop-native-image.md).

## macOS x64 packaging on Apple Silicon

The x64 DMG job defaults to `blacksmith-6vcpu-macos-15`, the same Apple Silicon runner as the arm64 job. Gradle, Kotlin compilation and ProGuard use the runner's native JDK. The job passes `-Pmetrolist.desktop.arch=x86_64` to select x64 SQLite, FFmpeg, JNA, WebView and Skiko natives, and `-Pmetrolist.desktop.javaHome=<x64 JDK>` to select the packaging JDK. Compose's [application `javaHome`](https://kotlinlang.org/docs/multiplatform/compose-native-distribution.html#specifying-jdk-version) supplies jlink, jpackage and the bundled runtime, which run under Rosetta. The build validates the packaging JDK's architecture instead of requiring an x64 Gradle JVM.

Compose filters Skiko natives by the daemon's architecture. For macOS packages built on another architecture, the task that trims release JARs selects Skiko's target libraries and checksums, preserves metadata and prefixes the JAR name with `metrolist-` so Compose packages those natives intact.

Gradle User Home cache keys include the runner OS, runner architecture and job matrix. The x64 job uses strict matching so it never restores the arm64 job's cache from the same host architecture. Its configuration-cache scope is `desktop-macos-x64`, with persistence disabled.

CI mounts the final x64 DMG read-only and runs `file` and `lipo -archs` on its launcher, bundled `libjvm.dylib`, every loose `.dylib`/`.jnilib` and every such library inside packaged JARs. The launcher, runtime and loose libraries must contain only x86_64. A JAR may keep an arm64 native in an explicit architecture folder only when the same JAR contains the matching x64 path and that counterpart passes verification.

`PatchDmgAppearanceTask` applies the background, Finder layout and volume icon in one mounted image. It keeps the UDRW and ULMO formats, detach retries and mount-retention behavior.

Set the repository variable `MACOS_X64_USE_INTEL_RUNNER=true` to package x64 releases on `macos-15-intel`. The reusable workflow also accepts `x64-use-intel-runner`. [Manual desktop verification](desktop.md#macos-package-verification) offers the same fallback without publishing.

## Local edit regression in Kotlin 2.5

The build uses Kotlin and the Compose compiler 2.5.0. Kotlin 2.5 [disables](https://github.com/JetBrains/kotlin/blob/v2.5.0/libraries/tools/kotlin-gradle-plugin/src/common/kotlin/org/jetbrains/kotlin/gradle/plugin/PropertiesProvider.kt#L639-L650) `kotlin.jvm.enableIncrementalCompilationOfCommonSources` by default, so a `commonMain` edit can report `Incremental compilation might be incorrect (KT-62686)` and rebuild all shared sources. Enabling that option failed common ABI edits with `EXPECT_ACTUAL_IR_MISMATCH` during preview testing. Keep the safe default until incremental ABI changes have been verified with a fixed compiler.

`gradle.properties` does not set the internal property because KGP reports its use. Do not disable `kotlin.internal.jvm.enableKmpClasspathMetadataForIncrementalCompilation`; [Kotlin PR 7638](https://github.com/JetBrains/kotlin/pull/7638) explains why common fragments need that metadata. Fresh CI checkouts compile non-incrementally. Clean `:shared` if a local build misbehaves after changing an expect/actual pair.

Room 3 requires KSP with Kotlin code generation ([Room 3 release notes](https://developer.android.com/jetpack/androidx/releases/room3#3.0.3)). [KSP2](https://github.com/google/ksp/blob/2.3.15/docs/ksp2.md) runs separately from the Kotlin compiler. Room KSP runs only in shared production source sets; `androidApp` does not apply KSP.

Kotlin's [release-cache options](https://kotlinlang.org/docs/native-improving-compilation-time.html#enable-caches-for-release-binaries) compile each dependency once into `~/.konan` and give up optimization across module boundaries. Kotlin 2.5.0 needs both `kotlin.native.binary.enableReleaseBinaryCache=true` and `kotlin.internal.native.enableReleaseBinaryCache=true`. Without the second one, every iOS release link optimizes the whole program again. The second one is an internal property, so Gradle prints a warning about it; check that it still exists when updating Kotlin. CI keeps these caches in its Kotlin/Native cache. A new Kotlin or Xcode version starts without them, so the first iOS build after one takes about twice as long.

## JVM compilation and daemon tuning

- `gradle.properties` and the CI Gradle workflows reserve 512 MB of JIT code cache (`-XX:ReservedCodeCacheSize=512m`) so in-process Kotlin, KSP, R8 and lint do not fill HotSpot's 240 MB default code cache and trigger repeated code-cache full GCs.
- `gradle.properties` enables `org.gradle.configuration-cache.parallel=true` to parallelize configuration-cache serialization and loading.
- `shared`, `androidApp` and `desktopApp` disable Compose trace markers (`includeTraceMarkers = false`) while keeping source information enabled for stack trace mapping.
- `generateResourceAccessorsForCommonMain` packs `(catalogIndex, offset, size)` resource triples into ASCII VLQ string literals and delegates through shared `lazyString` and `lazyPlurals` helpers instead of emitting one `by lazy { ... }` lambda and integer vararg list per resource.
- `shared` and `androidApp` detect non-empty locale string catalogs with a streaming StAX reader instead of DOM-parsing every `strings.xml` during configuration, and `desktopApp` skips resolving its packaging JDK toolchain on Android-only builds.
- Do not enable Kotlin's `-Xbackend-threads` greater than 1 on Kotlin 2.5.0: `org.jetbrains.kotlin.codegen.inline.InlineCache` stores class bytes in an unsynchronized `SLRUMap` and throws `ArrayIndexOutOfBoundsException` during concurrent inline code generation.
