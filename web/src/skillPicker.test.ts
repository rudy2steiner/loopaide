import { describe, expect, it } from "vitest";
import type { SkillInfo } from "./api";
import {
  canInvoke,
  composerKeyAction,
  filterSkills,
  insertSkillToken,
  skillHighlightParts,
  skillIdsInMessage,
  skillSourceHint,
  slashQuery,
} from "./skillPicker";

function skill(partial: Partial<SkillInfo> & Pick<SkillInfo, "id" | "name">): SkillInfo {
  return {
    description: "",
    agentKind: "cursor",
    sourcePath: `/tmp/${partial.name}/SKILL.md`,
    sourceDir: `/tmp/${partial.name}`,
    scope: "workspace",
    conflict: false,
    ...partial,
  };
}

describe("slashQuery", () => {
  it("returns the token after slash at caret", () => {
    expect(slashQuery("/tdd", 4)).toBe("tdd");
    expect(slashQuery("hello /fo", 9)).toBe("fo");
    expect(slashQuery("hello /", 7)).toBe("");
  });

  it("returns null when caret is not in a slash token", () => {
    expect(slashQuery("hello", 5)).toBeNull();
    expect(slashQuery("hello /tdd world", 16)).toBeNull();
    expect(slashQuery("foo/bar", 4)).toBeNull();
  });
});

describe("insertSkillToken", () => {
  it("replaces the current slash token and adds a trailing space so the picker closes", () => {
    const next = insertSkillToken("hello /fo", "foo", 9);
    expect(next.text).toBe("hello /foo ");
    expect(next.caret).toBe(next.text.length);
    expect(slashQuery(next.text, next.caret)).toBeNull();
  });

  it("inserts at caret when no slash token is active", () => {
    const next = insertSkillToken("hello", "foo", 5);
    expect(next.text).toBe("hello /foo ");
    expect(next.caret).toBe(next.text.length);
  });
});

describe("composerKeyAction", () => {
  const skills = [
    skill({ id: "1", name: "opsx-propose" }),
    skill({ id: "2", name: "opsx-explore" }),
    skill({ id: "3", name: "openspec-propose" }),
    skill({ id: "4", name: "dup", conflict: true }),
  ];

  it("selects the first matching skill on Enter instead of submitting", () => {
    expect(composerKeyAction("Enter", "opsx", null, skills, [])).toEqual({
      type: "skill",
      name: "opsx-propose",
    });
  });

  it("does not submit while the skill picker is open", () => {
    expect(composerKeyAction("Enter", "zzz", null, skills, [])).toEqual({ type: "none" });
    expect(composerKeyAction("Enter", "", null, [skills[3]], [])).toEqual({ type: "none" });
  });
});

describe("skillHighlightParts", () => {
  const skills = [skill({ id: "1", name: "dev-loop-runner" }), skill({ id: "2", name: "tdd" })];

  it("marks a selected catalog skill token for highlight", () => {
    expect(skillHighlightParts("/dev-loop-runner 继续", skills)).toEqual([
      { text: "/dev-loop-runner", skill: true },
      { text: " 继续", skill: false },
    ]);
  });

  it("does not highlight unknown or incomplete slash text", () => {
    expect(skillHighlightParts("/unknown 继续", skills)).toEqual([{ text: "/unknown 继续", skill: false }]);
    expect(skillHighlightParts("/dev-loop", skills)).toEqual([{ text: "/dev-loop", skill: false }]);
  });
});

describe("filterSkills", () => {
  const skills = [
    skill({ id: "1", name: "tdd", description: "write tests first" }),
    skill({ id: "2", name: "review", description: "code review helper" }),
  ];

  it("filters by name and description", () => {
    expect(filterSkills(skills, "tdd").map((s) => s.name)).toEqual(["tdd"]);
    expect(filterSkills(skills, "review helper").map((s) => s.name)).toEqual(["review"]);
    expect(filterSkills(skills, "WRITE").map((s) => s.name)).toEqual(["tdd"]);
  });

  it("matches opsx prefix against opsx-propose, not openspec-propose", () => {
    const catalog = [
      skill({ id: "1", name: "opsx-propose", description: "Propose a new change" }),
      skill({ id: "2", name: "openspec-propose", description: "Propose a new change" }),
    ];
    expect(filterSkills(catalog, "opsx").map((s) => s.name)).toEqual(["opsx-propose"]);
  });
});

describe("skillIdsInMessage", () => {
  const skills = [
    skill({ id: "id-tdd", name: "tdd" }),
    skill({ id: "id-a", name: "dup", conflict: true }),
    skill({ id: "id-b", name: "dup", conflict: true }),
  ];

  it("returns ids for unambiguous tokens still present", () => {
    expect(skillIdsInMessage("/tdd 继续", skills)).toEqual(["id-tdd"]);
    expect(skillIdsInMessage("普通文本", skills)).toEqual([]);
    expect(skillIdsInMessage("/unknown 继续", skills)).toEqual([]);
    expect(skillIdsInMessage("/dup 继续", skills)).toEqual([]);
  });
});

describe("canInvoke", () => {
  it("is false for conflicted skills", () => {
    expect(canInvoke(skill({ id: "1", name: "ok" }))).toBe(true);
    expect(canInvoke(skill({ id: "2", name: "dup", conflict: true }))).toBe(false);
  });
});

describe("skillSourceHint", () => {
  const skills = [
    skill({ id: "id-tdd", name: "tdd", scope: "workspace", sourceDir: "/repo/.cursor/skills/tdd" }),
    skill({ id: "id-a", name: "dup", conflict: true }),
    skill({ id: "id-b", name: "dup", conflict: true }),
  ];

  it("does not dump source path into the composer hint", () => {
    expect(skillSourceHint("/tdd 继续", skills)).toBeNull();
  });

  it("flags conflicted names and ignores unknown slash text", () => {
    expect(skillSourceHint("/dup 看一下", skills)).toBe("/dup：名称冲突，无法调用");
    expect(skillSourceHint("/unknown 普通文本", skills)).toBeNull();
  });
});
