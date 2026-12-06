import { describe, expect, it } from "vitest";
import { presentBook } from "./book";
import type { Depth } from "../types";

const depth: Depth = {
  symbol: "BTC-USD",
  sequence: 8,
  bids: [
    { price: "100.00", quantity: 2, orderCount: 1 },
    { price: "99.00", quantity: 4, orderCount: 2 },
  ],
  asks: [
    { price: "101.00", quantity: 1, orderCount: 1 },
    { price: "102.00", quantity: 3, orderCount: 1 },
  ],
};

describe("presentBook", () => {
  it("puts the best ask against the spread and accumulates away from it", () => {
    const ladder = presentBook(depth, 2);

    expect(ladder.asks.map((row) => row.price)).toEqual(["102.00", "101.00"]);
    expect(ladder.asks.map((row) => row.cumulative)).toEqual([4, 1]);
    expect(ladder.bids.map((row) => row.price)).toEqual(["100.00", "99.00"]);
    expect(ladder.bids.map((row) => row.cumulative)).toEqual([2, 6]);
    expect(ladder.spread).toBe("1.00");
    expect(ladder.mid).toBe("100.50");
    expect(ladder.asks[0].depth).toBeCloseTo(3 / 4);
    expect(ladder.bids[1].depth).toBeCloseTo(1);
  });

  it("leaves spread blank when one side is missing or the book is crossed", () => {
    expect(presentBook({ ...depth, asks: [] }, 2).spread).toBeNull();
    const crossed: Depth = {
      ...depth,
      bids: [{ price: "103.00", quantity: 1, orderCount: 1 }],
      asks: [{ price: "101.00", quantity: 1, orderCount: 1 }],
    };
    expect(presentBook(crossed, 2).spread).toBeNull();
  });

  it("formats a half-tick mid with an extra decimal", () => {
    const odd: Depth = {
      symbol: "BTC-USD",
      sequence: 1,
      bids: [{ price: "100.00", quantity: 1, orderCount: 1 }],
      asks: [{ price: "100.01", quantity: 1, orderCount: 1 }],
    };
    expect(presentBook(odd, 2).mid).toBe("100.005");
    expect(presentBook(odd, 2).spread).toBe("0.01");
  });
});
