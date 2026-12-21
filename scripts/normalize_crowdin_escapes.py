#!/usr/bin/env python3
"""Keep translated Crowdin changes and convert Android XML escapes for Compose."""
from copy import deepcopy
from difflib import SequenceMatcher
from io import BytesIO
from pathlib import Path
import re
import subprocess
from xml.etree import ElementTree as ET

from check_translation_mechanics import CATEGORIES, locale_for_directory, read_catalog
from find_unused_strings import CATALOG, ROOT, prune_xml, resource_spans

LISTINGS = Path("fastlane/metadata/android")
ET.register_namespace("tools", "http://schemas.android.com/tools")


def normalize(text):
    text = text.replace(r"\u0027", "'").replace(r"\u0022", '"')
    # %%1$d is a literal percent followed by an indexed argument.
    text = re.sub(r"""\\+(['"]|%(?=\d+\$[ds]))""", r"\1", text)
    text = re.sub(r"^\\([@?])", r"\1", text)
    return re.sub(r"%%(?!\d+\$[ds])", "%", text)


def forms(element):
    if element is None:
        return {}
    if element.tag == "plurals":
        return {item.get("quantity"): "".join(item.itertext()) for item in element}
    return {None: "".join(element.itertext())}


def source_values(*catalogs):
    source = {}
    for catalog in catalogs:
        for name, entry in catalog.items():
            texts = source.setdefault(name, set())
            for value in forms(entry).values():
                texts.add(normalize(value))
    return source


def normalize_catalog(data, previous, source, directory):
    old = read_catalog(BytesIO(previous)) if previous else {}
    exported = read_catalog(BytesIO(data))
    categories = CATEGORIES.get(locale_for_directory(directory))
    changes = {}
    for key, entry in exported.items():
        for node in entry.iter():
            if node.text:
                node.text = normalize(node.text)
            if node is not entry and node.tail:
                node.tail = normalize(node.tail)
        values = forms(entry)
        before = forms(old.get(key))
        # Crowdin repeats English "other" for extra plural categories.
        if not any(values.values()) or set(values.values()) <= source.get(key, set()):
            continue
        if entry.tag == "plurals" and categories == {"one", "many", "other"} and set(values) == {"one", "other"}:
            # Android exports omit the CLDR million form for these locales.
            if "many" in before and before["many"] != before.get("other"):
                many = deepcopy(old[key].find("item[@quantity='many']"))
            else:
                many = deepcopy(entry.find("item[@quantity='other']"))
                many.set("quantity", "many")
            entry.insert(1, many)
        if forms(entry) == before:
            continue
        entry.tail = None
        ET.indent(entry, space="    ", level=1)
        changes[key] = ET.tostring(entry, encoding="utf-8", short_empty_elements=False)

    # An omitted key was withdrawn. Only an explicit English fallback keeps its old translation.
    omitted = old.keys() - exported.keys()
    if omitted:
        previous = prune_xml(previous, omitted)
    # Keep the original credits, ordering, comments and unchanged translations byte for byte.
    if not changes:
        return previous
    return update_catalog(previous, changes)


def update_catalog(previous, changes):
    result = previous or b'<?xml version="1.0" encoding="utf-8"?>\n<resources>\n</resources>\n'
    offset = 0
    parts = []
    for name, start, end in resource_spans(result, set(changes)):
        parts.extend((result[offset:start], changes.pop(name)))
        offset = end
    parts.append(result[offset:])
    result = b"".join(parts)
    if changes:
        if b"</resources>" not in result:
            result = re.sub(rb"(<resources\b[^>]*)/>", rb"\1></resources>", result, count=1)
        closing = result.rindex(b"</resources>")
        additions = b"".join(b"    " + item + b"\n" for item in changes.values())
        result = result[:closing] + additions + result[closing:]
    return result


def normalize_listing(data, previous, source):
    english = set(source.splitlines()) - {b""}
    lines = data.splitlines()
    old = previous.splitlines()
    # Existing shared lines, such as product names, are not new fallbacks.
    if not english.difference(old).intersection(lines):
        return data
    content = [line for line in lines if line.strip()]
    if content and sum(line in english for line in content) * 2 > len(content):
        return previous

    # Restore a translated line only when unchanged neighbors identify its position.
    for tag, i, j, start, end in SequenceMatcher(None, old, lines).get_opcodes():
        if tag == "replace" and j - i == end - start == 1 and lines[start] in english:
            lines[start] = old[i]
    return b"\n".join(lines) + (b"\n" if data.endswith(b"\n") else b"")


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT)


def main():
    base = git("merge-base", "origin/main", "HEAD").decode().strip()
    sources = [read_catalog(ROOT / CATALOG / "values/strings.xml")]
    # The English export can contain newer source strings than the branch's base.
    english = ROOT / CATALOG / "values-en/strings.xml"
    if english.exists():
        sources.append(read_catalog(english))
    source = source_values(*sources)
    paths = git("diff", "--no-renames", "--name-status", "--diff-filter=AM", "-z", base, "--",
                f":(glob){CATALOG}/values-*/strings.xml", f":(glob){LISTINGS}/*/*_description.txt")
    fields = iter(paths.decode().split("\0")[:-1])
    for status in fields:
        name = next(fields)
        path = ROOT / name
        original = path.read_bytes()
        previous = git("show", f"{base}:{name}") if status == "M" else b""
        if path.name == "strings.xml":
            updated = normalize_catalog(original, previous, source, path.parent.name)
        else:
            listing = ROOT / LISTINGS / "en-US" / path.name
            if path == listing:
                continue
            updated = normalize_listing(original, previous, listing.read_bytes())
        if original != updated:
            if updated:
                path.write_bytes(updated)
            else:
                path.unlink()
            print(f"normalized {name}")


if __name__ == "__main__":
    main()
