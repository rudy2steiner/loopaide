import type { WorkspaceEntry } from "./api";

function fileName(entry: WorkspaceEntry): string {
  return (entry.name || entry.path.split("/").filter(Boolean).pop() || "").toLowerCase();
}

function isReadme(entry: WorkspaceEntry): boolean {
  const name = fileName(entry);
  return name === "readme" || name.startsWith("readme.");
}

export function pickDefaultFile(entries: WorkspaceEntry[], selected = ""): string | undefined {
  if (selected.trim()) return undefined;
  const files = entries.filter((entry) => !entry.dir);
  return (files.find(isReadme) || files[0])?.path;
}

export function parentDir(path: string): string {
  const parts = path.split("/").filter(Boolean);
  parts.pop();
  return parts.join("/");
}

/** Directories that must be expanded to show `path` in the tree. */
export function ancestorDirs(path: string): string[] {
  const parts = path.split("/").filter(Boolean);
  if (parts.length <= 1) return [""];
  parts.pop();
  const dirs = [""];
  let acc = "";
  for (const part of parts) {
    acc = acc ? `${acc}/${part}` : part;
    dirs.push(acc);
  }
  return dirs;
}

export function joinPath(dir: string, name: string): string {
  const left = dir.replace(/\/+$/, "");
  const right = name.replace(/^\/+/, "");
  if (!left) return right;
  if (!right) return left;
  return `${left}/${right}`;
}

export function validFileName(name: string): boolean {
  const trimmed = name.trim();
  if (!trimmed || trimmed === "." || trimmed === "..") return false;
  return !/[\\/:*?"<>|]/.test(trimmed);
}

export type TreeMenuItem = { id: string; label: string };

export function treeMenuItems(path: string, dir: boolean): TreeMenuItem[] {
  const items: TreeMenuItem[] = [];
  if (dir) {
    items.push({ id: "new-file", label: "新建文件" }, { id: "new-folder", label: "新建文件夹" });
  }
  if (path) {
    items.push({ id: "rename", label: "重命名" }, { id: "delete", label: "删除" });
  }
  items.push(
    { id: "terminal", label: "在终端中打开" },
    { id: "reveal", label: "在 Finder 中显示" },
    { id: "copy-abs", label: "复制路径" },
    { id: "copy-rel", label: "复制相对路径" },
  );
  return items;
}

export function workspaceCopyPaths(cwd: string, rel: string): { abs: string; rel: string } {
  if (!rel) return { abs: cwd, rel: "." };
  return { abs: cwd ? `${cwd}/${rel}` : rel, rel };
}
