#!/bin/sh

APPDIR="${APPDIR:-$(dirname "$(readlink -f "$0")")}"
export APPDIR
# Fewer glibc arenas keep the JVM's native heap from growing with thread count.
export MALLOC_ARENA_MAX="${MALLOC_ARENA_MAX:-2}"
export MALLOC_MMAP_THRESHOLD_="${MALLOC_MMAP_THRESHOLD_:-131072}"

# Entries the user or another tool created stay alone.
is_own_entry() {
    [ -f "$1" ] && grep -qx 'X-Metrolist-AppImage=true' "$1"
}

install_desktop_entry() {
    # AppImage managers (such as Gear Lever) signal that integration is already handled.
    [ -z "${DESKTOPINTEGRATION:-}" ] || return 0
    # Package managers install their own desktop entries.
    [ -n "${APPIMAGE:-}" ] || return 0
    case "$APPIMAGE" in /*) ;; *) return 0 ;; esac
    case "${XDG_DATA_HOME:-}" in
        /*) data_home="$XDG_DATA_HOME" ;;
        *) data_home="$HOME/.local/share" ;;
    esac
    for source in "$APPDIR"/*.desktop; do break; done
    app_id="$(basename "$source" .desktop)"
    target="$data_home/applications/$app_id.desktop"
    # AppImages up to 14.2.0 named the entry Metrolist.desktop in both channels, and packages still may.
    legacy="$data_home/applications/Metrolist.desktop"
    old_ifs="$IFS"
    IFS=:
    for directory in ${XDG_DATA_DIRS:-/usr/local/share:/usr/share}; do
        [ "${directory%/}" != "${data_home%/}" ] || continue
        if [ -f "$directory/applications/$app_id.desktop" ] ||
            { [ "$app_id" = com.metrolist.desktop ] && [ -f "$directory/applications/Metrolist.desktop" ]; }; then
            IFS="$old_ifs"
            # A leftover per-user entry of the same name would hide the installed package or Flatpak.
            if is_own_entry "$target"; then rm -f "$target"; fi
            if [ "$app_id" = com.metrolist.desktop ] && is_own_entry "$legacy"; then rm -f "$legacy"; fi
            return 0
        fi
    done
    IFS="$old_ifs"
    cr="$(printf '\r')"
    case "$APPIMAGE$data_home" in
        *'
'*|*"$cr"*) return 1 ;;
    esac
    if [ -f "$target" ] && ! is_own_entry "$target"; then return 0; fi
    if [ "$app_id" = com.metrolist.desktop ] && [ -f "$legacy" ] && ! is_own_entry "$legacy"; then return 0; fi
    icon="$data_home/icons/hicolor/512x512/apps/Metrolist.png"
    mkdir -p "$data_home/applications" "$(dirname "$icon")" || return 1
    cp "$APPDIR/Metrolist.png" "$icon" || return 1
    # Desktop entries unescape strings before parsing quoted Exec arguments.
    launcher="$(printf '%s' "$APPIMAGE" | sed -e 's/\\/\\\\\\\\/g' -e 's/["`$]/\\\\&/g' -e 's/%/%%/g')"
    icon="$(printf '%s' "$icon" | sed 's/\\/\\\\/g')"
    entry="$(mktemp "$data_home/applications/.Metrolist.XXXXXX")" || return 1
    if ! {
        while IFS= read -r line || [ -n "$line" ]; do
            case "$line" in
                Exec=*) printf 'Exec=env "%s" %%u\n' "$launcher" ;;
                Icon=*) printf 'Icon=%s\n' "$icon" ;;
                *) printf '%s\n' "$line" ;;
            esac
        done < "$source" > "$entry" &&
            printf '%s\n' 'X-Metrolist-AppImage=true' >> "$entry"
    } || ! chmod 644 "$entry" || ! mv -f "$entry" "$target"; then
        rm -f "$entry"
        return 1
    fi
    # An in-place channel switch keeps the same path. Leave separate installations alone.
    case "$app_id" in
        com.metrolist.desktop) other="$data_home/applications/com.metrolist.desktop.nightly.desktop" ;;
        com.metrolist.desktop.nightly) other="$data_home/applications/com.metrolist.desktop.desktop" ;;
        *) other= ;;
    esac
    if is_own_entry "$other" && grep -qxF "Exec=env \"$launcher\" %u" "$other"; then
        rm -f -- "$other"
    fi
    # The nightly removes only an entry that starts itself, because the other one belongs to the stable AppImage.
    if is_own_entry "$legacy" &&
        { [ "$app_id" = com.metrolist.desktop ] || grep -qxF "Exec=env \"$launcher\" %u" "$legacy"; }; then
        rm -f "$legacy"
    fi
}

install_desktop_entry || printf '%s\n' 'Metrolist could not install its AppImage desktop entry' >&2
exec "$APPDIR/bin/Metrolist" "$@"
