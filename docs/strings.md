# Strings and translations

## Catalogs

All user-facing text lives in `shared/src/commonMain/composeResources/values*/strings.xml`. Add English only to `values/strings.xml`. Translators maintain locale catalogs through [Crowdin](https://crowdin.com/project/metrolist), configured by [`crowdin.yml`](../crowdin.yml). Missing translations fall back to base English at runtime.

Agents and contributors edit only `values/strings.xml`. Never add, remove, rename or reorder keys in `values-*/strings.xml`, and never copy, sync or prune keys there to match the base catalog. Crowdin regenerates each locale catalog from the base catalog on export, so it adds new keys and drops removed ones; manual edits to those files are overwritten by the next sync. The only exception is fixing a Crowdin pull request, where you keep the translated text and fix only what the validators below reject.

Desktop and shared Compose code use `com.metrolist.shared.generated.resources.Res`. Android's `generateAndroidStrings` scans non-test sources in `androidApp/src` and `shared/src/androidMain` for `R.string`, `R.plurals`, `@string` and `@plurals` references. It also reads manifest label references from `androidApp/build.gradle.kts`. It generates only the referenced keys for each locale. Missing referenced base keys fail the build. Do not create platform-local catalogs or translation tables.

The shared Gradle module generates one list of language tags for Android, desktop and iOS. It includes every catalog with at least one string or plural. Empty catalogs stay out of the picker. The picker uses each language's native name except for LOLCAT and Hinglish. Some platforms call `lol` Mongo and `hi-Latn` Hindi in Latin script.

Hinglish uses `values-b+hi+Latn` and `hi-Latn`; saved `hin` selections migrate to that tag. The Compose qualifiers `id` and `he` use the same packaged files as `in` and `iw`, respectively. Crowdin maps its `id`, `he` and Hinglish (`hi-Latn`) codes to these directories through `languages_mapping` in `crowdin.yml`.

Content-language and country preferences use the selected code or system locale. UI resource fallback does not authorize a hardcoded content-language default.

After Compose generates the shared string and plural accessors, Gradle shares each catalog's path and locale qualifiers across keys. The accessors store the catalog index, byte offset and length for each translation. Compose still selects the locale and reads the original `.cvr` files. When updating Compose, check that `generateResourceAccessorsForCommonMain` still produces `stringItems` calls and that the packaged catalogs match their accessors.

## Escapes

Use plain apostrophes and single percent signs in shared text. Compose displays Android-only `\'` and `%%` literally. For formatting plus a literal percent sign, pass the percent sign as a separate indexed string argument.

The Android generator converts apostrophes to `\u0027`, including plural items and nested markup. Do not apply Android escaping to the shared source catalog.

## Crowdin exports

In [Crowdin export settings](https://crowdin.com/project/metrolist/settings#export), enable **Skip untranslated strings**. Leave **Skip untranslated files** off so partially translated catalogs still ship. Crowdin omits untranslated Android XML entries and the app falls back to the base catalog. **Skip untranslated strings** does not apply to plain-text [store descriptions](#store-descriptions).

The [Custom Post-Export Processor](https://crowdin.com/project/metrolist/settings#file-processors) runs in Crowdin before the GitHub sync. It converts Android escapes for Compose and preserves the import credit notice. CI validates the exported files without pushing a second commit.

Android XML can omit the CLDR `many` form used for multiples of a million. Crowdin's processor cannot read the repository, so the [generator](../scripts/generate_crowdin_processor.py) compiles distinct `many` forms from the catalogs into the [processor](../scripts/crowdin-post-export.js). An exported `many` always wins. If it is missing, the processor keeps the catalog's wording when the locale, key and `other` match. Otherwise it copies the new `other` form.

The exception to the translation table rule covers only these generated plural forms. Regenerate the processor when a distinct `many` form or its matching `other` changes, before the next export. Otherwise Crowdin can restore older wording.

Run `python3 scripts/generate_crowdin_processor.py` from the updated checkout and paste its output into **Settings > File Processors**. Re-save the source file settings to refresh cached exports, then use **Translations > Build & Download** and validate the XML with the locale mappings in [crowdin.yml](../crowdin.yml).

## Store descriptions

Translators maintain `full_description.txt`, `short_description.txt` and `title.txt` in `fastlane/metadata/android/<locale>/`. Full descriptions use HTML.

These text files have no string keys, so Crowdin treats an edited source line as a new string and clears its translation in every language. This includes edits that only change markup or punctuation. The export then fills untranslated lines with English. The integration ignored `skip_untranslated_files` in `crowdin.yml`, and `update_option` needs string keys. The project-wide **Skip untranslated files** setting would also hold back partially translated app catalogs.

CI runs [`check_store_listings.py`](../scripts/check_store_listings.py) on pull requests. It fails when a translated full or short description becomes identical to the current or an earlier English text. It does not report a description that loses only some of its lines, so read the changed descriptions before merging a sync. GitHub does not run it while the pull request has merge conflicts. In that case, fetch the branch and run `python3 scripts/check_store_listings.py origin/main <branch>`. This also lists translations that `main` gained after the branch was created. The merge keeps those unless the branch changed the same file.

To change the English description:

1. Merge the open Crowdin pull request first, so `main` has the newest translations.
2. Edit the file in `en-US`. If only the markup changes, make the same change in the translated files, with the same number and order of lines.
3. After the merge, wait for Crowdin to import the new source.
4. In Crowdin, open each language that had a translation. If a translator has already filled in the new lines, or the edit changed the meaning, leave that language to the translators. Otherwise open the menu next to the file, select **Upload Translations** and choose the file from `main`. Leave translations that match the source and automatic approval turned off.
5. Compare the lines in the editor with the file. Crowdin aligns uploaded text files by content and supports [only some languages](https://support.crowdin.com/uploading-translations/#text-and-html-based-formats). Paste the lines by hand for the others.
6. Start a sync and merge its pull request once the check passes.

Do not use **Sync Translations to Crowdin** for this. It uploads every catalog and can override newer unapproved translations.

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
