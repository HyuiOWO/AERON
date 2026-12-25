#!/usr/bin/env python3
"""Static guard (v0.7.3 PR2): no emoji / keyboard-symbol characters used
as icons anywhere in shipped UI code or resources.

Scope: Kotlin under ui/ and browser/, plus res/values*/strings.xml and
res/drawable*.xml. Forbidden codepoint ranges: pictographs/emoticons/
supplemental symbols, misc symbols + dingbats, misc technical, arrows,
geometric shapes, misc symbols & arrows block. Plain text values like
the multiplication sign (U+00D7) are outside these ranges and allowed.
Comments in out-of-scope files (app bootstrap) are not scanned.
"""
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN = os.path.join(ROOT, "app", "src", "main")

def in_scope(path):
    rel = os.path.relpath(path, MAIN).replace(os.sep, "/")
    if rel.endswith(".kt"):
        return rel.startswith(("kotlin/com/aeron/browser/ui/", "kotlin/com/aeron/browser/browser/"))
    if rel.endswith(".xml"):
        return rel.startswith(("res/values", "res/drawable"))
    return False

RANGES = [
    (0x1F000, 0x1FAFF),  # pictographs, emoticons, supplemental symbols
    (0x2600, 0x26FF),    # miscellaneous symbols
    (0x2700, 0x27BF),    # dingbats
    (0x2300, 0x23FF),    # miscellaneous technical
    (0x2190, 0x21FF),    # arrows
    (0x25A0, 0x25FF),    # geometric shapes
    (0x2B00, 0x2BFF),    # misc symbols and arrows
]

def main():
    hits = []
    for dirpath, _, files in os.walk(MAIN):
        for name in files:
            path = os.path.join(dirpath, name)
            if not in_scope(path):
                continue
            with open(path, encoding="utf-8", errors="replace") as fh:
                for lineno, line in enumerate(fh, 1):
                    for ch in line:
                        if any(lo <= ord(ch) <= hi for lo, hi in RANGES):
                            hits.append((path, lineno, ch, line.strip()))
                            break
    if hits:
        print("FAIL: emoji/symbol characters in UI code (use vector icons):")
        for path, lineno, ch, line in hits:
            rel = os.path.relpath(path, ROOT)
            print(f"  {rel}:{lineno} U+{ord(ch):04X} {ch!r} :: {line[:100]}")
        return 1
    print("emoji-icon scan OK: no emoji/symbol icons in UI code or resources")
    return 0

if __name__ == "__main__":
    sys.exit(main())
