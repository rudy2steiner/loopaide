export type ActingEvent = {
  tool?: string;
  type?: string;
  path?: string;
  totalLines?: number;
  startLine?: number;
  endLine?: number;
  text?: string;
  activity?: string;
};

export type ActingGroup<T extends ActingEvent = ActingEvent> = {
  key: string;
  verb: string;
  detail: string;
  items: T[];
};

function actingTool(event: ActingEvent): string {
  return (event.tool || "").toLowerCase();
}

function isAskActing(event: ActingEvent): boolean {
  const tool = actingTool(event);
  return (
    tool.includes("askquestion")
    || (event.activity || "").startsWith("等待用户回答")
    || (event.activity || "").startsWith("等待用户确认")
  );
}

export function actingGroupKey(event: ActingEvent): string {
  const tool = actingTool(event);
  if (tool.includes("mcp")) return `mcp:${event.text || event.activity || tool}`;
  if (isAskActing(event)) return `ask:${event.text || event.activity || ""}`;
  if (tool.includes("read")) return "read";
  if (tool.includes("write")) return "write";
  if (tool.includes("edit") || tool.includes("strreplace")) return "edit";
  if (tool.includes("grep") || tool.includes("glob") || tool.includes("search") || tool.includes("explore")) {
    return "search";
  }
  if (tool.includes("shell") || tool.includes("bash")) return `shell:${event.text || ""}`;
  if (tool.includes("todo")) return `todo:${event.text || ""}`;
  if (tool.includes("switchmode")) return `mode:${event.text || ""}`;
  if (tool.includes("task") || tool.includes("subagent")) return `task:${event.text || ""}`;
  return `other:${tool || event.text || "tool"}`;
}

function counted(n: number, one: string, many: string): string {
  return `${n} ${n === 1 ? one : many}`;
}

function fileBase(path: string): string {
  const parts = path.split(/[/\\]/).filter(Boolean);
  return parts[parts.length - 1] || path;
}

function readRange(event: ActingEvent): string {
  if (event.startLine != null && event.endLine != null) {
    return ` L${event.startLine}-${event.endLine}`;
  }
  if (event.startLine != null) return ` L${event.startLine}`;
  if (event.totalLines != null) return ` L1-${event.totalLines}`;
  return "";
}

function genericMcp(tool: string): boolean {
  return !tool || tool === "mcp" || tool.includes("callmcptool");
}

function isSearchTool(event: ActingEvent): boolean {
  const tool = actingTool(event);
  return tool.includes("grep") || tool.includes("glob") || tool.includes("search") || tool.includes("explore");
}

function isGrepLike(event: ActingEvent): boolean {
  const tool = actingTool(event);
  return tool.includes("grep") || (tool.includes("search") && !tool.includes("glob"));
}

function exploredSummary(items: ActingEvent[]): { verb: string; detail: string } {
  let files = 0;
  let searches = 0;
  for (const item of items) {
    if (isGrepLike(item) && !actingTool(item).includes("glob")) {
      searches += 1;
      files += item.totalLines ?? 0;
    } else {
      files += item.totalLines ?? 1;
    }
  }
  if (files && searches) {
    return {
      verb: "Explored",
      detail: `${counted(files, "file", "files")}, ${counted(searches, "search", "searches")}`,
    };
  }
  if (searches) return { verb: "Explored", detail: counted(searches, "search", "searches") };
  if (files) return { verb: "Explored", detail: counted(files, "file", "files") };
  return { verb: "Explored", detail: "" };
}

export function actingGroupSummary(items: ActingEvent[]): { verb: string; detail: string } {
  if (items.length && isSearchTool(items[0])) return exploredSummary(items);
  if (items.length && actingGroupKey(items[0]) === "edit") return editSummary(items);
  if (items.length > 3 && items.length && ["read", "write"].includes(actingGroupKey(items[0]))) {
    const paths = new Set(items.map((item) => fileBase(item.path || item.text || "")).filter(Boolean));
    const count = paths.size || items.length;
    return { verb: actingLine(items[0]).verb, detail: counted(count, "file", "files") };
  }
  const line = actingLine(items[0]);
  return { verb: line.verb, detail: line.detail };
}

function editSummary(items: ActingEvent[]): { verb: string; detail: string } {
  const live = items.some((item) => !(item.type || "").includes("completed"));
  const names: string[] = [];
  const seen = new Set<string>();
  for (const item of items) {
    const name = fileBase(item.path || item.text || "");
    if (!name || seen.has(name)) continue;
    seen.add(name);
    names.push(name);
  }
  return {
    verb: live ? "Editing" : "Edited",
    detail: names.length > 3 ? counted(names.length, "file", "files") : names.join(", "),
  };
}

export function groupActingSteps<T extends ActingEvent>(steps: T[]): ActingGroup<T>[] {
  const groups: ActingGroup<T>[] = [];
  for (const step of steps) {
    const key = actingGroupKey(step);
    const last = groups.at(-1);
    if (last && last.key === key) {
      last.items.push(step);
      continue;
    }
    groups.push({ key, verb: "", detail: "", items: [step] });
  }
  return groups.map((group) => ({ ...group, ...actingGroupSummary(group.items) }));
}

export function actingLine(event: ActingEvent): { verb: string; detail: string; mcp: boolean } {
  const tool = actingTool(event);
  if (tool.includes("mcp")) {
    return {
      verb: "Use",
      detail: genericMcp(tool) ? event.text || event.activity || "" : event.tool || event.text || "",
      mcp: true,
    };
  }
  if (tool.includes("askquestion") || (event.activity || "").startsWith("等待用户回答") || (event.activity || "").startsWith("等待用户确认")) {
    const detail = event.text || (event.activity || "").replace(/^等待用户(?:回答|确认)：?/, "");
    return { verb: "等待回答", detail, mcp: false };
  }
  if (tool.includes("read")) {
    const name = fileBase(event.path || event.text || "");
    return { verb: "Read", detail: `${name}${readRange(event)}`.trim(), mcp: false };
  }
  if (tool.includes("write")) {
    return { verb: "Wrote", detail: fileBase(event.path || event.text || ""), mcp: false };
  }
  if (tool.includes("edit") || tool.includes("strreplace")) {
    const done = (event.type || "").includes("completed");
    return { verb: done ? "Edited" : "Editing", detail: fileBase(event.path || event.text || ""), mcp: false };
  }
  if (tool.includes("grep")) {
    return { verb: "Grepped", detail: event.text || event.path || event.activity || "", mcp: false };
  }
  if (tool.includes("glob") || tool.includes("search") || tool.includes("explore")) {
    return { verb: "Explored", detail: event.text || event.path || "", mcp: false };
  }
  if (tool.includes("shell") || tool.includes("bash")) {
    return { verb: "Ran", detail: event.text || event.path || "", mcp: false };
  }
  if (tool.includes("todo")) {
    return { verb: "Todos", detail: event.text || "", mcp: false };
  }
  if (tool.includes("switchmode")) {
    return { verb: "Mode", detail: event.text || "", mcp: false };
  }
  if (tool.includes("task") || tool.includes("subagent")) {
    return { verb: "Task", detail: event.text || "", mcp: false };
  }
  const verb = event.tool || "Tool";
  const detail = event.path || event.text || event.activity || "";
  return { verb, detail: detail === verb ? "" : detail, mcp: false };
}
