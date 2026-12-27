---
name: changelog
description: >
  Write Metrolist release notes: the docs/changelog.md entry used for GitHub,
  Discord and Telegram, and the fastlane changelog used by F-Droid and
  IzzyOnDroid. Use when preparing a release or asked for a changelog.
---

# Changelog

A release needs two texts:

| Text | File | Limit |
| --- | --- | --- |
| GitHub, Discord and Telegram | `docs/changelog.md`, a `---vX.Y.Z` entry at the top | under 2000 characters, excluding the `---vX.Y.Z` line |
| F-Droid and IzzyOnDroid | `fastlane/metadata/android/en-US/changelogs/<versionCode>.txt` | 500 characters at most, the F-Droid and fastlane limit |

`<versionCode>` is the release's code: the value in `androidApp/build.gradle.kts`, plus one if the release commit has not bumped it yet. Never change `appVersion` or `versionCode` yourself. `docs/releasing.md` explains how CI reads both files.

## Gather

1. Find the previous stable tag: `git tag --sort=-creatordate | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' | head -1`.
2. List merged PRs since its date: `gh pr list --state merged --search "merged:>=<date>" --limit 500 --json number,title,author`.
3. Also read `git log --format='%h %an %s' <tag>..HEAD` for commits pushed without a PR. Map git author names to GitHub logins through their PRs.
4. Drop `chore`, `ci`, `test`, `docs`, `build`, `style` and Crowdin or Weblate translation work. Refactors count only when users see the result.
5. Find new contributors: for each PR author, `gh pr list --state merged --author <login> --search "merged:<<date>" --limit 1` returning nothing means it is their first release. Use their lowest merged PR number. Skip bots.

## Format

```
---vX.Y.Z
# Headline
One or two sentences on the headline.

## Highlights
- Change (@login @login)

## New features
- Change (@login)

## Fixes
- Change (@login)

New contributors: @login (#123), @login (#456) and @login (#789)

Full changelog: https://github.com/MetrolistGroup/Metrolist/compare/vA.B.C...vX.Y.Z
```

- **Headline.** The one change that reaches the most users: a large feature such as Wrapped, a big fix, or a short note from the team. Keep it under six words.
- **Highlights.** Two to five changes users notice: major features, big performance gains, new platform support, layout and design overhauls, major fixes.
- **New features.** Smaller additions users will look for. Name the feature ("Sonosphere and teal.fm scrobbling"), not the work.
- **Fixes.** Two to four lines covering broken things users hit ("Cast, DLNA and Sonos playback work again"). Don't list individual bugs.
- Every Highlights, New features and Fixes line ends with the logins of everyone whose PRs it covers, in parentheses, the biggest contributor first.
- Sort new contributors by PR number. Join the last with "and". Omit the line when there are none.
- End with `Full changelog: https://github.com/MetrolistGroup/Metrolist/compare/<previous tag>...vX.Y.Z`. Use `/commits/vX.Y.Z` instead when there is no earlier tag to compare with. It counts toward the 2000 characters.

## Style

- Write for users, not for the commit log. Leave out minor features and fixes, internal changes and anything a user would not notice. A shorter changelog that names what people care about beats a complete one.
- Say where a feature lives when the name alone doesn't ("Like button in place of Previous in Android media controls", not "Swap Previous for Like").
- Describe what changed, not what the PR title suggests. Read the PR body before summarizing: a feature that extends an existing one is not a new feature ("AI song detection also uses YouTube Music's label", not "Hide AI-generated songs").
- Name every part users get ("API and MCP server", not just "MCP server").
- Call out redesigns of things users already know ("Redesigned Windows installer built with WinUI 3").
- Vary the wording in Fixes. Say what works now ("Cast playback works again", "Android audio no longer stalls") instead of starting every line with "Fixed".
- Don't list platform plumbing users never see, such as proxy authentication, certificate stores or build fixes.
- Short lines, sentence case, no trailing periods on list items.
- No emoji, em dashes or bold. Follow `skills/unslop/SKILL.md`.
- Credit only people whose merged work the line describes. Never guess a login.

## F-Droid text

Plain text list without HTML or Markdown, because the F-Droid app prints it as is. One `• ` item per line with no trailing period, and no mentions or links. List Android changes only: the headline first, then the next biggest changes and the main fixes. Leave out desktop and iOS changes. End with a newline.

## Check

```bash
.github/scripts/parse_changelog.sh vX.Y.Z | wc -m              # under 2000
wc -m fastlane/metadata/android/en-US/changelogs/<code>.txt    # 500 or fewer
```

If the entry is too long, merge feature lines and shorten wording before dropping a change. Never drop contributor credits or new contributors to fit.
