# Dependency updates

Stable dependencies stay on their stable release channel. Dependencies already on preview releases can move to newer previews when their callers stay compatible. Versions live in `gradle/libs.versions.toml`; this page records only holds, workarounds and upstream limitations.

Nucleus 3 renamed `nucleus.decorated-window-tao` to `nucleus.window-runtime` and ComposeNativeTray to `nucleus.tray`; packaging checks expect the tray's renamed native libraries. Swing windows stay independent of the Tao runtime.

## Android Compose versions

Android declares Animation, Foundation, Material ripple, Material 3, Runtime and UI individually in the catalog and exports them from the shared Android source set. Each family has its own version. The framework modules use 1.14.0-alpha03 and Material 3 uses 1.6.0-alpha03. Their Gradle metadata aligns related artifacts within each family, such as UI text and graphics or runtime saveable, without a BOM.

Keep Foundation compatible with the UI version selected by Navigation3. Mixing the newer UI module with older Foundation caused `NoSuchFieldError: isTrackpadPanHoverFixEnabled` during touch input. Check Android's resolved runtime dependencies and exercise scrolling after changing these versions.

## Retained versions

- The libopus build uses CMake **4.1.2**, the newest Linux package in [F-Droid's signed SDK list](https://raw.githubusercontent.com/f-droid/android-sdk-transparency-log/master/signed/checksums.json). Update the app and F-Droid recipe together once both SDK managers carry the new version.
- Compose WebView stays on **io.github.kdroidfilter:composewebview:1.0.0-beta-02**. Its maintained replacement is **dev.nucleusframework:nucleus.webview:3.0.12**. The [migration guide](https://nucleusframework.dev/md/en/migrate/from-compose-native-webview.md) requires Tao-hosted views and provides no Swing host. Metrolist still uses Swing windows outside native Wayland, along with Wry source builds and Native Image metadata. Migrating requires replacing those hosts and verifying login on each desktop platform.
- FFmpeg bindings stay on **8.1.2-1.5.14**, the [latest published JavaCPP preset](https://repo.maven.apache.org/maven2/org/bytedeco/ffmpeg/maven-metadata.xml). [Upstream FFmpeg 9.1](https://ffmpeg.org/download.html#releases) needs matching generated JNI bindings. Ordinary Maven builds still use the preset's 8.1.2 natives; CI builds use the compatible 8.1.4 source patch. The Windows ARM64 fallback uses a checksum-pinned 8.1.4 build and JNI libraries generated from the same JavaCPP 1.5.14 preset classes. Do not change FFmpeg library majors independently of the bindings.
- NVIDIA codec headers stay on [13.0.19](https://github.com/FFmpeg/nv-codec-headers/blob/n13.0.19.0/README) for driver 570 support. [13.1.15](https://github.com/FFmpeg/nv-codec-headers/blob/n13.1.15.0/README) requires driver 610 or newer.
- The vendored libopus revision stays on **a8b2545eec71e0f53ecead2d583e7b6baa42684d**. It already includes commits after the latest stable [v1.6.1](https://github.com/xiph/opus/releases/tag/v1.6.1). Its CMake package version is pinned to the revision's `1.6.1-85-ga8b2545e` description so shallow clones produce the same version without relying on local tags. Update that version when changing the submodule revision. The app ships the library's BSD notice as `files/licenses/opus/LICENSE`, a copy of the submodule's `COPYING`. A move to another development revision needs decoder validation rather than an automatic version bump.

## Upstream limitations

The composable icon overloads in Nucleus Tray query the native theme detector without catching load failures on Windows or KDE. The static tray icon retains the file-based overload with a scoped deprecation annotation until upstream provides a safe replacement. Native Image explicitly includes both PNG and Windows ICO resources.

Nucleus's Tao runtime also references two optional partial-redraw hooks that its Gradle plugin can add to Compose. Metrolist uses stock Compose. The [pinned runtime](https://repo.maven.apache.org/maven2/dev/nucleusframework/nucleus.window-runtime/3.0.12/nucleus.window-runtime-3.0.12-sources.jar) catches `LinkageError` when these hooks are absent and falls back to full repaint. The [desktop ProGuard rules](../desktopApp/proguard-rules.pro) allow only those two absent hook classes so release packaging can use that fallback.

Navigation3 1.3.0-alpha07 still performs the unchecked z-index lookup behind `NavDisplayZIndexFallback`. Keep that transform until an upstream release fixes it. `androidApp/build.gradle.kts` rewrites `NavDisplay` so a scene without a recorded z-index animates as z-index 0; without it, navigation crashes with `There is no key AnimatedSceneKey`.

Compose Material 3 1.13.0 still omits measured scroll limits from its public `CarouselState`. Desktop carousel arrows read the internal pager to hide correctly at both edges. `DesktopScrollConfig.kt` wraps Foundation's internal scroll configuration to animate wheel notches, tell them from touchpads and use a fixed line height on Windows. Kotlin warns about the required `INVISIBLE_REFERENCE` suppressions. Remove these accesses when Compose exposes suitable public APIs.

`LinuxPortalStartup` replaces Compose's internal `getResourceEnvironment` on Linux, because the default one makes a blocking [portal call through Skiko](https://github.com/JetBrains/skiko/blob/master/skiko/skiko-platform/src/awtMain/cpp/linux/theme.cc). Remove it when Compose Resources stops reading the system theme for each lookup.

The iOS settings host also needs Compose's internal resource environment to apply the selected app language. Its scoped `INVISIBLE_REFERENCE` warning remains until that environment has a public override API.

Kotlin 2.5 includes the [fix for Gradle's `KotlinNativeBundleArtifactsTypes` deprecation](https://github.com/gradle/gradle/issues/39685). The build keeps Kotlin 2.5's safe default for common-source incremental compilation. See [build performance](build-performance.md#local-edit-regression-in-kotlin-25).

Kotlin 2.5's unused-result diagnostics use explicit unnamed locals where validation, cleanup or callbacks intentionally discard a result. The native compiler JVM permits the native access required by cinterop. Android SDK setup and Opus toolchain installation use the [Android CLI](https://developer.android.com/tools/agents/android-cli/commands/sdk.md.txt) instead of deprecated `sdkmanager` calls.

Gradle's problem summary threshold is raised from 15 to 1,000 per problem type so compiler warnings remain visible during upgrades.

Car App Library 1.9 still requires `MediaSessionCompat.Token` in `MediaPlaybackManager.registerMediaPlaybackToken`. AndroidX Media 1.8 deprecates that type without providing a replacement accepted by this Car App API. The service retains the compatibility token with scoped deprecation annotations so templated Android Auto controls keep working.

The current ktlint engine embeds a Kotlin compiler that uses `sun.misc.Unsafe`. Java 25 reports that deprecated access during lint. JVM tests and packaged desktop runtimes already permit their dependencies' Unsafe access explicitly; the build tool warning remains visible.

## Cast TLS

The current Cast sender accepts self-signed TLS certificates on the selected LAN connection without authenticating the receiver. Android lint reports two `TrustAllX509TrustManager` warnings for this shared code. These warnings remain visible. Receiver authentication needs a separate Cast protocol change and receiver testing.

## Discord Rich Presence

Metrolist implements OAuth2 with PKCE and Gateway v10 in shared Kotlin. The [Social SDK 1.11.25943 release notes](https://discord.com/developers/docs/social-sdk/release_notes.html) and [activity definitions](https://discord.com/developers/docs/social-sdk/classdiscordpp_1_1Activity.html) describe the reference client. Metrolist ships no native Discord library. Check the [Gateway activity fields](https://docs.discord.com/developers/events/gateway-events#activity-object) when updating the Kotlin payload.

Discord documents `openid` and `sdk.social_layer_presence` as [Social SDK scopes](https://docs.discord.com/developers/discord-social-sdk/core-concepts/oauth2-scopes). Its public documentation does not confirm that a custom client can use the resulting bearer token directly on the Gateway or the `external-assets` endpoint. Account enforcement risk remains unresolved.

Metrolist links song details to YouTube Music and uses the stream URL field only for streaming. Buttons accept HTTP and HTTPS links without credentials. Artwork registration accepts HTTPS links on the same image hosts as Listen Together.
