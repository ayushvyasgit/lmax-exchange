import { describe, expect, it } from "vitest";
import { parseDecimal } from "./price";
import { sampleLiquidity } from "./seed";

describe("sampleLiquidity", () => {
  it("builds a non-crossing ladder that respects the gold tick", () => {
    const orders = sampleLiquidity("XAU-USD", 7);
    expect(orders).toHaveLength(10);
    const bids = orders.filter((order) => order.side === "BUY").map((order) => parseDecimal(order.price ?? "", 2));
    const asks = orders.filter((order) => order.side === "SELL").map((order) => parseDecimal(order.price ?? "", 2));
    expect(Math.max(...bids)).toBeLessThan(Math.min(...asks));
    for (const ticks of [...bids, ...asks]) {
      expect(ticks % 10).toBe(0);
    }
    expect(new Set(orders.map((order) => order.clientOrderId)).size).toBe(10);
    expect(orders.every((order) => order.accountId === "DESK")).toBe(true);
  });

  it("returns nothing for an unknown symbol", () => {
    expect(sampleLiquidity("DOGE-USD", 1)).toEqual([]);
  });
});
