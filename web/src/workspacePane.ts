export type WorkspacePane = "files" | "git" | "search";

export function showsGitDiff(pane: WorkspacePane): boolean {
  return pane === "git";
}

export function gitTabLabel(count: number): string {
  return count > 0 ? `Git ${count}` : "Git";
}
