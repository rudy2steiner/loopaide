import type { Loop } from "./api";
import { displayStatus, needsHuman, stageRoundLabel, visibleLoops } from "./loopView";

export function DashboardPage({
  loops,
  onOpen,
  onNew,
}: {
  loops: Loop[];
  onOpen: (id: string) => void;
  onNew: () => void;
}) {
  const all = visibleLoops(loops);
  const running = all.filter((loop) => loop.status === "running").length;
  const done = all.filter((loop) => loop.status === "done").length;
  const attention = all.filter(needsHuman);

  return (
    <section className="page">
      <div className="toolbar">
        <div>
          <div className="kicker">看板</div>
          <div className="h1">总览</div>
          <div className="muted">跨循环状态。要点一张循环干活，去「循环」。</div>
        </div>
        <button className="btn primary" onClick={onNew}>
          + 新建循环
        </button>
      </div>

      <div className="metrics dash-metrics">
        <div className="metric">
          <div className="muted">循环</div>
          <b>{all.length}</b>
        </div>
        <div className="metric">
          <div className="muted">运行中</div>
          <b>{running}</b>
        </div>
        <div className="metric">
          <div className="muted">需接手</div>
          <b>{attention.length}</b>
        </div>
        <div className="metric">
          <div className="muted">完成</div>
          <b>{done}</b>
        </div>
      </div>

      <div className="card" style={{ marginTop: 14, marginBottom: 14 }}>
        <div className="h2">需要人看</div>
        <div className="muted">等待回答、任务失败、卡住，或 Chat 队列未空。</div>
        {attention.length === 0 ? (
          <p className="muted" style={{ marginBottom: 0 }}>
            暂时没有需要接手的循环。
          </p>
        ) : (
          <ul className="attention-list">
            {attention.map((loop) => {
              const status = displayStatus(loop);
              return (
                <li key={loop.id}>
                  <button className="linkish" onClick={() => onOpen(loop.id)}>
                    {loop.goal || loop.id}
                  </button>
                  <span className={`badge ${status.badge}`}>{status.label}</span>
                  <span className="muted detail">{status.detail || stageRoundLabel(loop)}</span>
                </li>
              );
            })}
          </ul>
        )}
      </div>

      {all.length === 0 ? (
        <p className="muted">
          还没有循环。点击「新建循环」或运行 <span className="mono">loopaide plan &quot;&lt;目标&gt;&quot;</span>。
        </p>
      ) : (
        <div className="card">
          <div className="h2">全部循环</div>
          <div className="table-wrap">
            <table className="table">
              <thead>
                <tr>
                  <th>目标</th>
                  <th>阶段</th>
                  <th>主 agent</th>
                  <th>状态</th>
                </tr>
              </thead>
              <tbody>
                {all.map((loop) => (
                  <tr key={loop.id} className="clickable" onClick={() => onOpen(loop.id)}>
                    <td>
                      <b>{loop.goal || "(无目标)"}</b>
                      <div className="sub">{loop.id}</div>
                    </td>
                    <td className="mono">{stageRoundLabel(loop)}</td>
                    <td>{loop.mainAgent || "未选"}</td>
                    <td>
                      <LoopStatus loop={loop} />
                    </td>
                  </tr>
                ))}
              </tbody>
            </table>
          </div>
        </div>
      )}
    </section>
  );
}

function LoopStatus({ loop }: { loop: Loop }) {
  const status = displayStatus(loop);
  return (
    <>
      <span className={`badge ${status.badge}`}>{status.label}</span>
      {status.detail ? <div className="sub">{status.detail}</div> : null}
    </>
  );
}
