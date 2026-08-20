import { readFile, stat } from "node:fs/promises";
import { resolve } from "node:path";

const dist = resolve("dist");
const html = await readFile(resolve(dist, "index.html"), "utf8");
const entry = html.match(/<script[^>]+src="([^"]+\.js)"/)?.[1];
if (!entry) throw new Error("production entry script not found");
const bytes = (await stat(resolve(dist, entry.replace(/^\//, "")))).size;
const limit = 700_000;
if (bytes > limit) {
  throw new Error(`initial JavaScript is ${bytes} bytes; expected at most ${limit}`);
}
console.log(`initial JavaScript: ${bytes} bytes`);
