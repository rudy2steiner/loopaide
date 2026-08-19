export async function copyText(text: string): Promise<boolean> {
  const write = globalThis.navigator?.clipboard?.writeText;
  if (typeof write === "function") {
    try {
      await write.call(globalThis.navigator.clipboard, text);
      return true;
    } catch {
      // fall through to execCommand
    }
  }
  const doc = globalThis.document;
  if (!doc?.body) return false;
  const el = doc.createElement("textarea");
  el.value = text;
  el.setAttribute("readonly", "");
  el.style.position = "fixed";
  el.style.left = "-9999px";
  doc.body.appendChild(el);
  el.select();
  try {
    return doc.execCommand("copy");
  } catch {
    return false;
  } finally {
    doc.body.removeChild(el);
  }
}
