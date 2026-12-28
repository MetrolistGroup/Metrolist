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


def english_versions(revisions, source):
    commits = subprocess.check_output(
        ["git", "log", "-m", "--full-history", "--diff-filter=d", "--format=%H", *revisions, "--", f":/{source}"], text=True,
    ).split()
    return {subprocess.check_output(["git", "show", f"{commit}:{source}"], text=True).strip() for commit in commits}


def lost_translations(base, head):
    before, after = listings(base), listings(head)
    # A sync branch can carry an older or newer source than its base, so match every English text the file ever had.
    english = {name: english_versions((base, head), f"{LISTINGS}/en-US/{name}") for name in FILES}
    for path, text in sorted(after.items()):
        versions = english[path.rsplit("/", 1)[1]]
        if path in before and before[path] not in versions and text in versions:
            yield path


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("base", help="Commit to compare with")
    parser.add_argument("head", nargs="?", default="HEAD", help="Commit to check, HEAD by default")
    args = parser.parse_args()
    lost = list(lost_translations(args.base, args.head))
    for path in lost:
        print(f"{path}: the translation was replaced with English", file=sys.stderr)
    if lost:
        print("Restore the translations in Crowdin before merging. See docs/strings.md#store-descriptions.", file=sys.stderr)
    return bool(lost)


if __name__ == "__main__":
    sys.exit(main())
