import { describe, expect, it } from "vitest";
import { describeMarshaller, describePublication } from "./output";
import type { OutputStatus } from "../types";

const idle: OutputStatus = {
  capacity: 8,
  claimCursor: -1,
  publishedCursor: -1,
  consumerSequence: -1,
  behind: 0,
  free: 8,
  published: 0,
  processed: 0,
  markets: 0,
  snapshots: 0,
  unsubscribes: 0,
  messages: 0,
  faults: 0,
  backpressure: 0,
  lastKind: "NONE",
  lastSymbol: "",
  lastEngineSequence: 0,
  lastTrades: 0,
  lastReports: 0,
  running: true,
  waitStrategy: "blocking",
  occupancy: "........",
};

describe("output publication", () => {
  it("names an idle marshaller and an empty ring", () => {
    expect(describeMarshaller(idle)).toBe("blocking · marshaller running · 8 slots");
    expect(describePublication(idle)).toBe("No publication yet");
    expect(describeMarshaller({ ...idle, running: false })).toBe("blocking · marshaller stopped · 8 slots");
  });

  it("describes a market, a snapshot, an unsubscribe, and a fault", () => {
    expect(
      describePublication({ ...idle, lastKind: "MARKET", lastSymbol: "BTC-USD", lastEngineSequence: 4, lastTrades: 1, lastReports: 2 }),
    ).toBe("MARKET BTC-USD · seq 4 · 1 trade · 2 reports");
    expect(
      describePublication({ ...idle, lastKind: "MARKET", lastSymbol: "", lastEngineSequence: 0, lastTrades: 0, lastReports: 0 }),
    ).toBe("MARKET unknown symbol · no book sequence · 0 trades · 0 reports");
    expect(describePublication({ ...idle, lastKind: "SNAPSHOT", lastSymbol: "ETH-USD" })).toBe("SNAPSHOT ETH-USD");
    expect(describePublication({ ...idle, lastKind: "UNSUBSCRIBE", lastSymbol: "BTC-USD" })).toBe("UNSUBSCRIBE");
    expect(describePublication({ ...idle, lastKind: "FAULT" })).toBe("FAULT");
  });
});
