#!/usr/bin/env python3
"""Print the JavaScript for Crowdin's Custom Post-Export Processor."""
import json
from pathlib import Path
from xml.etree import ElementTree

from check_translation_mechanics import CATEGORIES, locale_for_directory

RESOURCES = Path(__file__).resolve().parents[1] / "shared/src/commonMain/composeResources"


def plural_rules():
    # Crowdin's sandbox can't read the previous export. Compile only distinct million forms.
    for path in sorted(RESOURCES.glob("values-*/strings.xml")):
        directory = path.parent.name
        if CATEGORIES.get(locale_for_directory(directory)) != {"one", "many", "other"}:
            continue
        language = directory.removeprefix("values-").replace("-r", "-")
        for plural in ElementTree.parse(path).findall("plurals"):
            items = {}
            for item in plural.findall("item"):
                item.tail = None
                items[item.get("quantity")] = ElementTree.tostring(item, encoding="unicode")
            if "many" not in items or "other" not in items:
                continue
            if items["many"] == items["other"].replace('quantity="other"', 'quantity="many"', 1):
                continue
            yield (f'    if (languageId === {json.dumps(language)} && name === {json.dumps(plural.get("name"))}'
                   f' && other === {json.dumps(items["other"])}) return {json.dumps(items["many"])};')


if __name__ == "__main__":
    template = Path(__file__).with_name("crowdin-post-export.js").read_text(encoding="utf-8")
    print(template.replace("    // Generated plural rules", "\n".join(plural_rules())), end="")
