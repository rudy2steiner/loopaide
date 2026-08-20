#!/usr/bin/env python3
import sys

path = "/tmp/qodercli_strings.txt"
keywords = ["runHeadlessSession", "HeadlessSession", "session_message", "initialize", "includePartialMessages"]
window = 500
max_print = 3000

with open(path, "r", encoding="utf-8", errors="ignore") as f:
    lines = f.readlines()

found = set()
for i, line in enumerate(lines):
    if any(k in line for k in keywords):
        for j in range(max(0, i-1), min(len(lines), i+2)):
            if j not in found:
                found.add(j)

for idx in sorted(found):
    line = lines[idx]
    snippet = line[:max_print] + ("...\n" if len(line) > max_print else "")
    print(f"--- line {idx+1} ---")
    print(snippet)
