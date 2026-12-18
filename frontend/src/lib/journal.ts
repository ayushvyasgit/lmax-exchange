import type { JournalEntry, JournalSnapshot, ReplayReport } from "../types";
import { preventionSuffix } from "./prevention";

export function formatCommand(entry: JournalEntry): string {
  if (entry.kind === "CANCEL") {
    const symbol = entry.symbol ? ` ${entry.symbol}` : "";
    return `CANCEL #${entry.cancelOrderId ?? "?"}${symbol}`;
  }
  const price = entry.type === "MARKET" || entry.price == null ? " MKT" : ` @ ${entry.price}`;
  const account = entry.accountId ? ` ${entry.accountId}` : "";
  const client = entry.clientOrderId ? ` (${entry.clientOrderId})` : "";
  const quantity = entry.quantity ?? 0;
  return `ENTER ${entry.side ?? "?"} ${quantity}${price} ${entry.symbol ?? ""}${account}${client}${preventionSuffix(entry.prevention)}`.trim();
}

export function formatResult(entry: JournalEntry): string {
  if (!entry.sealed) {
    return "matching";
  }
  if (!entry.applied) {
    return entry.fault ?? "FAULT";
  }
  const id = entry.orderId == null ? "" : ` #${entry.orderId}`;
  const trades = entry.tradeIds.length === 0 ? "" : ` t${entry.tradeIds.join(",")}`;
  if (entry.status === "REJECTED") {
    return `REJECTED ${entry.rejectReason ?? ""}${id}`.replace(/\s+/g, " ").trim();
  }
  return `${entry.status ?? ""}${id}${trades}`.trim();
}

export function resultTone(entry: JournalEntry): "fault" | "plain" {
  if (entry.sealed && (!entry.applied || entry.status === "REJECTED")) {
    return "fault";
  }
  return "plain";
}

export function describeJournal(snapshot: JournalSnapshot): string {
  const noun = snapshot.appended === 1 ? "record" : "records";
  const dropped = snapshot.dropped > 0 ? ` · ${snapshot.dropped} dropped` : "";
  const open = snapshot.pending > 0 ? ` · ${snapshot.pending} open` : "";
  return `${snapshot.appended} ${noun} · chain ${snapshot.chain}${dropped}${open}`;
}

export function entryHere(entry: JournalEntry, symbol: string): boolean {
  return entry.symbol != null && entry.symbol.toUpperCase() === symbol.toUpperCase();
}

export function replayAgrees(report: ReplayReport): boolean {
  return report.chainValid && report.complete && report.mismatches.length === 0 && report.matched === report.compared;
}

export function describeReplay(report: ReplayReport, appendedNow: number): string {
  if (report.appended !== appendedNow) {
    return "Replay is behind the log. Run it again.";
  }
  if (!report.chainValid) {
    const chain = report.mismatches.find((item) => item.field === "CHAIN");
    return chain ? `Checksum chain broke at index ${chain.index}.` : "The checksum chain does not match.";
  }
  if (!report.complete) {
    if (report.dropped > 0) {
      const noun = report.dropped === 1 ? "record" : "records";
      return `Replay withheld. ${report.dropped} ${noun} fell out of the window.`;
    }
    if (report.pending > 0) {
      return "Replay withheld. A record is still open.";
    }
    return "Replay withheld. The log is not a full prefix.";
  }
  if (replayAgrees(report)) {
    if (report.compared === 0) {
      return "The log is empty and the chain holds.";
    }
    const noun = report.compared === 1 ? "record agrees" : "records agree";
    return `${report.matched} of ${report.compared} ${noun}.`;
  }
  const count = report.compared - report.matched;
  const first = report.mismatches[0];
  if (!first) {
    return count === 1 ? "1 record does not agree." : `${count} records do not agree.`;
  }
  const noun = count === 1 ? "mismatch" : "mismatches";
  const expected = first.expected === "" ? "nothing" : first.expected;
  const actual = first.actual === "" ? "nothing" : first.actual;
  return `${count} ${noun}. Index ${first.index} ${first.field} expected ${expected} and saw ${actual}.`;
}
