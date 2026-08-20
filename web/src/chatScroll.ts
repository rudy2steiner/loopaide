export function isNearBottom(
  el: { scrollHeight: number; scrollTop: number; clientHeight: number },
  px = 80,
): boolean {
  return el.scrollHeight - el.scrollTop - el.clientHeight <= px;
}

export function shouldFollowTranscript(opts: { userNearBottom: boolean; sessionChanged: boolean }): boolean {
  return opts.sessionChanged || opts.userNearBottom;
}
