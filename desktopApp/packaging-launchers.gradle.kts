import groovy.json.JsonOutput
import org.gradle.api.tasks.bundling.Zip
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneOffset

val appVersion = providers.gradleProperty("appVersion").get()
val linuxAppId = extra["linuxAppId"] as String
val linuxAppName = if (linuxAppId.endsWith(".nightly")) "Metrolist (nightly)" else "Metrolist"

// Metrolist Manager installs a portable ZIP only when this matches its own architecture.
val windowsManifestArchitecture =
    providers.gradleProperty("metrolist.desktop.arch").orElse(System.getProperty("os.arch")).get().lowercase().let {
        if (it.contains("aarch64") || it.contains("arm64")) "aarch64" else "x86_64"
    }

tasks.register("createAppImageLocal") {
    group = "distribution"
    description = "Creates an AppImage using local appimagetool (downloads it if missing)."
    notCompatibleWithConfigurationCache("This task launches appimagetool directly and is intentionally untracked for local packaging runs.")
    dependsOn("packageReleaseAppImage", "patchLinuxLauncher")

    val toolsDir = rootProject.file("tools")
    val appImageTool = rootProject.file("tools/appimagetool.AppImage")
    val packageAppDir = file("${layout.buildDirectory.get()}/compose/binaries/main-release/app/Metrolist")
    val appDir = file("${layout.buildDirectory.get()}/appimage/Metrolist.AppDir")
    val outFile = rootProject.file("dist/Metrolist.AppImage")
    val updateInformation = providers.environmentVariable("METROLIST_APPIMAGE_UPDATE_INFORMATION").orNull

    doFirst {
        toolsDir.mkdirs()

        if (!appImageTool.exists()) {
            throw GradleException(
                "tools/appimagetool.AppImage not found. Run ./scripts/build_appimage.sh to download it, or place appimagetool.AppImage in tools/",
            )
        }

        if (!packageAppDir.isDirectory) {
            throw GradleException("Release application directory not found at ${packageAppDir.absolutePath}")
        }
        appDir.deleteRecursively()
        if (!packageAppDir.copyRecursively(appDir, overwrite = true)) {
            throw GradleException("Failed to create the AppImage staging directory")
        }
        packageAppDir
            .walkTopDown()
            .filter { it.isFile && it.canExecute() }
            .forEach { source -> File(appDir, source.relativeTo(packageAppDir).path).setExecutable(true, false) }

        // Compose desktop files can omit the AudioVideo category.
        // AppStream validation requires the desktop file and metainfo to be named after the component ID.
        val desktopFile = file("${appDir.absolutePath}/usr/share/applications/$linuxAppId.desktop")
        desktopFile.parentFile.mkdirs()
        desktopFile.writeText(
            """
[Desktop Entry]
Type=Application
Name=$linuxAppName
Exec=Metrolist %u
Icon=Metrolist
StartupWMClass=$linuxAppId
Comment=Metrolist music client
Categories=AudioVideo;Player;
Terminal=false
MimeType=x-scheme-handler/metrolist;x-scheme-handler/metrolist-auth;
            """.trimIndent(),
        )
        Files.createSymbolicLink(
            file("${appDir.absolutePath}/$linuxAppId.desktop").toPath(),
            File("usr/share/applications/$linuxAppId.desktop").toPath(),
        )
        val metainfoFile = file("${appDir.absolutePath}/usr/share/metainfo/$linuxAppId.metainfo.xml")
        metainfoFile.parentFile.mkdirs()
        metainfoFile.writeText(
            rootProject
                .file("flatpak/com.metrolist.desktop.metainfo.xml")
                .readText()
                .replace("com.metrolist.desktop", linuxAppId)
                .replace("<name>Metrolist</name>", "<name>$linuxAppName</name>")
                .replace("@VERSION@", appVersion)
                .replace("@DATE@", LocalDate.now(ZoneOffset.UTC).toString()),
        )

        val appRunFile = file("${appDir.absolutePath}/AppRun")
        rootProject.file("scripts/linux-appimage-apprun.sh").copyTo(appRunFile, overwrite = true)
        appRunFile.setExecutable(true, false)

        val appIconFile = file("${appDir.absolutePath}/Metrolist.png")
        val sourceIcon = file("src/desktopMain/resources/logo.png")
        if (!sourceIcon.exists()) {
            throw GradleException("Missing AppImage icon source at ${sourceIcon.absolutePath}")
        }
        sourceIcon.copyTo(appIconFile, overwrite = true)

        // Playback timing requires resources at $APPDIR/resources.
        val resourcesLink = file("${appDir.absolutePath}/resources")
        if (!resourcesLink.exists()) {
            Files.createSymbolicLink(
                resourcesLink.toPath(),
                File("lib/app/resources").toPath(),
            )
        }
        outFile.parentFile.mkdirs()
    }

    doLast {
        val updateArguments =
            updateInformation?.takeIf { it.isNotBlank() }?.let { listOf("--updateinformation", it) }.orEmpty()
        val processBuilder =
            ProcessBuilder(
                listOf(
                    appImageTool.absolutePath,
                    "--appimage-extract-and-run",
                    // appimagetool derives the metainfo name by rewriting ".desktop" inside the ID, so its lookup never matches.
                    "--no-appstream",
                    "--comp",
                    "zstd",
                    "--mksquashfs-opt",
                    "-b",
                    "--mksquashfs-opt",
                    "1048576",
                    "--mksquashfs-opt",
                    "-Xcompression-level",
                    "--mksquashfs-opt",
                    "19",
                ) + updateArguments + listOf(appDir.absolutePath, outFile.absolutePath),
            )
        // appimagetool writes its zsync to the working directory.
        processBuilder.directory(outFile.parentFile)
        processBuilder.environment().remove("SOURCE_DATE_EPOCH")
        val process = processBuilder.inheritIO().start()

        val exitCode = process.waitFor()
        if (exitCode != 0) {
            throw GradleException("appimagetool failed with exit code $exitCode")
        }
        // The zsync names the unpublished file; releases regenerate it for the published name.
        File("${outFile.absolutePath}.zsync").delete()

        outFile.setExecutable(true, false)
    }
}

