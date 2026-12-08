import { describe, expect, it } from "vitest";
import { countSlots, describeCursors, describeLastOrder, describeProcessor, downsampleOccupancy } from "./ring";
import type { IngressStatus } from "../types";

const idle: IngressStatus = {
  capacity: 8,
  claimCursor: -1,
  publishedCursor: -1,
  consumerSequence: -1,
  behind: 0,
  free: 8,
  published: 0,
  processed: 0,
  entered: 0,
  cancelled: 0,
  applied: 0,
  failed: 0,
  skipped: 0,
  backpressure: 0,
  lastKind: "NONE",
  lastOrderId: 0,
  lastSymbol: "",
  lastStatus: "",
  lastEngineSequence: 0,
  running: true,
  waitStrategy: "blocking",
  occupancy: "........",
};

describe("ring occupancy", () => {
  it("counts free, claimed, and published slots and ignores unknown marks", () => {
    expect(countSlots(".#+.")).toEqual({ free: 2, claimed: 1, published: 1 });
    expect(countSlots("#+x")).toEqual({ free: 1, claimed: 1, published: 1 });
    expect(countSlots("")).toEqual({ free: 0, claimed: 0, published: 0 });
  });

  it("folds a ring into buckets and lets a published slot win the bucket", () => {
    expect(downsampleOccupancy("..+..#..", 4)).toEqual(["free", "claimed", "published", "free"]);
    expect(downsampleOccupancy("#.......", 4)).toEqual(["published", "free", "free", "free"]);
    expect(downsampleOccupancy("", 3)).toEqual(["free", "free", "free"]);
    expect(downsampleOccupancy(".#", 1)).toEqual(["published"]);
  });

  it("rejects a bucket count that cannot draw a meter", () => {
    expect(() => downsampleOccupancy("..", 0)).toThrow(/positive integer/);
    expect(() => downsampleOccupancy("..", 1.5)).toThrow(/positive integer/);
  });

  it("describes cursors and the last order command", () => {
    expect(describeProcessor(idle)).toBe("blocking · processor running · 8 slots");
    expect(describeProcessor({ ...idle, running: false })).toBe("blocking · processor stopped · 8 slots");
    expect(describeCursors(idle)).toBe("claim -1 · published -1 · consumer -1 · 8 free · 0 behind");
    expect(describeLastOrder(idle)).toBe("No order on the ring yet");
    expect(
      describeLastOrder({
        ...idle,
        lastKind: "ENTER",
        lastOrderId: 4,
        lastSymbol: "BTC-USD",
        lastStatus: "NEW",
        lastEngineSequence: 3,
      }),
    ).toBe("ENTER BTC-USD #4 NEW · seq 3");
    expect(
      describeLastOrder({
        ...idle,
        lastKind: "CANCEL",
        lastOrderId: 0,
        lastSymbol: "",
        lastStatus: "UNKNOWN_ORDER",
        lastEngineSequence: 0,
      }),
    ).toBe("CANCEL unknown symbol unassigned UNKNOWN_ORDER · no book sequence");
  });
});
