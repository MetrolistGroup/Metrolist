# Install on Windows

## Requirements and download

Use Windows 10 or later on x64. Choose the stable installer, the standard archive (`Metrolist-Desktop-windows.zip`), or the self-contained portable archive (`metrolist-desktop-windows-x64-portable-VERSION.zip`) through [the download channels](README.md#get-the-package). The x64 package is a native executable that needs no Java; the ARM64 packages include Java. Login requires Microsoft Edge WebView2 Runtime.

## Install and verify

1. [Verify the checksum](README.md#verify-a-download).
2. Run the installer, or extract a ZIP archive to a writable directory.
3. Launch Metrolist and check playback and login.
4. Restart and confirm that saved credentials return.

Keep the extracted runtime and helper files with the executable. Neither ZIP package registers an installed application or Start Menu entry. The self-contained portable ZIP ships with `portable.txt` beside `Metrolist.exe`, stores settings, credentials, databases, downloads, caches, logs, and WebView2 profiles inside `data\` in the extracted directory, and skips Windows registry writes. Saved credentials are encrypted with Windows DPAPI for the current Windows user account and computer, so copying `data\` to another user account or PC does not carry working sign-ins and you may need to sign in again after moving the package.

## Scoop

The [Metrolist bucket](https://github.com/MetrolistGroup/scoop-bucket) installs the portable ZIP for x64 or ARM64 and follows stable releases:

```powershell
scoop bucket add metrolist https://github.com/MetrolistGroup/scoop-bucket
scoop install metrolist/metrolist
```

Scoop adds a Start Menu shortcut. Update with `scoop update metrolist` and remove with `scoop uninstall metrolist`. The in-app updater does not install over a Scoop copy.

## Update and uninstall

Back up first. Registered installations can use the stable installer update in settings. Standard ZIP installations replace their extracted directory after quitting. For self-contained portable installations (`portable.txt`), quit Metrolist, keep `data\` (and `portable.txt`), and replace only the application files outside `data\` so your library, settings, credentials, and downloaded music are not deleted. See [desktop updates](../desktop.md#updates-and-restore).

Uninstall a registered copy through Windows Settings, Apps. For standard ZIP or Scoop copies, deleting the extracted directory leaves profile data and music in your user directories unless removed separately. For self-contained portable copies (`portable.txt`), all profile data and music live in `data\` inside the extracted directory and are removed with it. Sign out first if removing saved credentials from a non-portable copy.

## Common problems

Confirm the source and checksum before allowing a blocked download. Do not disable Windows security globally. For failed login, check WebView2 Runtime and the bundled helper. Include the [desktop log](../desktop.md#logs-and-profiling) in a failure report.
