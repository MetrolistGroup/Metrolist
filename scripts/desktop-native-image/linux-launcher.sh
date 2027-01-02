#!/bin/sh
# Set rendering options before Skiko loads its native library.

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

# Keep the existing WebView rendering defaults.
# WebKitGTK (used by Wry) often fails with GBM errors on certain drivers/Wayland; users can set either to 0.
export WEBKIT_DISABLE_DMABUF_RENDERER="${WEBKIT_DISABLE_DMABUF_RENDERER:-1}"
export WEBKIT_DISABLE_COMPOSITING_MODE="${WEBKIT_DISABLE_COMPOSITING_MODE:-1}"

# Discover cursor settings.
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

DIR="$(cd "$(dirname "$(readlink -f "$0")")" && pwd)"
export METROLIST_DESKTOP_LAUNCHER="$DIR/Metrolist"
# Supervise Wayland so Java exceptions and native process failures can retry once through XWayland.
if [ "$has_wayland" = "1" ] && [ "${METROLIST_USE_WAYLAND:-}" != "0" ] &&
    [ "${METROLIST_USE_WAKEFIELD:-}" != "0" ] &&
    { [ -n "${DISPLAY:-}" ] || [ -f "${XDG_RUNTIME_DIR:-}/x11-display" ]; }; then
    attempt_file="$(mktemp "${TMPDIR:-/tmp}/metrolist-wayland.XXXXXX")" || exec "$DIR/../lib/native/Metrolist" "$@"
    export METROLIST_WAYLAND_SUPERVISOR_PID="$$"
    export METROLIST_WAYLAND_ATTEMPT_FILE="$attempt_file"
    trap 'rm -f -- "$attempt_file"' EXIT
    (
        # Reset SIGINT for the background process and its restarts. Ubuntu ships GNU env as gnuenv.
        for env_cmd in env gnuenv; do
            if "$env_cmd" --default-signal=INT true 2>/dev/null; then
                exec "$env_cmd" --default-signal=INT sh -c 'exec "$@"' metrolist-launch "$DIR/../lib/native/Metrolist" "$@"
            fi
        done
        trap - INT
        exec "$DIR/../lib/native/Metrolist" "$@"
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
        exec "$DIR/../lib/native/Metrolist" "$@"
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
            exec "$DIR/../lib/native/Metrolist" --wayland-failed </dev/null 8<&-
        ) &
    fi
fi
exec "$DIR/../lib/native/Metrolist" "$@"
