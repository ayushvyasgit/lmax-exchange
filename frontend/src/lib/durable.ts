import type { DurableStatus } from "../types";

export function describeDurable(status: DurableStatus): string {
  if (!status.enabled) {
    return "The journal is the memory of this process.";
  }
  if (status.fault) {
    return status.fault;
  }
  const lines = status.appended === 1 ? "1 line" : `${status.appended} lines`;
  const prefix = status.dropped > 0 ? ` · ${status.dropped} dropped` : "";
  let recovery = "";
  if (status.genesis) {
    recovery = " · replayed from the first line";
  } else if (status.recoverySnapshotId > 0) {
    const later = status.suffixApplied === 1 ? "1 later line" : `${status.suffixApplied} later lines`;
    recovery = ` · snapshot ${status.recoverySnapshotId} · ${later}`;
  }
  return `${lines} · ${status.bytes} bytes · chain ${status.chain}${prefix}${recovery}`;
}

export function describeRecovery(status: DurableStatus): string {
  if (!status.enabled) {
    return "A restart forgets the book. Start with a journal directory to keep it.";
  }
  if (status.fault) {
    return "The file is closed. A restart loads the lines that were sealed.";
  }
  if (status.appended === 0 && status.snapshots === 0) {
    return `${status.directory} is empty. The next command is the first line.`;
  }
  const snaps = status.snapshots === 1 ? "1 snapshot" : `${status.snapshots} snapshots`;
  const torn = status.tornSnapshots > 0 ? ` · ${status.tornSnapshots} torn` : "";
  const tail = status.tornBytes > 0 ? ` · ${status.tornBytes} torn bytes discarded` : "";
  if (status.genesis) {
    return `${snaps} in ${status.directory}. This process replayed ${status.suffixApplied} lines from the start${torn}${tail}.`;
  }
  if (status.recoverySnapshotId > 0) {
    return `${snaps} in ${status.directory}. Installed snapshot ${status.recoverySnapshotId} at journal ${status.recoveryIndex} and applied ${status.suffixApplied} later lines${torn}${tail}.`;
  }
  return `${snaps} in ${status.directory}${torn}${tail}.`;
}

export function shortLine(line: string, limit = 64): string {
  if (line.length <= limit) {
    return line;
  }
  return `${line.slice(0, limit - 1)}…`;
}
