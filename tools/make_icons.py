#!/usr/bin/env python3
"""Converts @mdi/js (mdi.js) into assets/mdi.txt: one 'PascalName<TAB>svg-path' line per icon.
Usage: make_icons.py path/to/mdi.js out/mdi.txt"""
import re
import sys

src, out = sys.argv[1], sys.argv[2]
n = 0
with open(src, encoding="utf-8") as f, open(out, "w", encoding="utf-8") as o:
    for line in f:
        m = re.match(r'export var mdi(\w+) = "([^"]+)";', line)
        if m:
            o.write(m.group(1) + "\t" + m.group(2) + "\n")
            n += 1
print(n, "icons")
