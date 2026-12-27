#!/usr/bin/env python3
"""Reject translated store descriptions that a change replaces with the English source.

Crowdin clears the translation of every source line that changes in a text file, then
exports the English line in its place.
"""
import argparse
import subprocess
import sys

LISTINGS = "fastlane/metadata/android"
FILES = ("full_description.txt", "short_description.txt")


def listings(revision):
    paths = subprocess.check_output(
        ["git", "ls-tree", "-r", "--full-tree", "--name-only", "-z", revision, f"{LISTINGS}/"], text=True,
    ).split("\0")
    return {
        path: subprocess.check_output(["git", "show", f"{revision}:{path}"], text=True).strip()
        for path in paths if path.endswith(tuple(f"/{name}" for name in FILES))
    }


def lost_translations(before, after, branch):
    for path, text in sorted(after.items()):
        source = f"{LISTINGS}/en-US/{path.rsplit('/', 1)[1]}"
        # A sync branch can carry an older source than its base, so match the English of every side.
        english = {before[source], after[source], branch[source]}
        if path in before and before[path] not in english and text in english:
            yield path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("base", help="Commit to compare with")
    parser.add_argument("head", nargs="?", default="HEAD", help="Commit to check, HEAD by default")
    parser.add_argument("--branch", help="Head of the pull request when the checked commit is its merge into the base")
    args = parser.parse_args()
    after = listings(args.head)
    branch = listings(args.branch) if args.branch else after
    lost = list(lost_translations(listings(args.base), after, branch))
    for path in lost:
        print(f"{path}: the translation was replaced with English", file=sys.stderr)
    if lost:
        print("Restore the translations in Crowdin before merging. See docs/strings.md#store-descriptions.", file=sys.stderr)
    return bool(lost)


if __name__ == "__main__":
    sys.exit(main())
