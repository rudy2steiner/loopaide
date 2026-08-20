import type { LogEvent } from "./api";
import { appendItem, type ChatItem } from "./chatItems";

export function replaySse(events: LogEvent[]): ChatItem[] {
  return events.reduce<ChatItem[]>((items, event) => appendItem(items, event), []);
}
