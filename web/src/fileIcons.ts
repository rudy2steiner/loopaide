export type FileIconKind =
  | "folder"
  | "folder-open"
  | "folder-src"
  | "folder-public"
  | "folder-test"
  | "folder-config"
  | "java"
  | "html"
  | "xml"
  | "json"
  | "ts"
  | "js"
  | "css"
  | "markdown"
  | "yaml"
  | "properties"
  | "shell"
  | "windows"
  | "git"
  | "maven"
  | "vite"
  | "npm"
  | "image"
  | "svg"
  | "python"
  | "go"
  | "rust"
  | "kotlin"
  | "c"
  | "sql"
  | "docker"
  | "file";

const FOLDER_KIND: Record<string, FileIconKind> = {
  src: "folder-src",
  source: "folder-src",
  java: "folder-src",
  public: "folder-public",
  static: "folder-public",
  resources: "folder-public",
  webapp: "folder-public",
  test: "folder-test",
  tests: "folder-test",
  testdata: "folder-test",
  spec: "folder-test",
  config: "folder-config",
  configs: "folder-config",
  ".github": "folder-config",
  ".mvn": "folder-config",
};

const NAME_KIND: Record<string, FileIconKind> = {
  "pom.xml": "maven",
  "mvnw": "maven",
  "mvnwdebug": "maven",
  "package.json": "npm",
  "package-lock.json": "npm",
  "tsconfig.json": "ts",
  "jsconfig.json": "js",
  "vite.config.ts": "vite",
  "vite.config.js": "vite",
  "vite.config.mts": "vite",
  "vite.config.mjs": "vite",
  dockerfile: "docker",
  "docker-compose.yml": "docker",
  "docker-compose.yaml": "docker",
  makefile: "shell",
  gnumakefile: "shell",
  ".gitignore": "git",
  ".gitattributes": "git",
  ".gitmodules": "git",
  "mvnw.cmd": "windows",
  "mvnwdebug.cmd": "windows",
};

const EXT_KIND: Record<string, FileIconKind> = {
  java: "java",
  class: "java",
  jar: "java",
  html: "html",
  htm: "html",
  xml: "xml",
  xsd: "xml",
  json: "json",
  ts: "ts",
  tsx: "ts",
  mts: "ts",
  cts: "ts",
  js: "js",
  jsx: "js",
  mjs: "js",
  cjs: "js",
  css: "css",
  scss: "css",
  less: "css",
  md: "markdown",
  markdown: "markdown",
  yml: "yaml",
  yaml: "yaml",
  properties: "properties",
  ini: "properties",
  toml: "properties",
  conf: "properties",
  env: "properties",
  sh: "shell",
  bash: "shell",
  zsh: "shell",
  fish: "shell",
  command: "shell",
  cmd: "windows",
  bat: "windows",
  png: "image",
  jpg: "image",
  jpeg: "image",
  gif: "image",
  webp: "image",
  ico: "image",
  svg: "svg",
  py: "python",
  go: "go",
  rs: "rust",
  kt: "kotlin",
  kts: "kotlin",
  c: "c",
  h: "c",
  cpp: "c",
  cc: "c",
  hpp: "c",
  sql: "sql",
};

function baseName(path: string): string {
  return path.split("/").filter(Boolean).pop() || path;
}

export function fileIconKind(
  path: string,
  opts: { dir?: boolean; open?: boolean } = {},
): FileIconKind {
  const name = baseName(path);
  const lower = name.toLowerCase();
  if (opts.dir) {
    const folder = FOLDER_KIND[lower];
    if (folder) return folder;
    return opts.open ? "folder-open" : "folder";
  }
  if (NAME_KIND[lower]) return NAME_KIND[lower];
  if (lower.startsWith("dockerfile")) return "docker";
  if (lower.startsWith("tsconfig.") && lower.endsWith(".json")) return "ts";
  if (lower.startsWith("vite.config.")) return "vite";
  const ext = lower.includes(".") ? lower.split(".").pop() || "" : "";
  return EXT_KIND[ext] || "file";
}
