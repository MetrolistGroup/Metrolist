# Desktop Native Image

## Targets

The native build uses Serial GC, `-Os`, a 16 MiB initial heap, 8 MiB caps on the young generation and retained free heap (`MaxNewSize`, `MaxHeapFree`), and a maximum heap of 25% of physical RAM through GraalVM's [`MaximumHeapSizePercent`](https://www.graalvm.org/jdk25/reference-manual/native-image/optimizations-and-performance/MemoryManagement/#serial-garbage-collector). A fixed 384 MiB ceiling exhausted the heap in reported Windows crashes. It compiles with `-march=compatibility`, because GraalVM's default x86-64-v3 target exits on CPUs without AVX2, FMA or BMI2 and its default ARM target excludes Raspberry Pi 4 class cores.

GraalVM downloads and SHA-256 hashes are pinned in [graalvm-pins.json](../scripts/graalvm-pins.json), from [Oracle's release metadata](https://www.oracle.com/a/tech/docs/graalvm-25.0.5.1.json). Builder overrides must meet the pinned Java update level. Install the pinned builder with `scripts/desktop-native-image/toolchain.py` and pass its location with `--graalvm` or `GRAALVM_HOME`. Keep it on disk, not under a RAM-backed `/tmp`.

| Target | Package | Shipped in |
| --- | --- | --- |
| Linux x64 | Native app directory and AppImage | Stable releases and nightlies |
| Windows x64 | `Metrolist.exe` and portable ZIP | Stable releases and nightlies |
| Linux ARM64 | Native app directory and AppImage | Dispatch only; releases ship JVM |
| macOS ARM64 | Ad-hoc signed `.app` in a ZIP | Dispatch only; releases ship JVM |
| Windows ARM64 | JVM only | No GraalVM build exists for Windows AArch64 |
| macOS Intel | JVM only | Oracle GraalVM 25 dropped macOS x64 |

The packager names outputs `metrolist-desktop-native-<platform>-<version>`; stable and nightly publication rename them to the JVM asset names. Native Windows keeps `Metrolist.exe`, the portable install-manifest schema and the `resources/windows` login-helper layout, so the Windows installer handles it unchanged. To return releases to JVM x64 packages, revert the release workflow change that added the native jobs as a whole; the manager, publish and cleanup jobs depend on them.

Crash reporting follows the JVM build. `SentryManager` treats the native image as a packaged application, the image bundles `sentry-debug-meta.properties`, and the strict smoke initializes Sentry with a placeholder DSN, checks the bundle ID and serializes an event through an in-memory transport. On Windows it also reads the registry through the JNA calls the update manager handoff uses. The native path validates Windows launcher/helper/DLL architecture and helper checksums. Linux packages require ELF64 libraries and executables with the target machine type. macOS packages require ARM64 Mach-O libraries and executables, including loose sidecars under `Contents/Resources`.

Linux's PipeWire output and device list use the existing JNA binding path. Linux reachability metadata registers the library proxy and every concrete PipeWire callback. It also registers absent-library resource probes so a host without libpipewire can reach Java Sound fallback under strict missing-registration checks. No libpipewire or SPA library is bundled. Verify playback and fallback in both JVM and native AppImages; startup smoke alone does not exercise this sink.

## Build locally

The opt-in Gradle init script adds native entry points for that invocation only, exports the original dependency JARs and copies the platform's bundled native files. ProGuard output cannot be used, because it removes OkHttp's build feature.

Linux x64 example; on Linux ARM64 pass `--platform linux-arm64` to the packager.

```sh
export WORK="$HOME/metrolist-native"         # absolute path on disk for inputs, image and packages
export GRAALVM_HOME=/path/to/pinned/graalvm  # installed with toolchain.py
JAVA_TOOL_OPTIONS=-Djava.awt.headless=true ./gradlew \
  -I scripts/desktop-native-image/prepare.init.gradle \
  -PnativeExperimentDir="$WORK" \
  :desktopApp:prepareNativeImage :desktopApp:compileKotlinJvm \
  --no-configuration-cache --no-build-cache
python3 scripts/desktop-native-image/native_image.py --work "$WORK" --graalvm "$GRAALVM_HOME"
python3 scripts/desktop-native-image/package.py \
  --image "$WORK/image" --platform linux-x64 --output "$WORK/packages"
```

On Linux the builder holds `/tmp/metrolist-gradle.lock` and runs in a 16 GiB systemd user scope with 2 GiB swap. Native Image gets a 12 GiB heap, four processors and two compiler threads. `--dedicated-host` removes these limits for machines that run nothing else; CI uses it. Arguments go through a file, which also avoids the Windows command-line length limit. A failed build keeps the last good image.

For Windows, build `metro-wv2-helper` for `win-x64` first so the prepare task can copy it, then run the prepare task on a Windows x64 host and pass `--platform windows-x64` to the builder and packager. GraalVM needs Visual Studio 2022 17.6 or newer with C++ and the Windows SDK; see the [GraalVM Windows guide](https://www.graalvm.org/jdk25/getting-started/windows/). The executable uses the GUI subsystem and `mainCRTStartup`.

For macOS, run the prepare task on Apple Silicon with Xcode command-line tools and pass `--platform macos-arm64` and `--graalvm`. The builder strips other platforms' natives from classpath JARs, compiles the [Nucleus-derived C stubs](../scripts/desktop-native-image/macos-awt.c) with `clang`, and registers a macOS-only [startup feature](../scripts/desktop-native-image/java/macos/MacosAwtFeature.java) that points `java.library.path` at the executable directory and initializes the bundled `libjava.dylib`. Both `clang` and Native Image receive `MACOSX_DEPLOYMENT_TARGET`, read from the GraalVM AWT dylib unless set. Packaging copies the AWT and JDK dylibs into `Contents/MacOS`, adds an `@executable_path/.` rpath, signs nested code first and runs `codesign --verify --deep --strict`. There is no Developer ID signing or notarization, so Gatekeeper asks for approval on downloaded copies.

The macOS package ships the JDK's `lib/fontconfig.properties.src` as `Contents/Resources/fontconfig.properties`, and the startup feature points `sun.awt.fontconfig` at it. Do not pass the binary `.bfc` file: JDK 25's [FontConfiguration](https://github.com/openjdk/jdk/blob/jdk-25%2B36/src/java.desktop/share/classes/sun/awt/FontConfiguration.java#L158-L207) parses an explicit path as properties, which fails in `getInitELC`.

## CI, metadata and caches

Native input preparation uses the same [minimal FFmpeg JAR](build-performance.md#ffmpeg-cache) as JVM packages. Run `build-desktop-native.yml` manually with one target; the reusable workflow also serves release tags and the nightly and rejects pull requests. Each build runs on its target OS and architecture. Release native jobs run the strict launch smoke; nightlies skip it. Each job keeps a `desktop-native-<platform>-evidence` artifact for four days.

The toolchain cache holds only the original GraalVM archives, rechecked by SHA-256 on every restore. Images, profiles, traces and compiled outputs are never cached. Native jobs build without the Gradle build cache and never persist configuration caches, so generated credentials cannot enter a cache. Only the Windows x64 job saves its Gradle home.

Every native build scans jars and class directories on its classpath for Kotlin serialization bytecode in `com.metrolist.**`. The builder writes `serialization-config/reachability-metadata.json` under the work directory and adds it to `-H:ConfigurationFileDirectories`. It registers model types, companion fields and generated `serializer` methods, including generic overloads, object instances and the generated serializer singleton fallback. Field and method enumeration supports objects and named companions. Runtime annotations retain the enum and polymorphic lookup paths. The scanner never loads application classes and writes no absolute paths into metadata. These registrations cover signed-in request and response models even when the tracing agent only ran as a guest. Lookup follows [Platform.kt in kotlinx.serialization 1.13.0](https://github.com/Kotlin/kotlinx.serialization/blob/v1.13.0/core/jvmMain/src/kotlinx/serialization/internal/Platform.kt), the version on the native classpath.

The scan also writes `metrolist-serialization-types.tsv`. A native-only backend probe resolves every listed type through `serializerOrNull(KType)` and `serializer(KType)` and round-trips JSON tree types. Run it without an account or network:

```sh
<executable> -XX:MissingRegistrationReportingMode=Exit -Djava.awt.headless=true -Dmetrolist.native.backendSmoke=true
```

The probe also checks fonts, audio, FFmpeg and platform libraries. It does not test signed-in synchronization.

Windows loads pinned Nucleus Windows, AWT, font, graphics and JNA/COM metadata alongside Skiko's Direct3D entries. Wry metadata is adapted to the app's current `io.github.kdroidfilter` namespace, with class names checked against `wrywebview:1.0.0-beta-02`. Metrolist's own window procedures, User32 interface, MENUITEMINFO, JNA's callback exception handler and the JDK's DirectSound mixer/control types have additional Windows metadata. Windows DLL resources and JavaCPP's platform natives are retained. Manual Windows tester builds with an interactive desktop merge a JVM startup trace before compilation. Release tags, [Windows test signing](releasing.md#windows-test-signing) and runners without a desktop use the checked-in and build-generated metadata without that extra trace. Every target includes its platform metadata in both supported and experiment builds so native shortcut capture has the same registrations.

## Registrations that are easy to break

- ProGuard removes OkHttp's `OkHttpFeature`, so the builder uses the original JARs and dependency metadata registers the feature.
- Graal fails with `unexpected non-null predecessor in new successor (... MonitorExit)` on Kotlin monitor blocks in `SongLikeState.refreshLikesFromRemote` and `YouTubePlaybackReporter.consume`. Those two paths use atomicfu `ReentrantLock.withLock` instead; do not turn them back into monitor blocks. [Graal issue 12694](https://github.com/oracle/graal/issues/12694) reports a similar error.
- Keep the generated `libjava` and `libjvm` shims. Copying full JVM libraries over them breaks loading.
- Application metadata includes `composeResources/**`, the `composeResources` directory itself, which the desktop language list enumerates, and all ICU data.
- The JDK clipboard code resolves `java.rmi.MarshalledObject` reflectively. Without its registered constructor and `get` method, the first paste fails on every platform.
- Windows metadata registers the JDK 25 Direct3D device callbacks, which enter Java through JNI, and `BasicOptionPaneUI.loadActionMap`, which Swing calls when Compose opens its error dialog.
- AWT's native code looks up Java classes, methods and fields by name through JNI. A missing one appears only when its window message arrives, so startup traces and the smoke never report it. Windows metadata registers the lookups for minimizing, dragging over the window, display removal, system color changes and a clipboard that another program holds open. Linux metadata registers the X input method callbacks that deliver dead keys and IME text. After a JDK update, compare the names in the JDK's `src/java.desktop/<platform>/native` with the metadata.
- JNA reads `TYPE_MAPPER` and `STRUCTURE_ALIGNMENT` from the interface that encloses a structure. Of the jna-platform interfaces, only `ShellAPI` declares them. Without its registered fields, maximizing the window skips the inset and auto-hide taskbar handling.
- Every `java.awt.Component` constructor looks up `coalesceEvents` on its subclass reflectively. Application metadata registers the anonymous components Nucleus builds for synthetic key, scroll and drop events; a new one in a Nucleus update shows up as a missing-registration warning on the first key press, scroll or drop.
- JNA reads `OPTIONS`, `TYPE_MAPPER`, `STRUCTURE_ALIGNMENT` and `STRING_ENCODING` from every callback class it converts. Linux metadata registers the libsecret backend callback as a lambda type, because Kotlin compiles `BackendCallback { ... }` to a hidden class.
- Linux metadata registers the D-Bus interfaces and `ISocketProvider` service used by the XDG Desktop Portal, plus the Swing `JFileChooser` fallback resources. Automated smoke runs do not open file dialogs, so test **Settings > Backup & import** with a working portal, on native Wayland and with `DBUS_SESSION_BUS_ADDRESS=unix:path=/nonexistent-metrolist-portal-test`. Do not unset the variable for the last case, because the D-Bus client then reads `$HOME/.dbus/session-bus`.

The tracing agent's output and the Nucleus-derived metadata live under [the experiment resources](../scripts/desktop-native-image/resources/META-INF/native-image/com.metrolist/desktop-experiment/); the [provenance file](../scripts/desktop-native-image/resources/META-INF/native-image/com.metrolist/desktop-experiment/nucleus/README.md) lists the upstream sources.

## Test and inspect

Native executables warn on a missing registration and fall back as the JVM would, because a trace cannot cover every locale's resources. The smoke runner keeps warning mode so every missing registration reaches the logs, then fails on any of them; exit mode would lose the report in the buffered logger. It runs with `-Duser.language=fr` so localized JDK resources are covered. Windows service runners have no desktop, so they run the strict backend probe instead of the GUI smoke.

```sh
xvfb-run -a -s '-screen 0 1440x1000x24' \
  python3 scripts/desktop_smoke.py <native.AppImage> --native --output "$WORK/evidence/smoke"
python3 -m unittest discover -s scripts/desktop-native-image -p 'test_*.py'
python3 scripts/test_desktop_smoke.py
python3 scripts/test_build_appimage.py
```

One native-only substitution replaces `configureDesktopJvmErrorFile`. Native Image has neither HotSpot's `ErrorFile` option nor `_JAVA_OPTIONS` processing, so the JVM AppImage relaunch check otherwise loops. The substitution opens a per-process `native_err_pid*.log` under the same XDG state log directory and redirects native stderr there. It uses GraalVM's bundled C interop SDK and platform C functions, with wide paths on Windows. It changes no JVM source, crash-log setup or restart command. Ordinary application exceptions keep the existing app logger and crash-report flow. Native VM-fatal logs use a native format, so tester reports must include `native_err_pid*.log`; automatic import of those files as HotSpot reports is not claimed.

To diagnose a hang, start the native executable with `METROLIST_NATIVE_THREAD_DUMP_SECONDS=<n>`. After n seconds it writes every Java thread's stack to its `native_err_pid*.log`, since Native Image has no `jstack`.

The startup smoke does not open a login window, play audio or exercise GPU output. Check WebView login, SQLite persistence, FFmpeg playback, audio and desktop integrations on real hardware before shipping a new native target.
