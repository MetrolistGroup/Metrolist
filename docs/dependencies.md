# Dependency updates

The December 7, 2026 audit checked the version catalog, hardcoded Gradle dependencies, native build tools, Windows login helper and GitHub Actions against upstream release metadata. Stable dependencies keep their stable release channel. Dependencies already on preview or development releases can advance to newer previews when their callers remain compatible.

Kotlin and the Compose compiler now use [2.5.0 stable](https://kotlinlang.org/docs/releases.html), and Compose Multiplatform uses [1.13.0 final](https://github.com/JetBrains/compose-multiplatform/releases/tag/v1.13.0). KSP, Lifecycle, Navigation3, AndroidX Media, Car App Library, Sentry and the Gradle wrapper also advance to their current compatible releases. InnerTubeX's pinned commit has the same source tree as upstream main at the audit date.

Nucleus modules now share version 3.0.4. The former `nucleus.decorated-window-tao` artifact is `nucleus.window-runtime`, and ComposeNativeTray becomes `nucleus.tray`. The [migration guide](https://nucleusframework.dev/md/en/migrate/from-2.x.md) retains the window Kotlin packages. The tray uses its new package, and packaging checks require its renamed native libraries. Swing windows remain independent of the Tao runtime.

The native FFmpeg build advances to 8.1.4 with zlib 1.4, OpenSSL 4.1.1 and Meson 1.12.1. Its source archives stay checksum-pinned. FFmpeg 8.1.4 retains the library ABI used by the 8.1.2 JavaCPP preset; the build permits that specific pair and keeps the existing symbol, JNI and platform checks. On Linux, where FFmpeg links OpenSSL, the JNI probe reads the existing AAC fixture through a loopback HTTPS server with certificate verification enabled.

## Android Compose versions

Android declares Animation, Foundation, Material ripple, Material 3, Runtime and UI individually in the catalog and exports them from the shared Android source set. Each family has its own version. The framework modules use 1.14.0-alpha02 and Material 3 uses 1.6.0-alpha02. Their Gradle metadata aligns related artifacts within each family, such as UI text and graphics or runtime saveable, without a BOM.

Keep Foundation compatible with the UI version selected by Navigation3. Mixing the newer UI module with older Foundation caused `NoSuchFieldError: isTrackpadPanHoverFixEnabled` during touch input. Check Android's resolved runtime dependencies and exercise scrolling after changing these versions.

## Retained versions

- Compose WebView stays on **io.github.kdroidfilter:composewebview:1.0.0-beta-02**. Its maintained replacement is **dev.nucleusframework:nucleus.webview:3.0.4**. The [migration guide](https://nucleusframework.dev/md/en/migrate/from-compose-native-webview.md) requires Tao-hosted views and provides no Swing host. Metrolist still uses Swing windows outside native Wayland, along with Wry source builds and Native Image metadata. Migrating requires replacing those hosts and verifying login on each desktop platform.
- FFmpeg bindings stay on **8.1.2-1.5.14**, the [latest published JavaCPP preset](https://repo.maven.apache.org/maven2/org/bytedeco/ffmpeg/maven-metadata.xml). [Upstream FFmpeg 9.1](https://ffmpeg.org/download.html#releases) needs matching generated JNI bindings. Ordinary Maven builds still use the preset's 8.1.2 natives; CI builds use the compatible 8.1.4 source patch. macOS distributions require the locally built Sonoma-compatible FFmpeg JAR rather than the Maven natives. The Windows ARM64 fallback uses a checksum-pinned 8.1.4 build and JNI libraries generated from the same JavaCPP 1.5.14 preset classes. Do not change FFmpeg library majors independently of the bindings.
- The vendored libopus revision stays on **a8b2545eec71e0f53ecead2d583e7b6baa42684d**. It already includes commits after the latest stable [v1.6.1](https://github.com/xiph/opus/releases/tag/v1.6.1). Its CMake package version is pinned to the revision's `1.6.1-85-ga8b2545e` description so shallow clones produce the same version without relying on local tags. Update that version when changing the submodule revision. A move to another development revision needs decoder validation rather than an automatic version bump.

The former Media3 hold for Android 17 media controls is obsolete. [Issue #4404](https://github.com/MetrolistGroup/Metrolist/issues/4404) is closed, and the catalog now uses 1.12.0-rc01. Check notification controls and playback on Android after Media3 changes.

## Upstream limitations

Nucleus Tray 3.0.4's composable icon overloads query the native theme detector without catching load failures on Windows or KDE. The static tray icon retains the file-based overload with a scoped deprecation annotation until upstream provides a safe replacement. Native Image explicitly includes both PNG and Windows ICO resources.

Nucleus's Tao runtime also references two optional partial-redraw hooks that its Gradle plugin can add to Compose. Metrolist uses stock Compose. The [pinned runtime](https://repo.maven.apache.org/maven2/dev/nucleusframework/nucleus.window-runtime/3.0.4/nucleus.window-runtime-3.0.4-sources.jar) catches `LinkageError` when these hooks are absent and falls back to full repaint. The [desktop ProGuard rules](../desktopApp/proguard-rules.pro) allow only those two absent hook classes so release packaging can use that fallback.

Navigation3 1.3.0-alpha06 still performs the unchecked z-index lookup behind `NavDisplayZIndexFallback`. Keep that transform until an upstream release fixes it. See [navigation](development.md#navigation).

Compose Material 3 1.13.0 still omits measured scroll limits from its public `CarouselState`. Desktop carousel arrows read the internal pager to hide correctly at both edges. Foundation also treats precise Windows wheel events as ordinary wheel events, so `DesktopScrollConfig` overrides its internal scroll configuration. Kotlin warns about the required `INVISIBLE_REFERENCE` suppressions. Remove these accesses when Compose exposes suitable public APIs or fixes the upstream behavior.

The iOS settings host also needs Compose's internal resource environment to apply the selected app language. Its scoped `INVISIBLE_REFERENCE` warning remains until that environment has a public override API.

Kotlin 2.5 includes the [fix for Gradle's `KotlinNativeBundleArtifactsTypes` deprecation](https://github.com/gradle/gradle/issues/39685). The build keeps Kotlin 2.5's safe default for common-source incremental compilation. See [build performance](build-performance.md#local-edit-regression-in-kotlin-25).

Kotlin 2.5's unused-result diagnostics use explicit unnamed locals where validation, cleanup or callbacks intentionally discard a result. The native compiler JVM permits the native access required by cinterop. Android SDK setup and Opus toolchain installation use the [Android CLI](https://developer.android.com/tools/agents/android-cli/commands/sdk.md.txt) instead of deprecated `sdkmanager` calls.

Gradle's problem summary threshold is raised from 15 to 1,000 per problem type so compiler warnings remain visible during upgrades.

Car App Library 1.9 still requires `MediaSessionCompat.Token` in `MediaPlaybackManager.registerMediaPlaybackToken`. AndroidX Media 1.8 deprecates that type without providing a replacement accepted by this Car App API. The service retains the compatibility token with scoped deprecation annotations so templated Android Auto controls keep working.

The current ktlint engine embeds a Kotlin compiler that uses `sun.misc.Unsafe`. Java 25 reports that deprecated access during lint. JVM tests and packaged desktop runtimes already permit their dependencies' Unsafe access explicitly; the build tool warning remains visible.

## Cast TLS

The current Cast sender accepts self-signed TLS certificates on the selected LAN connection without authenticating the receiver. Android lint reports two `TrustAllX509TrustManager` warnings for this shared code. These warnings remain visible. Receiver authentication needs a separate Cast protocol change and receiver testing.
