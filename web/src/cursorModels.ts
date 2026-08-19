export type Effort = "none" | "low" | "medium" | "high" | "xhigh" | "max";
export type ModelGroup = "cursor" | "other";

export type ModelFamily = {
  id: string;
  label: string;
  group: ModelGroup;
  defaultEffort: Effort | "";
  efforts: Effort[];
};

export const MODEL_FAMILIES: ModelFamily[] = [
  { id: "auto", label: "Auto", group: "cursor", defaultEffort: "", efforts: [] },
  { id: "composer-2.5", label: "Composer 2.5", group: "cursor", defaultEffort: "", efforts: [] },
  {
    id: "cursor-grok-4.6",
    label: "Grok 4.6",
    group: "cursor",
    defaultEffort: "high",
    efforts: ["low", "medium", "high", "xhigh"],
  },
  {
    id: "gpt-5.6-sol",
    label: "GPT-5.6 Sol",
    group: "other",
    defaultEffort: "medium",
    efforts: ["none", "low", "medium", "high", "xhigh", "max"],
  },
  {
    id: "claude-opus-5-thinking",
    label: "Opus 5",
    group: "other",
    defaultEffort: "high",
    efforts: ["low", "medium", "high", "xhigh", "max"],
  },
  { id: "gemini-3.1-pro", label: "Gemini 3.1 Pro", group: "other", defaultEffort: "", efforts: [] },
  {
    id: "claude-fable-5",
    label: "Fable 5",
    group: "other",
    defaultEffort: "high",
    efforts: ["low", "medium", "high", "xhigh", "max"],
  },
  {
    id: "gpt-5.3-codex",
    label: "Codex 5.3",
    group: "other",
    defaultEffort: "",
    efforts: ["low", "high", "xhigh"],
  },
];

export const EFFORT_LABELS: Record<Effort, string> = {
  none: "None",
  low: "Low",
  medium: "Medium",
  high: "High",
  xhigh: "Extra High",
  max: "Max",
};

const GROUP_LABELS: Record<ModelGroup, string> = {
  cursor: "Cursor 模型",
  other: "其他",
};

export function resolveModelId(familyId: string, effort: string): string {
  if (!familyId) return "";
  if (familyId === "auto") return "auto";
  const family = MODEL_FAMILIES.find((item) => item.id === familyId);
  if (!family) return familyId;
  const chosen = family.efforts.includes(effort as Effort) ? (effort as Effort) : family.defaultEffort;
  return chosen ? `${family.id}-${chosen}` : family.id;
}

export function effortChoices(familyId: string): { id: Effort; label: string }[] {
  const family = MODEL_FAMILIES.find((item) => item.id === familyId);
  if (!family?.efforts.length) return [];
  return family.efforts.map((id) => ({ id, label: EFFORT_LABELS[id] }));
}

export function defaultEffort(familyId: string): string {
  return MODEL_FAMILIES.find((item) => item.id === familyId)?.defaultEffort ?? "";
}

export function groupedFamilies(query: string): { id: ModelGroup; label: string; items: ModelFamily[] }[] {
  const needle = query.trim().toLowerCase();
  const items = MODEL_FAMILIES.filter(
    (family) =>
      !needle || family.label.toLowerCase().includes(needle) || family.id.toLowerCase().includes(needle),
  );
  return (["cursor", "other"] as ModelGroup[])
    .map((id) => ({
      id,
      label: GROUP_LABELS[id],
      items: items.filter((family) => family.group === id),
    }))
    .filter((group) => group.items.length);
}
