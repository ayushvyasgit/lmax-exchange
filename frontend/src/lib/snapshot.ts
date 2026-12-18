import type { BookSnapshot, Order, SnapshotCatalog, SnapshotCheck } from "../types";

export function describeCatalog(catalog: SnapshotCatalog): string {
  if (catalog.entries.length === 0) {
    return "No snapshot yet.";
  }
  const latest = catalog.entries[0];
  const noun = catalog.retained === 1 ? "snapshot" : "snapshots";
  const dropped = catalog.dropped > 0 ? ` · ${catalog.dropped} dropped` : "";
  return `${catalog.retained} ${noun} · journal ${latest.journalIndex} · chain ${latest.chain}${dropped}`;
}

export function snapshotAgrees(report: SnapshotCheck): boolean {
  return report.anchored && report.recoverable && report.imageAgrees && report.agrees && report.mismatches.length === 0;
}

export function describeCheck(report: SnapshotCheck, appendedNow: number | null): string {
  if (appendedNow != null && report.liveAppended !== appendedNow) {
    return "Check is behind the log. Run it again.";
  }
  const gap = report.mismatches.find((item) => item.field === "GAP");
  if (!report.anchored && gap) {
    return `Journal ${report.journalIndex} is behind the retained window.`;
  }
  if (!report.anchored) {
    const first = report.mismatches[0];
    return first ? `Anchor ${first.field.toLowerCase()} at ${first.index}.` : "The snapshot is not anchored.";
  }
  if (!report.recoverable) {
    return "The suffix is not contiguous, so the book cannot be rebuilt.";
  }
  if (snapshotAgrees(report)) {
    if (!report.prefixChecked && report.liveDropped > 0) {
      const noun = report.suffixApplied === 1 ? "line" : "lines";
      return `Recovered. ${report.suffixApplied} ${noun} after journal ${report.journalIndex} match. The dropped prefix was not replayed.`;
    }
    if (report.suffixApplied === 0) {
      return "The snapshot matches the log and the live book.";
    }
    if (report.suffixApplied === 1) {
      return "The snapshot matches the log. 1 later line matches.";
    }
    return `The snapshot matches the log. ${report.suffixMatched} later lines match.`;
  }
  const first = report.mismatches[0];
  if (!first) {
    return "The recovered book does not match.";
  }
  return `${first.scope} ${first.field.toLowerCase()} at ${first.index}.`;
}

export function formatResting(order: Order): string {
  const price = order.price == null ? "MKT" : order.price;
  const account = order.accountId ? ` ${order.accountId}` : "";
  const mode = order.prevention && order.prevention !== "ALLOW" ? ` ${order.prevention}` : "";
  const open = order.leavesQuantity === order.quantity ? `${order.quantity}` : `${order.leavesQuantity}/${order.quantity}`;
  return `${order.side} ${open} @ ${price}${account}${mode}`;
}

export function restingHere(snapshot: BookSnapshot, symbol: string): Order[] {
  return snapshot.orders.filter(
    (order) =>
      order.symbol.toUpperCase() === symbol.toUpperCase() &&
      (order.status === "NEW" || order.status === "PARTIALLY_FILLED"),
  );
}

export function positionsHere(snapshot: BookSnapshot, symbol: string) {
  return snapshot.positions.filter((position) => position.symbol.toUpperCase() === symbol.toUpperCase());
}
