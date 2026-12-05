# Dependency updates

The November 29, 2026 audit checked the version catalog, hardcoded Gradle dependencies, native build tools, Windows login helper and GitHub Actions against upstream release metadata. Stable dependencies keep their stable release channel. Dependencies already on alpha, beta, release-candidate or development releases advance within those channels when all required artifacts remain compatible.

## Retained versions

- Kotlin and the Compose compiler stay on **2.4.21**, the [latest stable Kotlin release](https://kotlinlang.org/docs/releases.html). Kotlin 2.5 previews change common-source incremental compilation and can fail ABI edits with `EXPECT_ACTUAL_IR_MISMATCH`. See [build performance](build-performance.md#local-edit-regression-in-kotlin-25).
- Nucleus modules stay together on **3.0.0-dev-202611222143**. This is the latest version published for every module the desktop app uses. Newer media-control, launcher, share and dark-mode artifacts exist, but [nucleus.decorated-window-tao](https://repo.maven.apache.org/maven2/dev/nucleusframework/nucleus.decorated-window-tao/maven-metadata.xml) has no matching newer release. Upgrading only part of the family can mix incompatible core runtimes.
- Compose WebView stays on **io.github.kdroidfilter:composewebview:1.0.0-beta-02**. Its replacement, [dev.nucleusframework:composewebview:1.0.3](https://github.com/NucleusFramework/ComposeNativeWebview/blob/v1.0.3/README.md), changes Kotlin packages, removes Wry and requires Tao windows. Metrolist still uses Swing windows outside native Wayland, along with Wry source builds and Native Image metadata. Migrate those callers and verify login on each desktop platform before changing coordinates.
- FFmpeg stays on **8.1.2-1.5.14**, the [latest published JavaCPP preset](https://repo.maven.apache.org/maven2/org/bytedeco/ffmpeg/maven-metadata.xml). [Upstream FFmpeg 9.1](https://ffmpeg.org/download.html#releases) needs matching generated JNI bindings. Windows ARM64 keeps its checksum-pinned FFmpeg 8.1 build and JNI libraries generated from the same JavaCPP 1.5.14 preset classes. Do not replace those native libraries with a different FFmpeg major version independently.
- The vendored libopus revision stays on **a8b2545eec71e0f53ecead2d583e7b6baa42684d**. It already includes commits after the latest stable [v1.6.1](https://github.com/xiph/opus/releases/tag/v1.6.1). A move to another development revision needs decoder validation rather than an automatic version bump.

The former Media3 hold for Android 17 media controls is obsolete. [Issue #4404](https://github.com/MetrolistGroup/Metrolist/issues/4404) is closed, and the catalog now uses 1.12.0-rc01. Check notification controls and playback on Android after Media3 changes.

## Upstream limitations

Android uses the Compose alpha BOM to align its framework modules. Navigation3 1.3.0-alpha05 brings Compose 1.14 alpha components; mixing those with the older Foundation module caused `NoSuchFieldError: isTrackpadPanHoverFixEnabled` during touch input. Keep the BOM on the shared Android API dependency so application callers receive the same constraints.

Nucleus's Tao runtime also references two optional partial-redraw hooks that its Gradle plugin can add to Compose. Metrolist uses stock Compose. The [pinned runtime](https://repo.maven.apache.org/maven2/dev/nucleusframework/nucleus.decorated-window-tao/3.0.0-dev-202611222143/nucleus.decorated-window-tao-3.0.0-dev-202611222143-sources.jar) catches `LinkageError` when these hooks are absent and falls back to full repaint. The [desktop ProGuard rules](../desktopApp/proguard-rules.pro) allow only those two absent hook classes so release packaging can use that fallback.

Navigation3 1.3.0-alpha05 still performs the unchecked z-index lookup behind `NavDisplayZIndexFallback`. Keep that transform until an upstream release fixes it. See [navigation](development.md#navigation).

Compose Material 3 1.13.0-rc01 still omits measured scroll limits from its public `CarouselState`. Desktop carousel arrows read the internal pager to hide correctly at both edges. Foundation also treats precise Windows wheel events as ordinary wheel events, so `DesktopScrollConfig` overrides its internal scroll configuration. Kotlin warns about the required `INVISIBLE_REFERENCE` suppressions. Remove these accesses when Compose exposes suitable public APIs or fixes the upstream behavior.

Kotlin 2.4.21 still registers the plain `KotlinNativeBundleArtifactsTypes` enum during native-target configuration. Gradle warns that this will fail with Gradle 10. The [upstream fix requires Kotlin 2.5](https://github.com/gradle/gradle/issues/39685), so the warning remains while Kotlin stays on its stable release. Do not suppress it or move to Gradle 10 before that fix is available in a compatible stable compiler.

The current ktlint engine embeds a Kotlin compiler that uses `sun.misc.Unsafe`. Java 25 reports that deprecated access during lint. JVM tests and packaged desktop runtimes already permit their dependencies' Unsafe access explicitly; the build tool warning remains visible.

## SSH tunnel

The remote API's public link uses [mwiede's JSch fork](https://github.com/mwiede/jsch) (**2.28.9**, pure Java, no dependencies, no kotlin-reflect) in `jvmSharedMain`. JSch loads its algorithms by class name, so Android and desktop ProGuard rules keep `com.jcraft.jsch.**`. The tunnel configuration names only algorithms that Android's JCA provides on every API level (RSA host key with `rsa-sha2-256`, finite-field Diffie-Hellman, AES-CTR, HMAC-SHA-256), because Ed25519 and X25519 need API 33. See [remote-api.md](remote-api.md#public-link-for-chatgpt).

## Cast TLS

The current Cast sender accepts self-signed TLS certificates on the selected LAN connection without authenticating the receiver. Android lint reports two `TrustAllX509TrustManager` warnings for this shared code. These warnings remain visible. Receiver authentication needs a separate Cast protocol change and receiver testing.
