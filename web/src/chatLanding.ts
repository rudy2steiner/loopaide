export type LandingPrompt = { id: string; label: string; prompt: string };

export const LANDING_PROMPTS: LandingPrompt[] = [
  { id: "explain", label: "解释这个仓库", prompt: "解释这个仓库的结构和它在做什么。" },
  { id: "fix", label: "修一个报错", prompt: "帮我看一个报错并给出修复。" },
  { id: "commit", label: "写一段提交说明", prompt: "根据当前改动写一段提交说明。" },
];

export function landingGreeting(now = new Date()): string {
  const hour = now.getHours();
  if (hour >= 5 && hour < 12) return "早上好，要做什么？";
  if (hour >= 12 && hour < 18) return "下午好，要做什么？";
  return "晚上好，要做什么？";
}

export function showLandingIntro(opts: { workerId?: string; draft: string }): boolean {
  return !opts.workerId && !opts.draft.trim();
}
