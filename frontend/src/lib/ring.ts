import type { IngressStatus, RingCell } from "../types";

export function slotState(mark: string): RingCell {
  if (mark === "#") {
    return "published";
  }
  if (mark === "+") {
    return "claimed";
  }
  return "free";
}

export function countSlots(occupancy: string): { free: number; claimed: number; published: number } {
  let free = 0;
  let claimed = 0;
  let published = 0;
  for (const mark of occupancy) {
    const state = slotState(mark);
    if (state === "published") {
      published += 1;
    } else if (state === "claimed") {
      claimed += 1;
    } else {
      free += 1;
    }
  }
  return { free, claimed, published };
}

/**
 * Fold the physical ring into a fixed number of buckets for the meter.
 * A bucket takes the busiest slot it covers: published, then claimed, then free.
 * An empty occupancy is treated as a single free slot so the meter still draws.
 */
export function downsampleOccupancy(occupancy: string, buckets: number): RingCell[] {
  if (!Number.isInteger(buckets) || buckets < 1) {
    throw new Error("buckets must be a positive integer");
  }
  const cells = occupancy.length === 0 ? "." : occupancy;
  const size = cells.length;
  const folded: RingCell[] = [];
  for (let bucket = 0; bucket < buckets; bucket += 1) {
    const from = Math.floor((bucket * size) / buckets);
    const to = Math.floor(((bucket + 1) * size) / buckets);
    let state: RingCell = "free";
    for (let index = from; index < to; index += 1) {
      const slot = slotState(cells[index] ?? ".");
      if (slot === "published") {
        state = "published";
        break;
      }
      if (slot === "claimed") {
        state = "claimed";
      }
    }
    folded.push(state);
  }
  return folded;
}

export function describeProcessor(status: Pick<IngressStatus, "waitStrategy" | "running" | "capacity">): string {
  const motion = status.running ? "processor running" : "processor stopped";
  return `${status.waitStrategy} · ${motion} · ${status.capacity} slots`;
}

export function describeCursors(
  status: Pick<IngressStatus, "claimCursor" | "publishedCursor" | "consumerSequence" | "free" | "behind">,
): string {
  return `claim ${status.claimCursor} · published ${status.publishedCursor} · consumer ${status.consumerSequence} · ${status.free} free · ${status.behind} behind`;
}

export function describeLastOrder(
  status: Pick<IngressStatus, "lastKind" | "lastOrderId" | "lastSymbol" | "lastStatus" | "lastEngineSequence">,
): string {
  if (status.lastKind !== "ENTER" && status.lastKind !== "CANCEL") {
    return "No order on the ring yet";
  }
  const id = status.lastOrderId > 0 ? `#${status.lastOrderId}` : "unassigned";
  const symbol = status.lastSymbol.length > 0 ? status.lastSymbol : "unknown symbol";
  const outcome = status.lastStatus.length > 0 ? status.lastStatus : "pending";
  const sequence = status.lastEngineSequence > 0 ? `seq ${status.lastEngineSequence}` : "no book sequence";
  return `${status.lastKind} ${symbol} ${id} ${outcome} · ${sequence}`;
}