// Skiko caches these environment variables during JNI_OnLoad, before Kotlin can set them.
tasks.register("patchLinuxLauncher") {
    group = "distribution"
    description = "Wraps the native launcher with a shell script that sets Wayland/cursor env vars."
    notCompatibleWithConfigurationCache("File operations are not cached.")
    mustRunAfter(tasks.matching { it.name == "createReleaseDistributable" || it.name == "packageReleaseAppImage" })

    val packageAppDir = file("${layout.buildDirectory.get()}/compose/binaries/main-release/app/Metrolist")
    val linkedRuntimeDirectory = layout.buildDirectory.dir("compose/tmp/main-release/runtime")
    dependsOn("createReleaseRuntimeImage")

    doLast {
        val binDir = packageAppDir.resolve("bin")
        val launcher = binDir.resolve("Metrolist")
        val realBinary = binDir.resolve("Metrolist.bin")
        val libAppDir = packageAppDir.resolve("lib/app")
        val cfgFile = libAppDir.resolve("Metrolist.cfg")
        val newCfgFile = binDir.resolve("Metrolist.bin.cfg")

        fun patchCfgFile(file: File) {
            if (!file.exists()) return
            val lines = file.readLines()
            var classpathReplaced = false
            val patchedLines = mutableListOf<String>()
            for (line in lines) {
                if (line.startsWith("app.classpath=")) {
                    if (!classpathReplaced) {
                        patchedLines.add($$"app.classpath=$APPDIR/*")
                        classpathReplaced = true
                    }
                } else {
                    patchedLines.add(line)
                }
            }
            file.writeText(patchedLines.joinToString("\n") + "\n")
        }

        if (!launcher.exists()) {
            logger.warn("patchLinuxLauncher: ${launcher.absolutePath} not found, skipping.")
            return@doLast
        }
        // AppImage packaging must use the configured runtime instead of linking another one.
        val archivePath = "lib/server/classes_coh.jsa"
        val linkedRuntime = linkedRuntimeDirectory.get().asFile
        val packagedRuntime = packageAppDir.resolve("lib/runtime")
        val baseArchive = linkedRuntime.resolve(archivePath)
        check(baseArchive.isFile && baseArchive.length() > 0) { "Linked runtime is missing its base CDS archive" }
        val packagedArchive = packagedRuntime.resolve(archivePath)
        check(packagedArchive.isFile) { "Packaged runtime is missing its base CDS archive" }
        check(Files.mismatch(linkedRuntime.resolve("lib/modules").toPath(), packagedRuntime.resolve("lib/modules").toPath()) == -1L) {
            "Packaged runtime differs from the configured linked runtime"
        }
        check(Files.mismatch(baseArchive.toPath(), packagedArchive.toPath()) == -1L) {
            "Packaged CDS archive differs from the linked runtime"
        }
        if (!realBinary.exists()) {
            check(launcher.renameTo(realBinary)) { "Could not rename the Linux launcher" }
        }

        if (cfgFile.exists()) {
            patchCfgFile(cfgFile)
            cfgFile.copyTo(newCfgFile, overwrite = true)
            cfgFile.copyTo(libAppDir.resolve("Metrolist.bin.cfg"), overwrite = true)
        } else {
            patchCfgFile(newCfgFile)
            patchCfgFile(libAppDir.resolve("Metrolist.bin.cfg"))
        }

        // Write the wrapper script
        launcher.writeText(
            "#!/bin/sh\n" +
                $$"""
# ── Cursor / rendering env vars ──────────────────────────────────────────────
# Skiko caches these at JNI_OnLoad, so they MUST be set before the JVM starts.

# Wayland support in Skiko
export SKIKO_WAYLAND="${SKIKO_WAYLAND:-1}"

# Embedded GTK login windows are X11 children of AWT windows; use Wayland when X11 is absent or native Wayland is requested.
if [ -n "${WAYLAND_DISPLAY:-}" ] || [ -S "${XDG_RUNTIME_DIR:-}/wayland-0" ]; then has_wayland=1; else has_wayland=0; fi
if [ -z "${GDK_BACKEND:-}" ]; then
    if [ "$has_wayland" = "1" ] && { [ "${METROLIST_USE_WAYLAND:-0}" = "1" ] || [ "${METROLIST_USE_WAKEFIELD:-0}" = "1" ]; }; then
        export GDK_BACKEND=wayland
    elif [ -n "${DISPLAY:-}" ]; then
        export GDK_BACKEND=x11
    elif [ "$has_wayland" = "1" ]; then
        export GDK_BACKEND=wayland
    fi
fi

# Prevent AWT from reparenting (needed for some tiling WMs)
export _JAVA_AWT_WM_NONREPARENTING="${_JAVA_AWT_WM_NONREPARENTING:-1}"

# Under X11, GTK serves tray/theme helpers and software WebViews; skip GTK GLX/LLVM initialization.
if [ "${GDK_BACKEND:-}" = "x11" ] && {
    [ "$has_wayland" = "0" ] ||
        [ "${METROLIST_USE_WAYLAND:-}" = "0" ] ||
        [ "${METROLIST_USE_WAKEFIELD:-}" = "0" ]
}; then
    export GDK_GL="${GDK_GL:-disable}"
fi

# Limit glibc malloc arenas to reduce memory fragmentation
export MALLOC_ARENA_MAX="${MALLOC_ARENA_MAX:-2}"
# Return large freed native buffers to the OS rather than retaining them in malloc arenas.
export MALLOC_MMAP_THRESHOLD_="${MALLOC_MMAP_THRESHOLD_:-131072}"

# ── WebView compatibility (fix black screen / GBM errors) ────────────────────
# WebKitGTK (used by Wry) often fails with GBM errors on certain drivers/Wayland; users can set either to 0.
export WEBKIT_DISABLE_DMABUF_RENDERER="${WEBKIT_DISABLE_DMABUF_RENDERER:-1}"
export WEBKIT_DISABLE_COMPOSITING_MODE="${WEBKIT_DISABLE_COMPOSITING_MODE:-1}"

# ── Cursor theme / size detection ────────────────────────────────────────────
# Skip discovery if the tool or coreutils timeout is unavailable; never block startup indefinitely.
probe_cursor() {
    command -v "$1" >/dev/null 2>&1 || return 1
    command -v timeout >/dev/null 2>&1 || return 1
    timeout --kill-after=1s 2s "$@" 2>/dev/null
}
if [ -z "$XCURSOR_THEME" ]; then
    case "$XDG_CURRENT_DESKTOP:$KDE_FULL_SESSION" in
        *KDE*|*:true)
            CURSOR_THEME="$(probe_cursor kreadconfig6 --file kcminputrc --group Mouse --key cursorTheme ||
                probe_cursor kreadconfig5 --file kcminputrc --group Mouse --key cursorTheme)"
            ;;
        *)
            CURSOR_THEME="$(probe_cursor hyprctl getoption cursor:theme | sed -n 's/.*string: *//p')"
            if [ -z "$CURSOR_THEME" ]; then
                CURSOR_THEME="$(probe_cursor gsettings get org.gnome.desktop.interface cursor-theme | tr -d "'")"
            fi
            ;;
    esac
    if [ -n "$CURSOR_THEME" ]; then
        export XCURSOR_THEME="$CURSOR_THEME"
        export GDK_CURSOR_THEME="$CURSOR_THEME"
    fi
fi

if [ -z "$XCURSOR_SIZE" ]; then
    CURSOR_SIZE="$(probe_cursor xrdb -query | sed -n 's/^Xcursor\.size:[[:space:]]*//p')"
    if ! [ "$CURSOR_SIZE" -gt 0 ] 2>/dev/null; then
        CURSOR_SIZE=""
    fi
    if [ -z "$CURSOR_SIZE" ]; then
        case "$XDG_CURRENT_DESKTOP:$KDE_FULL_SESSION" in
            *KDE*|*:true)
                CURSOR_SIZE="$(probe_cursor kreadconfig6 --file kcminputrc --group Mouse --key cursorSize ||
                    probe_cursor kreadconfig5 --file kcminputrc --group Mouse --key cursorSize)"
                ;;
            *)
                CURSOR_SIZE="$(probe_cursor hyprctl getoption cursor:size | sed -n 's/.*int: *//p')"
                if [ -z "$CURSOR_SIZE" ] && [ -z "$WAYLAND_DISPLAY" ] && [ "$XDG_SESSION_TYPE" != "wayland" ]; then
                    CURSOR_SIZE="$(probe_cursor gsettings get org.gnome.desktop.interface cursor-size)"
                fi
                ;;
        esac
    fi
    if [ -n "$CURSOR_SIZE" ] && [ "$CURSOR_SIZE" -gt 0 ] 2>/dev/null; then
        export XCURSOR_SIZE="$CURSOR_SIZE"
    fi
fi

if [ -n "$XCURSOR_SIZE" ]; then
    export METROLIST_CURSOR_CONFIGURED=1
fi

# Keep archives outside read-only installations, including AppImage mounts and Flatpak's /app.
case "$XDG_CACHE_HOME" in
    /*) METROLIST_CDS_CACHE="$XDG_CACHE_HOME/metrolist" ;;
    *) METROLIST_CDS_CACHE="$HOME/.cache/metrolist" ;;
esac
export METROLIST_CDS_CACHE

case "$XDG_STATE_HOME" in
    /*) METROLIST_LOG_DIR="$XDG_STATE_HOME/metrolist/logs" ;;
    *) METROLIST_LOG_DIR="$HOME/.local/state/metrolist/logs" ;;
esac
METROLIST_JVM_ERROR_FILE="$(printf '%s' "$METROLIST_LOG_DIR" | sed 's/%/%%/g')/hs_err_pid%p.log"
export METROLIST_JVM_ERROR_FILE

# ── Launch ───────────────────────────────────────────────────────────────────
DIR="$(cd "$(dirname "$(readlink -f "$0")")" && pwd)"
export METROLIST_DESKTOP_LAUNCHER="$DIR/Metrolist"
# Supervise Wayland so Java exceptions and native process failures can retry once through XWayland.
if [ "$has_wayland" = "1" ] && [ "${METROLIST_USE_WAYLAND:-}" != "0" ] &&
    [ "${METROLIST_USE_WAKEFIELD:-}" != "0" ] &&
    { [ -n "${DISPLAY:-}" ] || [ -f "${XDG_RUNTIME_DIR:-}/x11-display" ]; }; then
    attempt_file="$(mktemp "${TMPDIR:-/tmp}/metrolist-wayland.XXXXXX")" || exec "$DIR/Metrolist.bin" "$@"
    export METROLIST_WAYLAND_SUPERVISOR_PID="$$"
    export METROLIST_WAYLAND_ATTEMPT_FILE="$attempt_file"
    trap 'rm -f -- "$attempt_file"' EXIT
    (
        # Reset SIGINT for the background process and its restarts. Ubuntu ships GNU env as gnuenv.
        for env_cmd in env gnuenv; do
            if "$env_cmd" --default-signal=INT true 2>/dev/null; then
                exec "$env_cmd" --default-signal=INT sh -c 'exec "$@"' metrolist-launch "$DIR/Metrolist.bin" "$@"
            fi
        done
        trap - INT
        exec "$DIR/Metrolist.bin" "$@"
    ) &
    child=$!
    trap 'kill -TERM "$child" 2>/dev/null; wait "$child"; exit 143' TERM
    trap 'kill -TERM "$child" 2>/dev/null; wait "$child"; exit 130' INT
    trap 'kill -HUP "$child" 2>/dev/null; wait "$child"; exit 129' HUP
    wait "$child"
    status=$?
    case "$status" in 129|130|137|143) exit "$status" ;; esac
    if [ "$status" -ne 0 ] && [ -s "$attempt_file" ]; then
        printf '%s\n' 'Metrolist Wayland failed, retrying with XWayland' >&2
        export METROLIST_WAYLAND_FALLBACK="${METROLIST_USE_WAYLAND-}"
        export METROLIST_USE_WAYLAND=0 GDK_BACKEND=x11
        export GDK_GL="${GDK_GL:-disable}"
        unset METROLIST_WAYLAND_SUPERVISOR_PID METROLIST_WAYLAND_ATTEMPT_FILE
        rm -f -- "$attempt_file"
        trap - EXIT TERM INT HUP
        exec "$DIR/Metrolist.bin" "$@"
    fi
    exit "$status"
fi
# Without X11 nothing can replace Wayland. If the app dies while opening its window, a helper starts it again with
# software rendering, and shows a message if that fails too.
# The app keeps this process ID, because Flatpak permissions name its tray item by PID.
if [ "$has_wayland" = "1" ] && [ "${METROLIST_USE_WAYLAND:-}" != "0" ] && [ "${METROLIST_USE_WAKEFIELD:-}" != "0" ]; then
    status_pipe="$(mktemp -u "${TMPDIR:-/tmp}/metrolist-window.XXXXXX")"
    if mkfifo -m 600 "$status_pipe" 2>/dev/null; then
        export METROLIST_WAYLAND_STATUS_PIPE="$status_pipe"
        exec 9<>"$status_pipe"
        (
            exec 8<"$status_pipe" 9>&-
            state=
            while IFS= read -r line <&8; do
                state="$line"
                case "$state" in opening|opening-software) ;; *) break ;; esac
            done
            rm -f -- "$status_pipe"
            case "$state" in opening|opening-software) ;; *) exit 0 ;; esac
            unset METROLIST_WAYLAND_STATUS_PIPE
            if [ "$state" = opening ]; then
                printf '%s\n' 'Metrolist Wayland failed, retrying with software rendering' >&2
                export METROLIST_WAYLAND_SOFTWARE=1
                exec "$DIR/Metrolist" "$@" </dev/null 8<&-
            fi
            export GDK_BACKEND=wayland
            exec "$DIR/Metrolist.bin" --wayland-failed </dev/null 8<&-
        ) &
    fi
fi
exec "$DIR/Metrolist.bin" "$@"
                """.trimIndent(),
        )
        launcher.setExecutable(true, false)
        logger.lifecycle("patchLinuxLauncher: wrapped launcher with env-var setup.")
    }
}

