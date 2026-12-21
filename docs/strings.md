# Strings and translations

## Catalogs

All user-facing text lives in `shared/src/commonMain/composeResources/values*/strings.xml`. Add English only to `values/strings.xml`. Translators maintain locale catalogs through [Crowdin](https://crowdin.com/project/metrolist), configured by [`crowdin.yml`](../crowdin.yml). Missing translations fall back to base English at runtime.

Agents and contributors edit only `values/strings.xml`. Never add, remove, rename or reorder keys in `values-*/strings.xml`, and never copy, sync or prune keys there to match the base catalog. Crowdin regenerates each locale catalog from the base catalog on export, so it adds new keys and drops removed ones; manual edits to those files are overwritten by the next sync. The only exception is fixing a Crowdin pull request, where you keep the translated text and fix only what the validators below reject.

Desktop and shared Compose code use `com.metrolist.shared.generated.resources.Res`. Android's `generateAndroidStrings` scans non-test sources in `androidApp/src` and `shared/src/androidMain` for `R.string`, `R.plurals`, `@string` and `@plurals` references. It also reads manifest label references from `androidApp/build.gradle.kts`. It generates only the referenced keys for each locale. Missing referenced base keys fail the build. Do not create platform-local catalogs or translation tables.

Gradle derives bundled language tags from resource directories containing translated entries. Empty catalogs stay in the repository but do not appear in app-language choices. Desktop uses the same generated tags. Hinglish uses `values-b+hi+Latn` and `hi-Latn`; saved `hin` selections migrate to that tag. The Compose qualifiers `id` and `he` use the same packaged files as `in` and `iw`, respectively. Crowdin maps its `id`, `he` and Hinglish (`hi-Latn`) codes to these directories through `languages_mapping` in `crowdin.yml`.

Content-language and country preferences use the selected code or system locale. UI resource fallback does not authorize a hardcoded content-language default.

After Compose generates the shared string and plural accessors, Gradle shares each catalog's path and locale qualifiers across keys. The accessors store the catalog index, byte offset and length for each translation. Compose still selects the locale and reads the original `.cvr` files. When updating Compose, check that `generateResourceAccessorsForCommonMain` still produces `stringItems` calls and that the packaged catalogs match their accessors.

## Escapes

Use plain apostrophes and single percent signs in shared text. Compose displays Android-only `\'` and `%%` literally. For formatting plus a literal percent sign, pass the percent sign as a separate indexed string argument.

The Android generator converts apostrophes to `\u0027`, including plural items and nested markup. Do not apply Android escaping to the shared source catalog.

## Crowdin exports

The [normalization workflow](../.github/workflows/crowdin-normalize.yml) runs on pushes to `l10n_main` that change locale catalogs or store descriptions. It commits corrections and dispatches CI on the corrected commit. If a Crowdin pull request fails the escape check, fix the [normalizer](../scripts/normalize_crowdin_escapes.py) and keep the check strict.

Crowdin can export English even with untranslated strings disabled. The normalizer compares each value with the base catalog and the English export. For English copies it keeps the translation from the branch's merge base or leaves the key out if none exists. It respects removals from the export and preserves attribution headers.

Store descriptions can share product names with English. When new English lines appear and most of the description matches the source, the normalizer restores the previous listing. It also restores individual translated lines between unchanged features.

The normalizer converts Android quote and percent escapes to Compose text and keeps indexed arguments intact. When Crowdin supplies only `one` and `other` for a locale that also requires `many`, it preserves a distinct existing `many` translation or uses the translated `other` form.

## Translation mechanics

Keep placeholders, command syntax and locale text intact. Do not copy English into translated catalogs. Preserve non-breaking spaces in existing separators and measurement units.

Crash UI and report/export labels intentionally use English. Set `translatable="false"` on `crash_*` and `database_downgrade` in the base catalog; leave locale catalogs to Crowdin. Use crash-specific actions instead of changing translated generic actions. The validator rejects translated crash keys and excludes non-translatable keys from missing-key reports.

Imported catalogs retain source headers and the [attribution notice](translation-attribution.md). Builds read shared catalogs directly; there is no upstream translation-import step.

## Pruning

`python3 scripts/find_unused_strings.py` reports unreferenced base keys. `--apply` removes them from `values/strings.xml` only, without rewriting remaining bytes, and leaves locale catalogs to Crowdin. Literal mentions protect keys; dynamic literal prefixes protect matching families. Review the result before staging. The script never changes source code.

## Validation

The validator checks each locale's CLDR plural categories. For LOLCAT (`values-lol`), Crowdin requires both `one` and `other`. In that catalog, only `one` can spell out the count instead of using its placeholder.

```sh
python3 scripts/check_compose_resource_escapes.py
python3 scripts/test_compose_resource_escapes.py
python3 scripts/check_translation_mechanics.py
python3 scripts/test_translation_mechanics.py
python3 scripts/test_find_unused_strings.py
python3 scripts/test_generate_android_strings.py
```

The last command runs an isolated Gradle build. Set `GRADLE` to use an executable other than `./gradlew`. The [pre-commit hook](checks.md#hooks) checks staged XML, including malformed XML, without reading unstaged edits.
