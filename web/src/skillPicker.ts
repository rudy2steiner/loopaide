import type { SkillInfo } from "./api";
import { filterCiteFiles } from "./cite";

export function slashQuery(text: string, caret: number): string | null {
  const range = slashRange(text, caret);
  return range ? text.slice(range.start + 1, range.end) : null;
}

export function insertSkillToken(
  text: string,
  name: string,
  caret: number,
): { text: string; caret: number } {
  const token = `/${name} `;
  const range = slashRange(text, caret);
  if (!range) {
    const pos = Math.max(0, Math.min(caret, text.length));
    const before = text.slice(0, pos);
    const after = text.slice(pos);
    const pad = before.length > 0 && !/\s$/.test(before) ? " " : "";
    const insert = pad + token;
    return { text: before + insert + after, caret: before.length + insert.length };
  }
  const next = text.slice(0, range.start) + token + text.slice(range.end);
  return { text: next, caret: range.start + token.length };
}

export function filterSkills(skills: SkillInfo[], query: string): SkillInfo[] {
  const q = query.trim().toLowerCase();
  if (!q) return skills;
  return skills.filter(
    (skill) =>
      skill.name.toLowerCase().includes(q) ||
      (skill.description || "").toLowerCase().includes(q),
  );
}

export function skillHighlightParts(
  text: string,
  skills: SkillInfo[],
): { text: string; skill: boolean }[] {
  if (!text) return [];
  const names = new Set(skills.map((skill) => skill.name));
  const re = /(?:^|(?<=\s))\/([A-Za-z0-9_-]+)/g;
  const parts: { text: string; skill: boolean }[] = [];
  let last = 0;
  let m: RegExpExecArray | null;
  while ((m = re.exec(text))) {
    if (!names.has(m[1])) continue;
    const start = m.index;
    const end = start + m[0].length;
    if (start > last) parts.push({ text: text.slice(last, start), skill: false });
    parts.push({ text: text.slice(start, end), skill: true });
    last = end;
  }
  if (last < text.length) parts.push({ text: text.slice(last), skill: false });
  return parts.length ? parts : [{ text, skill: false }];
}

export function skillIdsInMessage(text: string, skills: SkillInfo[]): string[] {
  const byName = new Map<string, SkillInfo[]>();
  for (const skill of skills) {
    const list = byName.get(skill.name) ?? [];
    list.push(skill);
    byName.set(skill.name, list);
  }
  const ids: string[] = [];
  const seen = new Set<string>();
  const re = /(?:^|(?<=\s))\/([A-Za-z0-9_-]+)/g;
  let m: RegExpExecArray | null;
  while ((m = re.exec(text))) {
    const matches = byName.get(m[1]) ?? [];
    if (matches.length !== 1 || matches[0].conflict) continue;
    const id = matches[0].id;
    if (seen.has(id)) continue;
    seen.add(id);
    ids.push(id);
  }
  return ids;
}

export function canInvoke(skill: SkillInfo): boolean {
  return !skill.conflict;
}

export type ComposerKeyAction =
  | { type: "skill"; name: string }
  | { type: "file"; path: string }
  | { type: "submit" }
  | { type: "none" };

export function composerKeyAction(
  key: string,
  slash: string | null,
  at: string | null,
  skills: SkillInfo[],
  files: { path: string }[],
): ComposerKeyAction {
  if (key !== "Enter") return { type: "none" };
  if (slash !== null) {
    const skill = filterSkills(skills, slash).find(canInvoke);
    return skill ? { type: "skill", name: skill.name } : { type: "none" };
  }
  if (at !== null) {
    const file = filterCiteFiles(files, at)[0];
    return file ? { type: "file", path: file.path } : { type: "none" };
  }
  return { type: "submit" };
}

export function skillSourceHint(text: string, skills: SkillInfo[]): string | null {
  const byName = new Map<string, SkillInfo[]>();
  for (const skill of skills) {
    const list = byName.get(skill.name) ?? [];
    list.push(skill);
    byName.set(skill.name, list);
  }
  const parts: string[] = [];
  const seen = new Set<string>();
  const re = /(?:^|(?<=\s))\/([A-Za-z0-9_-]+)/g;
  let m: RegExpExecArray | null;
  while ((m = re.exec(text))) {
    const name = m[1];
    if (seen.has(name)) continue;
    seen.add(name);
    const matches = byName.get(name) ?? [];
    if (matches.length === 0) continue;
    if (matches.length !== 1 || matches[0].conflict) {
      parts.push(`/${name}：名称冲突，无法调用`);
    }
  }
  return parts.length ? parts.join("；") : null;
}

function slashRange(text: string, caret: number): { start: number; end: number } | null {
  const pos = Math.max(0, Math.min(caret, text.length));
  let start = pos;
  while (start > 0 && /[A-Za-z0-9_-]/.test(text.charAt(start - 1))) start--;
  if (start > 0 && text.charAt(start - 1) === "/") start--;
  if (start >= text.length || text.charAt(start) !== "/") return null;
  if (start > 0 && !/\s/.test(text.charAt(start - 1))) return null;
  let end = start + 1;
  while (end < text.length && /[A-Za-z0-9_-]/.test(text.charAt(end))) end++;
  if (pos < start || pos > end) return null;
  return { start, end };
}