tasks.matching { it.name == "packageReleaseAppImage" || it.name == "createReleaseDistributable" }.configureEach {
    finalizedBy("patchLinuxLauncher")
}

fun registerWindowsPortableArchive(
    taskName: String,
    buildType: String,
    distributableTask: String,
    appDirectory: String,
    archiveName: String,
) {
    val manifestFile = layout.buildDirectory.file("windows-portable/$buildType/install-manifest.json")
    val manifestVersion = appVersion
    val manifestArchitecture = windowsManifestArchitecture
    val generateManifest =
        tasks.register("generate${buildType}WindowsInstallManifest") {
            inputs.property("version", manifestVersion)
            inputs.property("architecture", manifestArchitecture)
            outputs.file(manifestFile)
            doLast {
                val output = manifestFile.get().asFile
                output.parentFile.mkdirs()
                val manifest =
                    mapOf(
                        "schema" to 1,
                        "appId" to "com.metrolist.desktop",
                        "version" to manifestVersion,
                        "platform" to "windows",
                        "architecture" to manifestArchitecture,
                        "launcher" to "Metrolist.exe",
                    )
                output.writeText(JsonOutput.prettyPrint(JsonOutput.toJson(manifest)) + "\n")
            }
        }
    val appDir = layout.buildDirectory.dir("compose/binaries/$appDirectory/app/Metrolist")
    tasks.register<Zip>(taskName) {
        group = "distribution"
        description = "Assembles the $buildType portable Windows ZIP."
        notCompatibleWithConfigurationCache("This task validates the native Windows distribution at execution time.")
        dependsOn(generateManifest)
        if (org.gradle.internal.os.OperatingSystem
                .current()
                .isWindows
        ) {
            dependsOn(distributableTask)
        }
        destinationDirectory.set(rootProject.layout.projectDirectory.dir("dist"))
        archiveFileName.set(archiveName)
        isReproducibleFileOrder = true
        isPreserveFileTimestamps = false
        from(appDir) {
            exclude("install-manifest.json")
        }
        from(manifestFile)

        doFirst {
            if (!org.gradle.internal.os.OperatingSystem
                    .current()
                    .isWindows
            ) {
                throw GradleException("$taskName can only run on Windows")
            }
            val directory = appDir.get().asFile
            if (!directory.isDirectory || !directory.resolve("Metrolist.exe").isFile) {
                throw GradleException("Windows application directory is incomplete at ${directory.absolutePath}")
            }
            val requiredLoginHelperResources =
                setOf(
                    "metro-wv2-helper.exe",
                    "metro-wv2-helper.exe.sha256",
                )
            val packagedFiles =
                directory
                    .walkTopDown()
                    .filter(File::isFile)
                    .map { it.relativeTo(directory).invariantSeparatorsPath }
                    .toSet()
            requiredLoginHelperResources.forEach { requiredPath ->
                val resourceSuffixes = setOf("resources/$requiredPath", "resources/windows/$requiredPath")
                if (packagedFiles.none { packagedFile -> resourceSuffixes.any(packagedFile::endsWith) }) {
                    throw GradleException("Windows application directory is missing resources/$requiredPath")
                }
            }
        }
    }
}

registerWindowsPortableArchive(
    taskName = "assembleWindowsRelease",
    buildType = "Release",
    distributableTask = "createReleaseDistributable",
    appDirectory = "main-release",
    archiveName = "Metrolist-Desktop-Windows.zip",
)

registerWindowsPortableArchive(
    taskName = "assembleWindowsDebug",
    buildType = "Debug",
    distributableTask = "createDistributable",
    appDirectory = "main",
    archiveName = "Metrolist-Desktop-Windows-Debug.zip",
)
