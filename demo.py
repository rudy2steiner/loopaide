#!/usr/bin/env python3
"""统计文本文件的词频，按出现次数从高到低输出前 N 个词。

用法:
    python3 demo.py <file> [-n 10]
"""

import argparse
import re
from collections import Counter
from pathlib import Path


def tokenize(text: str) -> list[str]:
    """按非字母数字切分，统一转小写后返回单词列表。"""
    return [w for w in re.split(r"[^0-9a-zA-Z]+", text.lower()) if w]


def top_words(path: Path, n: int) -> list[tuple[str, int]]:
    text = path.read_text(encoding="utf-8")
    return Counter(tokenize(text)).most_common(n)


def main() -> None:
    parser = argparse.ArgumentParser(description="词频统计")
    parser.add_argument("file", type=Path, help="要统计的文本文件")
    parser.add_argument("-n", "--top", type=int, default=10, help="输出前 N 个词，默认 10")
    args = parser.parse_args()

    if not args.file.is_file():
        raise SystemExit(f"文件不存在: {args.file}")

    for word, count in top_words(args.file, args.top):
        print(f"{count:>6}  {word}")


if __name__ == "__main__":
    main()
