import type { ChangeFile } from "./api";

export function gitLetter(status?: string): string {
  const s = (status ?? "  ").padEnd(2, " ").slice(0, 2);
  if (s === "??") return "U";
  const mark = s[1] !== " " && s[1] !== "?" ? s[1] : s[0];
  if (mark === "A" || mark === "D" || mark === "R" || mark === "C") return mark;
  if (mark === "?" || mark === "U") return "U";
  return "M";
}

export function splitChanges(files: ChangeFile[]): { staged: ChangeFile[]; unstaged: ChangeFile[] } {
  const staged: ChangeFile[] = [];
  const unstaged: ChangeFile[] = [];
  for (const file of files) {
    const s = (file.status ?? "  ").padEnd(2, " ").slice(0, 2);
    if (s[0] !== " " && s[0] !== "?") staged.push(file);
    if (s === "??" || (s[1] !== " " && s[1] !== "?")) unstaged.push(file);
  }
  return { staged, unstaged };
}
