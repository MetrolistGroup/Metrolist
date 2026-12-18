# Install Metrolist

Get Metrolist running on your device in just a few steps.

Metrolist is available for Android, iOS, Windows, macOS, and Linux. Choose your platform below to find the correct download and installation instructions.

## Choose your platform

| Platform | Minimum requirement | Installation guide |
|---|---|---|
| Android | Android 7.0+ | [Android installation](android.md) |
| iOS / iPadOS | iOS 15+ | [iOS installation](ios.md) |
| Windows | Windows 10+ | [Windows installation](windows.md) |
| macOS | macOS 15+ | [macOS installation](macos.md) |
| Linux | glibc, x86_64 or ARM64 | [Linux installation](linux.md) |

## Download Metrolist

**Always download Metrolist from the official GitHub releases page.**

[**Download the latest release →**](https://github.com/MetrolistGroup/Metrolist/releases/latest)

For testing upcoming changes, you can also explore [nightly builds](https://github.com/MetrolistGroup/Metrolist/releases/tag/nightly).

### Available release packages

| Platform | Package |
|---|---|
| Android | `Metrolist.apk` |
| iOS | `Metrolist.ipa` |
| Windows x64 | `Metrolist-Desktop-windows.zip`, `metrolist-installer-windows-x64-VERSION.exe` |
| Windows ARM64 | `metrolist-desktop-windows-arm64-VERSION.zip`, `metrolist-installer-windows-arm64-VERSION.exe` |
| macOS Apple Silicon | `metrolist-desktop-macos-arm64-VERSION.dmg` |
| macOS Intel | `metrolist-desktop-macos-x64-VERSION.dmg` |
| Linux x86_64 | `metrolist-desktop-linux-x64-VERSION.AppImage` |
| Linux ARM64 | `metrolist-desktop-linux-arm64-VERSION.AppImage` |

`VERSION` represents the version number included in the downloaded filename. Not every package format is published as a release asset.

## Verify your download

Before installing, verify the downloaded file using its SHA-256 checksum.

1. Open the [latest release](https://github.com/MetrolistGroup/Metrolist/releases/latest).
2. Download the `SHA256SUMS` file.
3. Calculate the checksum of your downloaded package.
4. Compare the result with the matching entry in `SHA256SUMS`.

**Linux**
```bash
sha256sum Metrolist.AppImage
```

**macOS**
```bash
shasum -a 256 Metrolist.dmg
```

**Windows PowerShell**
```powershell
Get-FileHash -Algorithm SHA256 -LiteralPath ".\Metrolist.exe"
```

The checksum must match exactly. If it doesn't, download the package again and do not install the mismatched file.

A checksum verifies that your download matches the publisher's published checksum; it does not independently prove who published the file.

## Updating Metrolist

For a smooth update:

- Download the latest version for your platform.
- Use the same installation method and architecture.
- Back up your data before major updates.
- Avoid downgrading to a version older than the one that created your database.

**Important:** Uninstalling the mobile application removes its local app data. Export a backup first and keep it somewhere outside the application.

See the [crash recovery and downgrade guide](../crash-recovery.md) for more information.

## Troubleshooting

### The application won't install
- Check that your device meets the minimum platform requirements.
- Make sure you downloaded the correct architecture and package.
- On Android, check whether your device permits installation from your chosen source.

### The application crashes on startup
- Check that you are running a supported OS version.
- Try installing the latest release.
- If the problem continues, collect the application logs where available.

### The download appears corrupted
- Verify its SHA-256 checksum.
- If the checksum doesn't match, download the file again from the official releases page.

### Still need help?

[Report a bug or request support on GitHub Issues](https://github.com/MetrolistGroup/Metrolist/issues).

When reporting a problem, include:

- Metrolist version
- Operating system and version
- Device model and CPU architecture
- Installation method
- Steps to reproduce the problem
- Relevant error messages or logs

**Never share passwords, authentication tokens, or private account information in an issue.**

---

**Useful links**

- [GitHub repository](https://github.com/MetrolistGroup/Metrolist)
- [All releases](https://github.com/MetrolistGroup/Metrolist/releases)
- [Frequently asked questions](https://metrolist.cc/#faq)
- [Community on Discord](https://dsc.gg/metrolist)
- [Community on Telegram](https://t.me/metrolistapp)
