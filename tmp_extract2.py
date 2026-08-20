#!/usr/bin/env python3
path = "/tmp/qodercli_strings.txt"
keywords = ["runHeadlessSession", "HeadlessSession", "inputFormat:\"stream-json\"", "session_message", "type:\"initialize\"", "includePartialMessages"]
context = 2000  # chars before/after
max_lines = 50

with open(path, "r", encoding="utf-8", errors="ignore") as f:
    content = f.read()

for kw in keywords:
    idx = content.find(kw)
    if idx == -1:
        print(f"NOT FOUND: {kw}")
        continue
    start = max(0, idx - context)
    end = min(len(content), idx + len(kw) + context)
    snippet = content[start:end]
    print(f"\n===== {kw} =====")
    print(snippet)
