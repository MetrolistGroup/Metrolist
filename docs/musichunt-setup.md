# MusicHunt setup

MusicHunt is a modified version of [Metrolist](https://github.com/MetrolistGroup/Metrolist), licensed under GPL-3.0. It streams from YouTube Music without an account or any API key.

## 1. Install the tools

- JDK 25.0.5.1 or newer, for example [Eclipse Temurin](https://adoptium.net/)
- Android SDK Platform 37.2

On Linux and macOS, `./scripts/deps.sh` installs both. On Windows, install them manually.

Clone the repository with its submodules:

```bash
git clone --recursive https://github.com/Gaurav-AL/MusicHunt.git
cd MusicHunt
```

Create `local.properties` in the project folder and point it to your SDK. Git ignores this file.

```properties
sdk.dir=/path/to/Android/sdk
```

## 2. Generate your signing key

Run this once, outside the project folder:

```bash
keytool -genkeypair -v -storetype PKCS12 -keystore musichunt.jks -alias musichunt -keyalg RSA -keysize 4096 -validity 10000
```

`keytool` asks for a password and your name details. A PKCS12 keystore uses the same password for the store and the key.

Back up `musichunt.jks` and its password in two safe places. Without them, you cannot install an update over your existing app. Never commit them.

## 3. Build the signed app

Linux and macOS:

```bash
export KEYSTORE_PATH=/full/path/to/musichunt.jks
export KEY_ALIAS=musichunt
read -rs KEYSTORE_PASSWORD && export KEYSTORE_PASSWORD
export KEY_PASSWORD="$KEYSTORE_PASSWORD"
./gradlew :androidApp:assembleFossRelease
```

`read` waits for you to type the password and hides it.

Windows PowerShell:

```powershell
$env:KEYSTORE_PATH = "C:\keys\musichunt.jks"
$env:KEY_ALIAS = "musichunt"
$env:KEYSTORE_PASSWORD = [System.Net.NetworkCredential]::new("", (Read-Host "Password" -AsSecureString)).Password
$env:KEY_PASSWORD = $env:KEYSTORE_PASSWORD
.\gradlew.bat :androidApp:assembleFossRelease
```

The APK is in `androidApp/build/outputs/apk/foss/release/`. If any of the four variables is missing, the build produces an unsigned APK that Android will not install.

To try the app before creating a key, run `./gradlew :androidApp:assembleFossDebug`.

## 4. Optional keys

All of these are empty. Leave them empty unless you want the feature. Add the ones you need to `local.properties`, then rebuild:

```properties
LASTFM_API_KEY=
LASTFM_SECRET=
DISCORD_APP_ID=
LYPRIO_BASE_URL=
LYPRIO_HMAC_KEY=
```

| Key | Feature | Where to get it |
| --- | --- | --- |
| `LASTFM_API_KEY`, `LASTFM_SECRET` | Last.fm scrobbling, artist biographies and photos | [Create a Last.fm API account](https://www.last.fm/api/account/create) |
| `DISCORD_APP_ID` | Discord "now playing" status | [Discord Developer Portal](https://discord.com/developers/applications). Copy the application ID, turn on Public Client under OAuth2, and add the redirect `metrolist-auth://discord/callback`. The app requests the `sdk.social_layer_presence` scope, so the application also needs Discord Social SDK access. |
| `LYPRIO_BASE_URL`, `LYPRIO_HMAC_KEY` | Lyprio lyrics | Private to the Metrolist team; leave empty |

Values compiled into an APK can be extracted from it. Do not share an APK that contains keys you want to keep private.

AI translation keys are not build settings. Enter them in the app if you use that feature.

## 5. What is off by default

- Listen Together, which would otherwise use Metrolist's server
- Last.fm, including artist lookups
- Third-party lyrics providers; lyrics from YouTube stay on
- The AI-artist blocklist download
- Update checks

The app has no crash reporting address, so it cannot send reports to Metrolist. You can turn the other features on in Settings.

The app still contacts YouTube for music and artwork. It also downloads YouTube player settings from `MetrolistGroup/faraday` on GitHub, which helps playback survive YouTube changes. That request contains no account data, but GitHub sees your IP address. To stop it, set `enabled` to `false` in `MetrolistPlayerConfigRepository.kt` and test playback.

## 6. Get upstream fixes

YouTube changes can break playback, so merge Metrolist's updates regularly:

```bash
git remote add upstream https://github.com/MetrolistGroup/Metrolist.git
git fetch upstream
git merge upstream/main
```

If the string files conflict, take the upstream version and run `python3 scripts/rebrand_strings.py` to restore the MusicHunt name. Then add `discord_app_id_missing` back to `values/strings.xml` and update `credits_license_desc`.

## License

You can change MusicHunt privately. If you give the app to anyone, you must also offer them its source under GPL-3.0 and keep the existing copyright notices.
