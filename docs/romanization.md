# Romanization and language detection

Metrolist uses [Glyphmind 0.4.2](https://github.com/nyxiereal/glyphmind/releases/tag/0.4.2) for common Kotlin romanization and local language detection. Android consumes its JVM variant through Gradle module metadata. Desktop and iOS use the same rules, dictionary formats and model. There is no JavaScript engine or platform transliteration API in this path.

## Display and timing

`lyricsRomanizationEnabled` remains the generation and display gate. The Larger text setting, original-script toggle, enabled language list and `cyrillicByLine` retain their behavior. Provider romanization remains authoritative.

For word-synced lyrics, Metrolist sends lead and backing vocals to Glyphmind separately so syllables stay with their singer. It puts the romanized words back in their original order and preserves timestamps, background flags and spacing flags.

Japanese uses the NORMAL-mode Kuromoji 0.9.0 lattice algorithm ported to Kotlin. Glyphmind handles kana and doubled consonants across timestamp boundaries. Mandarin uses the former JVM MPY1 table on every platform. Arabic, Thai, Hangul, Devanagari, Gurmukhi and Cyrillic use the downloaded core tables.

Han-only lines use the local detector when confident. Short or uncertain lines retain the lyric's Japanese/Chinese context heuristic. This can change routing for mixed Japanese/Chinese lyrics. iOS now shares JVM Mandarin phrase readings and Japanese tokenization, including kana-only segmentation.

## Downloads and storage

The core pack contains all lookup tables, Unicode data and the detector model. The first conversion for an enabled script or the first automatic translation decision downloads it. Automatic detection needs core even for Latin-script lyrics. Japanese preparation also downloads its tokenizer dictionary, including for kana-only lines. Mandarin preparation also downloads its reading dictionary. Missing data preserves the original text. Plain lyrics remain available during preparation and failures retry on a later request.

The host shares one lazy `DictionaryPacks` store between the romanizer and detector. Glyphmind asks for each pack in byte ranges of at most 1 MiB, and the host fetches each range with an HTTP `Range` request, a byte limit and a 60-second timeout. It accepts `206 Partial Content` with the matching `Content-Range`, or `200 OK` only when the range covers the whole pack. Glyphmind keeps completed ranges in `.<id>.part`, so a slow or interrupted download of the 14.5 MB Japanese pack resumes on the next request instead of restarting. Glyphmind pins release URLs under `nyxiereal/glyphmind`, byte sizes and SHA-256. Core uses `dict-v3`. The Japanese and Mandarin packs still use `dict-v1`. It verifies the complete file, serializes installs, and renames a complete staging directory atomically.

Storage paths are:

- Android: `noBackupFilesDir/glyphmind`.
- Desktop: `$XDG_DATA_HOME/metrolist/glyphmind`, resolved by `XdgUtils`.
- iOS: `Application Support/metrolist/glyphmind`, excluded from backup.

After successful preparation, Metrolist removes the retired `japanese-dictionary` directory on that platform. Packs stay outside evictable caches. Glyphmind's [pack documentation](https://github.com/nyxiereal/glyphmind/blob/main/docs/packs.md) describes generation, formats and notices.

## Local detection and translation

Glyphmind checks scripts and scores character sequences and distinctive words using a model trained on Tatoeba and FLORES-200 data. It skips short repeated refrains such as "oh oh oh". Detection remains synchronous after suspendable core preparation. Before preparation, or when uncertain or no letters are present, it returns an unknown result. The model covers the translation catalog's language families; regional tags share their base language. Hindi written in Latin script is not a separately trained class.

Automatic translation awaits core preparation before checking each main/background vocal locally. It tests the whole line, script runs and overlapping three-word passages for a confident foreign language. No paid detection request or separate detector model setting remains. Translation still uses the selected provider, and forced requests still bypass detection. Unknown text does not trigger automatic translation. Download or installation failures return through the existing detection-failure path and never create a cached no-translation-needed decision. Cancellation propagates.

This is statistical classification, so short interjections, names and short phrases in a shared script can be missed or misclassified. It does not reproduce an AI model's semantic judgment. The library README reports held-out accuracy and unknown rates; those sentence scores are not a lyric benchmark. Manual translation remains available for uncertain lyrics.

After the upgrade, Metrolist rechecks old decisions that a song needed no translation. It reuses completed translations and provider romanizations when the source, target, mode and provider configuration still match. Forced translation bypasses detection.

## Verification

```bash
./gradlew --max-workers=2 :shared:desktopTest :shared:testAndroidHostTest
./gradlew --max-workers=2 :androidApp:assembleStandardDebug :desktopApp:build
./gradlew --max-workers=2 :androidApp:dependencyInsight --configuration standardDebugRuntimeClasspath --dependency glyphmind
```

Run shared iOS compilation and simulator tests on macOS because Metrolist's other native interop dependencies require Apple SDKs. Glyphmind itself publishes all Apple klibs on Linux. Its repository owns the tokenizer oracle, romanizer regression tests, pack installation failure tests and held-out model check.

Metrolist's `GlyphmindDictionaryWiringTest` runs on desktop and Android host tests with temporary storage and Ktor MockEngine. It covers core and Mandarin installs through range responses, resuming an interrupted multi-range download, offline reuse and detection, core-only Korean conversion, HTTP status and size checks, corrupted data, storage failures, cancellation and cleanup of the legacy directory.

The bundled upstream `NOTICE.md` and `LICENSE` stay at `files/licenses/glyphmind/`; the retained third-party texts sit in its `licenses/` subdirectory, matching the notice. Shared JAR verification checks those references and packaged files; release verification checks the retained files in the final package.

The dependency is `com.github.nyxiereal.glyphmind:glyphmind:0.4.2` on JitPack. The JitPack repository in `settings.gradle.kts` is scoped to that group.
