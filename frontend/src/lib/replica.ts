import type { JournalEntry, ReplicaEntry, ReplicationStatus } from "../types";

export function describeReplica(status: ReplicationStatus): string {
  if (!status.chainValid) {
    return `Replica chain broke after ${status.confirmedIndex}.`;
  }
  if (!status.prefixMatches) {
    return `Replica bytes differ from the journal at index ${status.confirmedIndex}.`;
  }
  if (status.lag < 0) {
    const ahead = -status.lag;
    const noun = ahead === 1 ? "record" : "records";
    return `Replica is ${ahead} ${noun} ahead of the journal.`;
  }
  if (!status.inStep) {
    const noun = status.lag === 1 ? "record" : "records";
    return `Replica is ${status.lag} ${noun} behind the journal.`;
  }
  if (!status.running) {
    return "Replica is stopped.";
  }
  if (status.pending > 0 && !status.chainsEqual) {
    return `Replica ${status.confirmedIndex} · chain ${status.confirmedChain} · waiting on ${status.confirmedIndex + 1}`;
  }
  if (status.confirmedIndex === 0 && status.primaryAppended === 0) {
    const rejects = status.rejected > 0 ? ` · ${status.rejected} rejected` : "";
    return `Replica is empty · chain ${status.confirmedChain}${rejects}`;
  }
  const rejects = status.rejected > 0 ? ` · ${status.rejected} rejected` : "";
  const open = status.pending > 0 ? ` · ${status.pending} open` : "";
  const dropped = status.dropped > 0 ? ` · ${status.dropped} dropped` : "";
  return `Replica ${status.confirmedIndex} of ${status.primaryAppended} · chain ${status.confirmedChain} · in step${open}${dropped}${rejects}`;
}

export function describeChains(status: ReplicationStatus): string {
  const relation = status.chainsEqual ? "matches" : "is catching up to";
  return `replica ${status.confirmedChain} ${relation} primary ${status.primaryChain}`;
}

export function describeReject(status: ReplicationStatus): string | null {
  if (status.rejected === 0 || status.lastReject == null) {
    return null;
  }
  const detail = status.lastRejectDetail ? `: ${status.lastRejectDetail}` : "";
  return `Last reject ${status.lastReject} at index ${status.lastRejectIndex}${detail}`;
}

export function replicaDisagreements(entries: ReplicaEntry[], journal: JournalEntry[]): number[] {
  const indexes: number[] = [];
  for (const entry of entries) {
    const primary = journal.find((item) => item.index === entry.index);
    if (primary && (primary.line !== entry.line || primary.checksum !== entry.checksum)) {
      indexes.push(entry.index);
    }
  }
  return indexes;
}

export function describeReplicaLines(status: ReplicationStatus, journal: JournalEntry[]): string {
  const diffs = replicaDisagreements(status.entries, journal);
  if (diffs.length > 0) {
    const noun = diffs.length === 1 ? "line differs" : "lines differ";
    return `${diffs.length} ${noun}. Index ${diffs[0]} is not the journal line.`;
  }
  if (!status.prefixMatches) {
    return "The replica prefix does not match the journal.";
  }
  if (status.entries.length === 0) {
    return "The replica has not confirmed a line.";
  }
  return "Confirmed lines match the journal.";
}

export type ReplicaTone = "ok" | "wait" | "bad";

export function replicaTone(status: ReplicationStatus): ReplicaTone {
  if (!status.chainValid || !status.prefixMatches || !status.inStep || !status.running) {
    return "bad";
  }
  if (!status.chainsEqual || status.pending > 0 || status.rejected > 0) {
    return "wait";
  }
  return "ok";
}

export function formatBytes(bytes: number): string {
  if (bytes === 1) {
    return "1 byte";
  }
  return `${bytes} bytes`;
}
