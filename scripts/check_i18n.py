#!/usr/bin/env python3
"""i18n guard (v0.6.3 PR3): values <-> values-vi parity + no hardcoded
Vietnamese diacritics in Kotlin code.

Checks:
  1. Same set of <string> keys in res/values/strings.xml (English default)
     and res/values-vi/strings.xml (Vietnamese), and same <plurals> names
     with the same quantities.
  2. Placeholder signatures match per key (%1$s / %2$d / bare %s ...),
     compared positionally.
  3. No Vietnamese diacritic characters in code portions of
     app/src/main/kotlin/**/*.kt (line/block comments excluded; UI text must
     come from string resources so the system locale can switch it).

Exit code 0 = OK, 1 = violations listed on stdout.
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
EN_PATH = ROOT / "app/src/main/res/values/strings.xml"
VI_PATH = ROOT / "app/src/main/res/values-vi/strings.xml"
KOTLIN_DIR = ROOT / "app/src/main/kotlin"

# Latin-1 supplement letters + Latin Extended-A/B Vietnamese letters +
# Latin Extended Additional (tone marks): covers Vietnamese diacritics.
DIACRITICS = re.compile(
    "[\u00C0-\u024F\u1E00-\u1EFF\u0102\u0103\u0110\u0111\u01A0\u01A1\u01AF\u01B0\u01B1]"
)


def load_resources(path):
    root = ET.parse(path).getroot()
    strings, plurals = {}, {}
    for el in root:
        if el.tag == "string":
            strings[el.get("name")] = el.text or ""
        elif el.tag == "plurals":
            plurals[el.get("name")] = {
                item.get("quantity"): (item.text or "")
                for item in el.findall("item")
            }
    return strings, plurals


def placeholder_signature(text):
    """Ordered list of (position, type); bare %s/%d get their occurrence
    index so EN 'a %s b %d' matches VI '%s ... %d' in the same order."""
    sig = []
    bare = 0
    for m in re.finditer(r"%(\d+)\$([sd])|%(?![%\d])([sd])", text):
        if m.group(1) is not None:
            sig.append((int(m.group(1)), m.group(2)))
        else:
            bare += 1
            sig.append((bare, m.group(3)))
    return sig


def strip_comments(src):
    # Remove /* ... */ block comments and // line comments (a // only
    # counts as a comment start when preceded by whitespace/start, so
    # "https://…" inside string literals survives).
    src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
    lines = []
    for line in src.splitlines():
        stripped = line.lstrip()
        if stripped.startswith("//") or stripped.startswith("*"):
            lines.append("")
            continue
        lines.append(re.sub(r"\s//.*$", "", line))
    return lines


def main():
    errors = []
    en_strings, en_plurals = load_resources(EN_PATH)
    vi_strings, vi_plurals = load_resources(VI_PATH)

    for name in sorted(set(en_strings) ^ set(vi_strings)):
        errors.append(f"string key mismatch: {name} "
                      f"(en={'yes' if name in en_strings else 'no'}, "
                      f"vi={'yes' if name in vi_strings else 'no'})")
    for name in sorted(set(en_plurals) ^ set(vi_plurals)):
        errors.append(f"plurals key mismatch: {name}")
    for name in set(en_strings) & set(vi_strings):
        if placeholder_signature(en_strings[name]) != placeholder_signature(vi_strings[name]):
            errors.append(
                f"placeholder mismatch in string '{name}': "
                f"en={placeholder_signature(en_strings[name])} "
                f"vi={placeholder_signature(vi_strings[name])}")
    for name in set(en_plurals) & set(vi_plurals):
        if set(en_plurals[name]) != set(vi_plurals[name]):
            errors.append(f"plurals '{name}' quantity mismatch: "
                          f"en={sorted(en_plurals[name])} vi={sorted(vi_plurals[name])}")
            continue
        for q in en_plurals[name]:
            if placeholder_signature(en_plurals[name][q]) != placeholder_signature(vi_plurals[name][q]):
                errors.append(f"placeholder mismatch in plurals '{name}'[{q}]")

    for kt in sorted(KOTLIN_DIR.rglob("*.kt")):
        lines = strip_comments(kt.read_text(encoding="utf-8"))
        for i, line in enumerate(lines, 1):
            if DIACRITICS.search(line):
                errors.append(f"Vietnamese diacritics in code: "
                              f"{kt.relative_to(ROOT)}:{i}: {line.strip()[:120]}")

    if errors:
        print("i18n check FAILED:")
        for e in errors:
            print(" -", e)
        return 1
    print(f"i18n OK: {len(en_strings)} strings + {len(en_plurals)} plurals "
          f"in parity (en/vi), placeholders match, "
          f"no Vietnamese diacritics in Kotlin code.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
