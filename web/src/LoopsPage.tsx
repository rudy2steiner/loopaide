import { useMemo, useState } from "react";
import type { Loop } from "./api";
import { countBy, displayStatus, loopRound, stageName, visibleLoops } from "./loopView";

export function LoopsPage({
  loops,
  currentId,
  onOpen,
  onNew,
}: {
  loops: Loop[];
  currentId?: string | null;
  onOpen: (id: string) => void;
  onNew: () => void;
}) {
  const [q, setQ] = useState("");
  const filtered = useMemo(() => {
    const all = visibleLoops(loops);
    const needle = q.trim().toLowerCase();
    if (!needle) return all;
    return all.filter((loop) =>
      [loop.goal, loop.id, loop.mainAgent, loop.status, stageName(loop)].some((v) =>
        (v || "").toLowerCase().includes(needle),
      ),
    );
  }, [loops, q]);

  return (
    <section className="page">
      <div className="toolbar">
        <div>
          <div className="kicker">列表</div>
          <div className="h1">循环</div>
          <div className="muted">点卡片会切到该循环并打开详情。</div>
        </div>
        <div style={{ display: "flex", gap: 8 }}>
          <input className="search" placeholder="搜索目标、id、agent…" value={q} onChange={(e) => setQ(e.target.value)} />
          <button className="btn primary" onClick={onNew}>
            + 新建循环
          </button>
        </div>
      </div>
      {filtered.length === 0 ? (
        <p className="muted">还没有循环。点击「新建循环」或运行 loopaide plan &quot;&lt;目标&gt;&quot;。</p>
      ) : (
        <div className="grid loop-grid">
          {filtered.map((loop) => {
            const tasks = loop.tasks ?? [];
            const status = displayStatus(loop);
            return (
              <div
                key={loop.id}
                className="card loop-card"
                role="button"
                tabIndex={0}
                onClick={() => onOpen(loop.id)}
                onKeyDown={(event) => {
                  if (event.key === "Enter" || event.key === " ") {
                    event.preventDefault();
                    onOpen(loop.id);
                  }
                }}
              >
                <div className="loop-top">
                  <div>
                    <div className="loop-name">{loop.goal || "(无目标)"}</div>
                    <div className="loop-path mono">
                      {stageName(loop)} · round {loopRound(loop)}
                      {loop.id === currentId ? " · 当前" : ""}
                    </div>
                  </div>
                  <span className={`badge ${status.badge}`}>{status.label}</span>
                </div>
                <div className="loop-body">
                  <div className="muted">{loop.mainAgent || "未选主 agent"}</div>
                  <div className="metrics">
                    <div className="metric">
                      <div className="muted">任务</div>
                      <b>{tasks.length}</b>
                    </div>
                    <div className="metric">
                      <div className="muted">运行中</div>
                      <b>{countBy(tasks, "running")}</b>
                    </div>
                    <div className="metric">
                      <div className="muted">阻塞</div>
                      <b>{countBy(tasks, "stuck") + countBy(tasks, "failed")}</b>
                    </div>
                  </div>
                </div>
              </div>
            );
          })}
        </div>
      )}
    </section>
  );
}
