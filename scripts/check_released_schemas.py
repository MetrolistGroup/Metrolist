#!/usr/bin/env python3
"""Reject changes to Room schemas that a stable release already shipped.

Room refuses to open a database whose schema changed without a new version, so an
edited export means that updating from that release would crash.
"""
import re
import subprocess
import sys

SCHEMAS = "shared/schemas/com.metrolist.shared.db.MusicDatabase"


def git(*arguments):
    return subprocess.check_output(["git", *arguments], text=True)


def exported_schemas(revision):
    listing = git("ls-tree", "--full-tree", revision, f"{SCHEMAS}/")
    return {path: entry.split()[2] for entry, path in (line.split("\t") for line in listing.splitlines())}


def main():
    current = exported_schemas("HEAD")
    released = [tag for tag in git("tag", "--list").split() if re.fullmatch(r"v\d+\.\d+\.\d+", tag)]
    checked = 0
    errors = {}
    for tag in released:
        schemas = exported_schemas(tag)
        checked += bool(schemas)
        for path, blob in schemas.items():
            if current.get(path) != blob:
                errors.setdefault(path, tag)
    if not checked:
        sys.exit("No stable release tag with exported schemas. Fetch the repository tags first.")
    for path, tag in sorted(errors.items()):
        print(f"{path}: differs from {tag}. Restore it and add a new database version with a migration.", file=sys.stderr)
    return bool(errors)


if __name__ == "__main__":
    sys.exit(main())
