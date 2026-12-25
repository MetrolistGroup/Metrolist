#!/usr/bin/env python3
"""Show the MusicHunt name in the string catalogs. Rerun after merging upstream Metrolist changes."""
from pathlib import Path
import re

CATALOGS = Path(__file__).resolve().parents[1] / "shared/src/commonMain/composeResources"
# These credit the original project or refer to its older versions and community.
KEEP = {
    "account_menu_license",
    "classic_recommendations_desc",
    "classic_recommendations_desc_desktop",
    "credits_creator",
    "credits_license_desc",
    "discord_button2_text_default",
    "equalizer_usage_warning",
    "onboarding_migration_description",
    "support_prompt_message",
}
ENTRY = re.compile(r'<(string|plurals|string-array)\s[^>]*?name="([^"]+)"[^>]*?>.*?</\1>', re.DOTALL)


def rebrand(text: str) -> str:
    def replace(match: re.Match) -> str:
        entry = match.group(0)
        if match.group(2) in KEEP:
            return entry
        opening, body = entry.split(">", 1)
        return opening + ">" + re.sub(r"Metrolist(?!Group)", "MusicHunt", body)

    return ENTRY.sub(replace, text)


def main() -> None:
    for catalog in sorted(CATALOGS.glob("values*/strings.xml")):
        original = catalog.read_bytes().decode("utf-8")
        updated = rebrand(original)
        if updated != original:
            catalog.write_bytes(updated.encode("utf-8"))


if __name__ == "__main__":
    main()
