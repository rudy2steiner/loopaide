import { describe, expect, it } from "vitest";
import { absInboxPath, appendImagePrompt, inboxRelPath, isImageMime, sanitizeImageName } from "./composerImages";

describe("composer image attach", () => {
  it("keeps image names workspace-safe and adds an extension from mime", () => {
    expect(sanitizeImageName("Screen Shot 1.png")).toBe("Screen_Shot_1.png");
    expect(sanitizeImageName("paste", "image/png")).toBe("paste.png");
    expect(sanitizeImageName("../secret.jpg")).toBe("secret.jpg");
  });

  it("places files under inbox with a timestamp prefix", () => {
    expect(inboxRelPath("paste.png", Date.UTC(2026, 7, 19, 11, 5, 6), "image/png", "ab12")).toMatch(
      /^inbox\/\d{8}-\d{6}-ab12-paste\.png$/,
    );
  });

  it("joins cwd and inbox path for the prompt", () => {
    expect(absInboxPath("/tmp/ws", "inbox/a.png")).toBe("/tmp/ws/inbox/a.png");
    expect(appendImagePrompt("看这张图", ["/tmp/ws/inbox/a.png"])).toBe("看这张图\n\n/tmp/ws/inbox/a.png");
    expect(appendImagePrompt("  ", ["/tmp/ws/inbox/a.png"])).toBe("/tmp/ws/inbox/a.png");
  });

  it("accepts common image mime types", () => {
    expect(isImageMime("image/png")).toBe(true);
    expect(isImageMime("text/plain")).toBe(false);
  });
});
