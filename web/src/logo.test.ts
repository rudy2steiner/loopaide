import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { describe, expect, it } from "vitest";

describe("Loop Aide logo motion", () => {
  it("defines a reduced-motion-safe scan animation", () => {
    const svg = readFileSync(resolve(process.cwd(), "public/agentloophub-mark.svg"), "utf8");
    expect(svg).toContain("@keyframes logo-scan");
    expect(svg).toContain("@media (prefers-reduced-motion: reduce)");
  });

  it("keeps the base orbit continuous under the scanning highlight", () => {
    const svg = readFileSync(resolve(process.cwd(), "public/agentloophub-mark.svg"), "utf8");
    expect(svg).toContain('cx="32" cy="32" r="22"');
  });

  it("animates the scan wedge with the active arc", () => {
    const svg = readFileSync(resolve(process.cwd(), "public/agentloophub-mark.svg"), "utf8");
    expect(svg).toContain('id="logo-sweep"');
    expect(svg).toContain("#logo-sweep, #logo-active");
  });
});
