import { useEffect, useRef, useState } from "react";
import {
  defaultEffort,
  effortChoices,
  groupedFamilies,
  MODEL_FAMILIES,
} from "./cursorModels";

export function ModelPicker({
  family,
  effort,
  onFamily,
  onEffort,
  defaultOpen = false,
}: {
  family: string;
  effort: string;
  onFamily: (id: string) => void;
  onEffort: (id: string) => void;
  defaultOpen?: boolean;
}) {
  const [open, setOpen] = useState(defaultOpen);
  const [query, setQuery] = useState("");
  const ref = useRef<HTMLDivElement>(null);
  const selected = MODEL_FAMILIES.find((item) => item.id === family) ?? MODEL_FAMILIES[0];
  const groups = groupedFamilies(query);
  const efforts = effortChoices(family);
  const effortOptions =
    defaultEffort(family) === "" && efforts.length ? [{ id: "" as const, label: "Default" }, ...efforts] : efforts;
  const currentEffort = effort || defaultEffort(family);

  useEffect(() => {
    if (!open) return;
    const onPointer = (event: MouseEvent) => {
      if (ref.current && !ref.current.contains(event.target as Node)) setOpen(false);
    };
    document.addEventListener("mousedown", onPointer);
    return () => document.removeEventListener("mousedown", onPointer);
  }, [open]);

  return (
    <div className="up-select composer-model" ref={ref} aria-label="模型">
      <button
        type="button"
        className="up-select-trigger"
        onClick={() => setOpen((value) => !value)}
        aria-haspopup="listbox"
        aria-expanded={open}
        aria-label="模型"
      >
        {selected?.label}
        <svg viewBox="0 0 10 6" aria-hidden="true" className={open ? "flipped" : ""}>
          <path fill="#8a95a5" d="M1 1l4 4 4-4" />
        </svg>
      </button>
      {open ? (
        <div className="composer-model-menu" role="listbox" aria-label="模型">
          <input
            className="composer-model-search"
            value={query}
            placeholder="搜索模型"
            aria-label="搜索模型"
            onChange={(event) => setQuery(event.target.value)}
            onKeyDown={(event) => {
              event.stopPropagation();
              if (event.key === "Enter") event.preventDefault();
            }}
          />
          {groups.map((group) => (
            <div key={group.id} className="composer-model-group">
              <div className="composer-model-heading">{group.label}</div>
              {group.items.map((item) => (
                <button
                  key={item.id}
                  type="button"
                  role="option"
                  aria-selected={item.id === family}
                  className={item.id === family ? "active" : ""}
                  onMouseDown={(event) => {
                    event.preventDefault();
                    onFamily(item.id);
                    onEffort(defaultEffort(item.id));
                    if (!item.efforts.length) setOpen(false);
                  }}
                >
                  <span className="composer-model-check">{item.id === family ? "✓" : ""}</span>
                  <span>{item.label}</span>
                </button>
              ))}
            </div>
          ))}
          {groups.length === 0 ? <div className="composer-model-empty">没有匹配</div> : null}
          {effortOptions.length ? (
            <div className="composer-model-effort" aria-label="思考强度">
              {effortOptions.map((row) => (
                <button
                  key={row.id || "default"}
                  type="button"
                  className={row.id === currentEffort ? "active" : ""}
                  onMouseDown={(event) => {
                    event.preventDefault();
                    onEffort(row.id);
                  }}
                >
                  {row.label}
                </button>
              ))}
            </div>
          ) : null}
        </div>
      ) : null}
    </div>
  );
}
