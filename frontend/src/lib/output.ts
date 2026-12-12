import type { OutputStatus } from "../types";

export function describeMarshaller(status: Pick<OutputStatus, "waitStrategy" | "running" | "capacity">): string {
  const motion = status.running ? "marshaller running" : "marshaller stopped";
  return `${status.waitStrategy} · ${motion} · ${status.capacity} slots`;
}

/**
 * The last publication the book handed to the ring. It can be ahead of the
 * marshaller; the cursors say how far. Counts use the singular only for one.
 */
export function describePublication(
  status: Pick<OutputStatus, "lastKind" | "lastSymbol" | "lastEngineSequence" | "lastTrades" | "lastReports">,
): string {
  if (status.lastKind === "UNSUBSCRIBE") {
    return "UNSUBSCRIBE";
  }
  if (status.lastKind === "FAULT") {
    return "FAULT";
  }
  if (status.lastKind !== "MARKET" && status.lastKind !== "SNAPSHOT") {
    return "No publication yet";
  }
  const symbol = status.lastSymbol.length > 0 ? status.lastSymbol : "unknown symbol";
  if (status.lastKind === "SNAPSHOT") {
    return `SNAPSHOT ${symbol}`;
  }
  const sequence = status.lastEngineSequence > 0 ? `seq ${status.lastEngineSequence}` : "no book sequence";
  return `MARKET ${symbol} · ${sequence} · ${plural(status.lastTrades, "trade")} · ${plural(status.lastReports, "report")}`;
}

function plural(count: number, noun: string): string {
  return `${count} ${noun}${count === 1 ? "" : "s"}`;
}
