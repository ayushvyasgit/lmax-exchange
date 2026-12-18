import { describe, expect, it } from "vitest";
import type { BookSnapshot, Order, SnapshotCatalog, SnapshotCheck } from "../types";
import { describeCatalog, describeCheck, formatResting, positionsHere, restingHere } from "./snapshot";

const catalog: SnapshotCatalog = {
  capacity: 8,
  taken: 3,
  retained: 2,
  dropped: 1,
  entries: [
    {
      id: 3,
      journalIndex: 12,
      chain: "abc12345",
      nextOrderId: 9,
      nextTradeId: 4,
      nextSequence: 20,
      orderCount: 8,
      working: 3,
      positionCount: 2,
      tradeCount: 3,
    },
    {
      id: 2,
      journalIndex: 4,
      chain: "00ff00ff",
      nextOrderId: 5,
      nextTradeId: 2,
      nextSequence: 8,
      orderCount: 4,
      working: 1,
      positionCount: 2,
      tradeCount: 1,
    },
  ],
};

function check(overrides: Partial<SnapshotCheck> = {}): SnapshotCheck {
  return {
    id: 3,
    journalIndex: 12,
    chain: "abc12345",
    liveAppended: 12,
    liveDropped: 0,
    anchored: true,
    recoverable: true,
    prefixChecked: true,
    suffixApplied: 0,
    suffixMatched: 0,
    imageAgrees: true,
    agrees: true,
    mismatches: [],
    ...overrides,
  };
}

describe("snapshot copy", () => {
  it("describes an empty ring and the newest image", () => {
    expect(describeCatalog({ ...catalog, entries: [], retained: 0, taken: 0, dropped: 0 })).toBe("No snapshot yet.");
    expect(describeCatalog(catalog)).toBe("2 snapshots · journal 12 · chain abc12345 · 1 dropped");
    expect(describeCatalog({ ...catalog, retained: 1, dropped: 0, entries: [catalog.entries[0]] })).toBe(
      "1 snapshot · journal 12 · chain abc12345",
    );
  });

  it("says when the check is stale, gapped, or in agreement", () => {
    expect(describeCheck(check(), 12)).toBe("The snapshot matches the log and the live book.");
    expect(describeCheck(check({ suffixApplied: 1, suffixMatched: 1, liveAppended: 13 }), 13)).toBe(
      "The snapshot matches the log. 1 later line matches.",
    );
    expect(describeCheck(check({ suffixApplied: 2, suffixMatched: 2, liveAppended: 14 }), 14)).toBe(
      "The snapshot matches the log. 2 later lines match.",
    );
    expect(describeCheck(check(), 13)).toBe("Check is behind the log. Run it again.");
    expect(
      describeCheck(
        check({
          anchored: false,
          recoverable: false,
          imageAgrees: false,
          agrees: false,
          liveDropped: 4,
          mismatches: [{ scope: "ANCHOR", index: 2, field: "GAP", expected: "3", actual: "5" }],
        }),
        12,
      ),
    ).toBe("Journal 12 is behind the retained window.");
    expect(
      describeCheck(
        check({
          prefixChecked: false,
          liveDropped: 4,
          liveAppended: 6,
          suffixApplied: 2,
          suffixMatched: 2,
          journalIndex: 4,
        }),
        6,
      ),
    ).toBe("Recovered. 2 lines after journal 4 match. The dropped prefix was not replayed.");
    expect(
      describeCheck(
        check({
          imageAgrees: false,
          agrees: false,
          mismatches: [{ scope: "IMAGE", index: 7, field: "ORDER", expected: "a", actual: "b" }],
        }),
        12,
      ),
    ).toBe("IMAGE order at 7.");
  });

  it("lists the resting orders and positions for the selected symbol", () => {
    const bid: Order = {
      id: 4,
      clientOrderId: "desk",
      symbol: "BTC-USD",
      accountId: "DESK",
      side: "BUY",
      type: "LIMIT",
      timeInForce: "GTC",
      price: "99.00",
      quantity: 5,
      executedQuantity: 2,
      leavesQuantity: 3,
      status: "PARTIALLY_FILLED",
      rejectReason: null,
      sequence: 4,
    };
    const filled: Order = { ...bid, id: 3, status: "FILLED", executedQuantity: 5, leavesQuantity: 0 };
    const other: Order = { ...bid, id: 5, symbol: "ETH-USD", status: "NEW", executedQuantity: 0, leavesQuantity: 5 };
    const snapshot = {
      orders: [filled, bid, other],
      positions: [
        {
          accountId: "DESK",
          symbol: "BTC-USD",
          netQuantity: 1,
          exposure: "LONG" as const,
          averagePrice: "99.00",
          openCost: "99.00",
          realizedPnl: "0.00",
          unrealizedPnl: "0.00",
          markPrice: "99.00",
          buyQuantity: 1,
          sellQuantity: 0,
          tradeCount: 1,
          sequence: 4,
        },
        {
          accountId: "DESK",
          symbol: "ETH-USD",
          netQuantity: 0,
          exposure: "FLAT" as const,
          averagePrice: null,
          openCost: "0.00",
          realizedPnl: "0.00",
          unrealizedPnl: "0.00",
          markPrice: null,
          buyQuantity: 0,
          sellQuantity: 0,
          tradeCount: 0,
          sequence: 1,
        },
      ],
    } as BookSnapshot;
    expect(restingHere(snapshot, "btc-usd")).toEqual([bid]);
    expect(positionsHere(snapshot, "BTC-USD")).toHaveLength(1);
    expect(formatResting(bid)).toBe("BUY 3/5 @ 99.00 DESK");
    expect(formatResting({ ...other, price: null, type: "MARKET" })).toBe("BUY 5 @ MKT DESK");
    expect(formatResting({ ...bid, prevention: "DECREMENT", preventedQuantity: 2 })).toBe(
      "BUY 3/5 @ 99.00 DESK DECREMENT",
    );
  });
});
