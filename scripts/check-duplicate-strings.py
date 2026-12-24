#!/usr/bin/env python3
"""Fail if any string resource key is defined twice in the same locale.

Compose Multiplatform resources resolve lazily: a duplicated key only
crashes when a screen that reads it opens
(IllegalStateException: Resource with ID='string:...' has more than one
file). That shipped once (live_tv_sports_* in values-pt-rBR, 2026-12-24),
so check every locale up front instead.

Usage: python3 scripts/check-duplicate-strings.py [repo-root]
Exit code 1 when duplicates are found, 0 when clean.
"""

import collections
import os
import re
import sys

RESOURCE = re.compile(r'<(string|string-array|plurals)\s+[^>]*\bname="([^"]+)"')
SKIP_DIRS = {".git", "build", ".gradle", "node_modules"}


def iter_value_files(root):
    for dirpath, dirnames, filenames in os.walk(root):
        dirnames[:] = [d for d in dirnames if d not in SKIP_DIRS]
        parts = os.path.relpath(dirpath, root).split(os.sep)
        if not parts[-1].startswith("values"):
            continue
        # Only resource value folders: .../composeResources/values-xx or
        # .../res/values-xx. The parent folder names the resource set, so
        # the same key in two different modules is not a duplicate.
        if len(parts) < 2 or parts[-2] not in ("composeResources", "res"):
            continue
        resource_set = os.sep.join(parts[:-1])
        locale = parts[-1]
        for name in filenames:
            if name.endswith(".xml"):
                yield resource_set, locale, os.path.join(dirpath, name)


def main():
    root = os.path.abspath(sys.argv[1] if len(sys.argv) > 1 else ".")
    seen = collections.defaultdict(list)
    for resource_set, locale, path in iter_value_files(root):
        with open(path, encoding="utf-8", errors="replace") as handle:
            text = handle.read()
        for match in RESOURCE.finditer(text):
            key = (resource_set, locale, match.group(1), match.group(2))
            seen[key].append(os.path.relpath(path, root))

    duplicates = {key: files for key, files in seen.items() if len(files) > 1}
    if not duplicates:
        print("No duplicate string resource keys.")
        return 0

    print(f"{len(duplicates)} duplicated string resource key(s):")
    for (resource_set, locale, kind, name), files in sorted(duplicates.items()):
        print(f"  {locale} {kind}:{name} [{resource_set}]")
        for path in files:
            print(f"    {path}")
    return 1


if __name__ == "__main__":
    sys.exit(main())
