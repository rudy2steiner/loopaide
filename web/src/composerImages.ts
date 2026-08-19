export type ComposerImage = {
  id: string;
  name: string;
  previewUrl: string;
  mime: string;
  file: Blob;
};

const IMAGE_EXTS: Record<string, string> = {
  "image/png": ".png",
  "image/jpeg": ".jpg",
  "image/jpg": ".jpg",
  "image/gif": ".gif",
  "image/webp": ".webp",
};

export function isImageMime(mime: string | undefined): boolean {
  return Boolean(mime && IMAGE_EXTS[mime.toLowerCase()]);
}

export function sanitizeImageName(name: string, mime?: string): string {
  const raw = ((name || "paste").split(/[/\\]/).pop() || "paste").trim() || "paste";
  const ext = extFor(raw, mime);
  const stem = raw.replace(/\.[^.]+$/, "") || "paste";
  const safe = stem.replace(/[^\w.\-]+/g, "_").replace(/^\.+/, "") || "paste";
  return safe.slice(0, 80) + ext;
}

export function inboxRelPath(name: string, at: number, mime?: string, uniq = ""): string {
  const stamp = formatStamp(at);
  const extra = uniq ? `-${uniq}` : "";
  return `inbox/${stamp}${extra}-${sanitizeImageName(name, mime)}`;
}

export function absInboxPath(cwd: string, rel: string): string {
  const root = (cwd || "").replace(/[/\\]+$/, "");
  const path = rel.replace(/\\/g, "/");
  if (!root) return path;
  return `${root}/${path}`;
}

export function appendImagePrompt(text: string, absPaths: string[]): string {
  const lines = absPaths.filter(Boolean).join("\n");
  const body = (text || "").trim();
  if (!lines) return body;
  return body ? `${body}\n\n${lines}` : lines;
}

export async function blobToBase64(blob: Blob): Promise<string> {
  const bytes = new Uint8Array(await blob.arrayBuffer());
  let binary = "";
  const chunk = 0x8000;
  for (let i = 0; i < bytes.length; i += chunk) {
    binary += String.fromCharCode(...bytes.subarray(i, i + chunk));
  }
  return btoa(binary);
}

function extFor(name: string, mime?: string): string {
  const fromMime = mime ? IMAGE_EXTS[mime.toLowerCase()] : undefined;
  const match = name.match(/\.(png|jpe?g|gif|webp)$/i);
  if (match) return match[0].toLowerCase().replace(".jpeg", ".jpg");
  return fromMime || ".png";
}

function formatStamp(at: number): string {
  const d = new Date(at);
  const pad = (n: number) => String(n).padStart(2, "0");
  return `${d.getFullYear()}${pad(d.getMonth() + 1)}${pad(d.getDate())}-${pad(d.getHours())}${pad(d.getMinutes())}${pad(d.getSeconds())}`;
}
