import { describe, expect, it } from "vitest";
import type { JournalEntry, JournalSnapshot, ReplayReport } from "../types";
import { describeJournal, describeReplay, entryHere, formatCommand, formatResult, replayAgrees, resultTone } from "./journal";

function entry(overrides: Partial<JournalEntry> = {}): JournalEntry {
  return {
    index: 1,
    ringSequence: 0,
    kind: "ENTER",
    symbol: "BTC-USD",
    side: "BUY",
    type: "LIMIT",
    timeInForce: "GTC",
    price: "65000.00",
    quantity: 2,
    clientOrderId: "desk-1",
    accountId: "DESK",
    cancelOrderId: null,
    sealed: true,
    applied: true,
    orderId: 4,
    status: "NEW",
    engineSequence: 4,
    tradeIds: [],
    rejectReason: null,
    fault: null,
    faultMessage: null,
    line: "ENTER",
    checksum: "abcdef01",
    ...overrides,
  };
}

function report(overrides: Partial<ReplayReport> = {}): ReplayReport {
  return {
    appended: 2,
    retained: 2,
    dropped: 0,
    pending: 0,
    chainValid: true,
    complete: true,
    compared: 2,
    matched: 2,
    mismatches: [],
    ...overrides,
  };
}

const snapshot: JournalSnapshot = {
  capacity: 4096,
  appended: 2,
  retained: 2,
  dropped: 0,
  pending: 0,
  chain: "abcdef01",
  entries: [entry()],
};

describe("journal text", () => {
  it("formats an enter, a market order, and a cancel", () => {
    expect(formatCommand(entry())).toBe("ENTER BUY 2 @ 65000.00 BTC-USD DESK (desk-1)");
    expect(formatCommand(entry({ type: "MARKET", price: null, clientOrderId: null, accountId: null }))).toBe(
      "ENTER BUY 2 MKT BTC-USD",
    );
    expect(formatCommand(entry({ kind: "CANCEL", side: null, symbol: "ETH-USD", cancelOrderId: 9, quantity: null }))).toBe(
      "CANCEL #9 ETH-USD",
    );
    expect(formatCommand(entry({ kind: "CANCEL", symbol: null, side: null, cancelOrderId: 3 }))).toBe("CANCEL #3");
    expect(formatCommand(entry({ prevention: "ALLOW" }))).toBe("ENTER BUY 2 @ 65000.00 BTC-USD DESK (desk-1)");
    expect(formatCommand(entry({ prevention: "DECREMENT" }))).toBe(
      "ENTER BUY 2 @ 65000.00 BTC-USD DESK (desk-1) · DECREMENT",
    );
  });

  it("formats a fill, a reject, a fault, and an open record", () => {
    expect(formatResult(entry({ status: "FILLED", tradeIds: [1, 2] }))).toBe("FILLED #4 t1,2");
    expect(formatResult(entry({ status: "REJECTED", rejectReason: "NO_LIQUIDITY" }))).toBe("REJECTED NO_LIQUIDITY #4");
    expect(formatResult(entry({ applied: false, orderId: null, status: null, fault: "UNKNOWN_ORDER" }))).toBe(
      "UNKNOWN_ORDER",
    );
    expect(formatResult(entry({ sealed: false, applied: false, orderId: null, status: null }))).toBe("matching");
    expect(resultTone(entry({ status: "REJECTED" }))).toBe("fault");
    expect(resultTone(entry({ applied: false, status: null }))).toBe("fault");
    expect(resultTone(entry({ sealed: false, applied: false, status: null }))).toBe("plain");
    expect(resultTone(entry())).toBe("plain");
  });

  it("describes the window and the selected symbol", () => {
    expect(describeJournal(snapshot)).toBe("2 records · chain abcdef01");
    expect(describeJournal({ ...snapshot, appended: 1 })).toBe("1 record · chain abcdef01");
    expect(describeJournal({ ...snapshot, dropped: 4, pending: 1 })).toBe(
      "2 records · chain abcdef01 · 4 dropped · 1 open",
    );
    expect(entryHere(entry(), "btc-usd")).toBe(true);
    expect(entryHere(entry({ symbol: null }), "BTC-USD")).toBe(false);
    expect(entryHere(entry({ symbol: "ETH-USD" }), "BTC-USD")).toBe(false);
  });

  it("describes an agreeing replay, a stale one, and the reasons a replay was withheld", () => {
    expect(replayAgrees(report())).toBe(true);
    expect(describeReplay(report(), 2)).toBe("2 of 2 records agree.");
    expect(describeReplay(report({ appended: 0, compared: 0, matched: 0 }), 0)).toBe(
      "The log is empty and the chain holds.",
    );
    expect(describeReplay(report({ compared: 1, matched: 1 }), 2)).toBe("1 of 1 record agrees.");
    expect(describeReplay(report(), 3)).toBe("Replay is behind the log. Run it again.");
    expect(describeReplay(report({ chainValid: false, complete: false, compared: 0, matched: 0, mismatches: [{ index: 4, field: "CHAIN", expected: "aa", actual: "bb" }] }), 2)).toBe(
      "Checksum chain broke at index 4.",
    );
    expect(describeReplay(report({ chainValid: false, complete: false, compared: 0, matched: 0 }), 2)).toBe(
      "The checksum chain does not match.",
    );
    expect(describeReplay(report({ complete: false, dropped: 1, compared: 0, matched: 0 }), 2)).toBe(
      "Replay withheld. 1 record fell out of the window.",
    );
    expect(describeReplay(report({ complete: false, dropped: 2, compared: 0, matched: 0 }), 2)).toBe(
      "Replay withheld. 2 records fell out of the window.",
    );
    expect(describeReplay(report({ complete: false, pending: 1, compared: 0, matched: 0 }), 2)).toBe(
      "Replay withheld. A record is still open.",
    );
    expect(describeReplay(report({ complete: false, compared: 0, matched: 0 }), 2)).toBe(
      "Replay withheld. The log is not a full prefix.",
    );
  });

  it("names the first field that disagreed", () => {
    const broken = report({
      matched: 1,
      mismatches: [{ index: 2, field: "ORDER_ID", expected: "9", actual: "3" }],
    });
    expect(replayAgrees(broken)).toBe(false);
    expect(describeReplay(broken, 2)).toBe("1 mismatch. Index 2 ORDER_ID expected 9 and saw 3.");
    const blank = report({
      compared: 1,
      matched: 0,
      mismatches: [{ index: 1, field: "FAULT", expected: "", actual: "" }],
    });
    expect(describeReplay(blank, 2)).toBe("1 mismatch. Index 1 FAULT expected nothing and saw nothing.");
    expect(describeReplay(report({ compared: 4, matched: 2, mismatches: [] }), 2)).toBe("2 records do not agree.");
  });
});
