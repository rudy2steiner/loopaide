export type ActingEvent = {
  tool?: string;
  path?: string;
  totalLines?: number;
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
  if (tool.includes("mcp")) return `mcp:${event.text || event.activity || ""}`;
  if (isAskActing(event)) return `ask:${event.text || event.activity || ""}`;
  if (tool.includes("read")) return "read";
  if (tool.includes("write")) return "write";
  if (tool.includes("edit") || tool.includes("strreplace")) return "edit";
  if (tool.includes("grep") || tool.includes("glob") || tool.includes("search") || tool.includes("explore")) {
    return "search";
  }
  if (tool.includes("shell") || tool.includes("bash")) return "shell";
  if (tool.includes("todo")) return "todo";
  if (tool.includes("switchmode")) return "mode";
  if (tool.includes("task") || tool.includes("subagent")) return "task";
  return `other:${tool || event.text || "tool"}`;
}

function actingShortLabel(event: ActingEvent): string {
  if (event.path) {
    const parts = event.path.split(/[/\\]/).filter(Boolean);
    return parts[parts.length - 1] || event.path;
  }
  const line = actingLine(event);
  const raw = (line.detail || line.verb).replace(/\s+L\d+-\d+$/, "");
  const parts = raw.split(/[/\\]/).filter(Boolean);
  return parts[parts.length - 1] || raw;
}

function uniqueActingLabels(items: ActingEvent[]): string[] {
  const seen = new Set<string>();
  const labels: string[] = [];
  for (const item of items) {
    const label = actingShortLabel(item);
    if (!label || seen.has(label)) continue;
    seen.add(label);
    labels.push(label);
  }
  return labels;
}

function counted(n: number, one: string, many: string): string {
  return `${n} ${n === 1 ? one : many}`;
}

function joinedOrCounted(items: ActingEvent[], one: string, many: string): string {
  const labels = uniqueActingLabels(items);
  if (labels.length > 0 && labels.length <= 3) return labels.join(", ");
  return counted(items.length, one, many);
}

export function actingGroupSummary(items: ActingEvent[]): { verb: string; detail: string } {
  if (items.length === 1) {
    const line = actingLine(items[0]);
    return { verb: line.verb, detail: line.detail };
  }
  const key = actingGroupKey(items[0]).split(":")[0];
  if (key === "search") {
    let files = 0;
    let searches = 0;
    for (const item of items) {
      if (actingTool(item).includes("grep")) searches += 1;
      else files += 1;
    }
    if (files && searches) {
      return {
        verb: "Explored",
        detail: `${counted(files, "file", "files")}, ${counted(searches, "search", "searches")}`,
      };
    }
    if (searches) return { verb: "Grepped", detail: joinedOrCounted(items, "search", "searches") };
    return { verb: "Explored", detail: joinedOrCounted(items, "file", "files") };
  }
  const line = actingLine(items[0]);
  if (key === "read" || key === "write" || key === "edit") {
    return { verb: line.verb, detail: joinedOrCounted(items, "file", "files") };
  }
  if (key === "shell") return { verb: "Ran", detail: joinedOrCounted(items, "command", "commands") };
  return { verb: line.verb, detail: joinedOrCounted(items, "item", "items") };
}

export function groupActingSteps<T extends ActingEvent>(steps: T[]): ActingGroup<T>[] {
  const groups: ActingGroup<T>[] = [];
  for (const step of steps) {
    const key = actingGroupKey(step);
    const last = groups.at(-1);
    if (last && last.key === key && !key.startsWith("ask")) {
      last.items.push(step);
      continue;
    }
    groups.push({ key, verb: "", detail: "", items: [step] });
  }
  return groups.map((group) => ({ ...group, ...actingGroupSummary(group.items) }));
}

export function actingLine(event: ActingEvent): { verb: string; detail: string; mcp: boolean } {
  const tool = (event.tool || "").toLowerCase();
  if (tool.includes("mcp")) {
    return { verb: event.text || event.activity || "工具", detail: "", mcp: true };
  }
  if (tool.includes("askquestion") || (event.activity || "").startsWith("等待用户回答") || (event.activity || "").startsWith("等待用户确认")) {
    const detail = event.text || (event.activity || "").replace(/^等待用户(?:回答|确认)：?/, "");
    return { verb: "等待回答", detail, mcp: false };
  }
  if (tool.includes("read")) {
    const range = event.totalLines != null && event.path ? ` L1-${event.totalLines}` : "";
    return { verb: "Read", detail: `${event.path || event.text || ""}${range}`.trim(), mcp: false };
  }
  if (tool.includes("write")) {
    return { verb: "Wrote", detail: event.path || event.text || "", mcp: false };
  }
  if (tool.includes("edit") || tool.includes("strreplace")) {
    return { verb: "Edited", detail: event.path || event.text || "", mcp: false };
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
