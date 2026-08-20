#!/usr/bin/env python3
"""监听目录，打印文件新增 / 修改 / 删除事件。

用法:
    python3 watcher.py <目录> [-i 秒数]
"""

import argparse
import time
from pathlib import Path


def snapshot(directory: Path) -> dict[Path, tuple[int, float]]:
    """返回 {文件: (大小, 修改时间)} 快照。"""
    return {
        p: (p.stat().st_size, p.stat().st_mtime)
        for p in directory.iterdir()
        if p.is_file()
    }


def main() -> None:
    parser = argparse.ArgumentParser(description="目录文件变更监听")
    parser.add_argument("dir", type=Path, help="要监听的目录")
    parser.add_argument("-i", "--interval", type=float, default=1.0, help="轮询间隔秒数")
    args = parser.parse_args()

    if not args.dir.is_dir():
        raise SystemExit(f"不是目录: {args.dir}")

    print(f"监听 {args.dir}（每 {args.interval}s），Ctrl+C 退出")
    previous = snapshot(args.dir)
    try:
        while True:
            time.sleep(args.interval)
            current = snapshot(args.dir)
            for path, info in current.items():
                if path not in previous:
                    print(f"+ 新增 {path.name}（{info[0]} bytes）")
                elif previous[path] != info:
                    print(f"~ 修改 {path.name}")
            for path in set(previous) - set(current):
                print(f"- 删除 {path.name}")
            previous = current
    except KeyboardInterrupt:
        print("\n已停止")


if __name__ == "__main__":
    main()
