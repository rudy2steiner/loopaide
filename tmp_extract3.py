#!/usr/bin/env python3
path = "/tmp/qodercli_strings.txt"
content = open(path, "r", encoding="utf-8", errors="ignore").read()

# Find first occurrence of "class HeadlessSession" or "function.*HeadlessSession"
for kw in ["class HeadlessSession", "function zfB", "HeadlessSession=class", "HeadlessSession"]:
    idx = content.find(kw)
    if idx != -1:
        print(f"===== Found '{kw}' at {idx} =====")
        start = max(0, idx - 2000)
        end = min(len(content), idx + 20000)
        print(content[start:end])
        break
