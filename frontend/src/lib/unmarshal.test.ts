import { describe, expect, it } from "vitest";
import type { DecodedCommand, UnmarshalStatus } from "../types";
import {
  decodedAgrees,
  describeDecodeReject,
  describeDecoded,
  describeUnmarshal,
  describeUnmarshalCounts,
  unmarshalTone,
} from "./unmarshal";

const line = "ENTER 7:BTC-USD BUY LIMIT GTC 10000 1 4:desk 4:DESK";

function command(overrides: Partial<DecodedCommand> = {}): DecodedCommand {
  return {
    index: 4,
    kind: "ENTER",
    symbol: "BTC-USD",
    side: "BUY",
    type: "LIMIT",
    timeInForce: "GTC",
    price: "100.00",
    priceTicks: 10000,
    quantity: 1,
    clientOrderId: "desk",
    accountId: "DESK",
    cancelOrderId: null,
    line,
    ...overrides,
  };
}

function status(overrides: Partial<UnmarshalStatus> = {}): UnmarshalStatus {
  return {
    decoded: 4,
    rejected: 0,
    malformed: 0,
    lastReject: null,
    lastRejectDetail: null,
    lastRejectIndex: 0,
    command: command(),
    ...overrides,
  };
}

describe("decoded command text", () => {
  it("names a limit and a market and a cancel", () => {
    expect(describeDecoded(command())).toBe("BUY 1 BTC-USD @ 100.00 LIMIT GTC · DESK · desk");
    expect(
      describeDecoded(
        command({
          side: "SELL",
          type: "MARKET",
          timeInForce: "IOC",
          price: null,
          priceTicks: null,
          quantity: 3,
          clientOrderId: null,
          accountId: null,
          symbol: "ETH-USD",
        }),
      ),
    ).toBe("SELL 3 ETH-USD @ MKT MARKET IOC");
    expect(describeDecoded(command({ kind: "CANCEL", cancelOrderId: 15, symbol: null, side: null }))).toBe(
      "CANCEL 15",
    );
    expect(describeDecoded(command({ prevention: "CANCEL_BOTH" }))).toBe(
      "BUY 1 BTC-USD @ 100.00 LIMIT GTC · DESK · desk · CANCEL_BOTH",
    );
    expect(describeDecoded(command({ prevention: "ALLOW" }))).toBe("BUY 1 BTC-USD @ 100.00 LIMIT GTC · DESK · desk");
  });

  it("agrees only when the index and the bytes match", () => {
    const replica = { index: 4, line };
    expect(decodedAgrees(command(), replica)).toBe(true);
    expect(decodedAgrees(command({ index: 3 }), replica)).toBe(false);
    expect(decodedAgrees(command({ line: "CANCEL 15" }), replica)).toBe(false);
    expect(decodedAgrees(null, replica)).toBe(false);
    expect(decodedAgrees(command(), null)).toBe(false);
  });

  it("places the decoded command beside the replica line", () => {
    const replica = { index: 4, line };
    expect(describeUnmarshal(status(), replica)).toBe(
      "Decoded #4 BUY 1 BTC-USD @ 100.00 LIMIT GTC · DESK · desk · matches this line",
    );
    expect(describeUnmarshal(status({ command: command({ line: "CANCEL 9" }) }), replica)).toBe(
      "Decoded #4 BUY 1 BTC-USD @ 100.00 LIMIT GTC · DESK · desk · disagrees with this line",
    );
    expect(describeUnmarshal(status(), { index: 5, line: "CANCEL 1" })).toBe(
      "Decoded #4 BUY 1 BTC-USD @ 100.00 LIMIT GTC · DESK · desk · replica line is #5",
    );
    expect(describeUnmarshal(status(), null)).toBe(
      "Decoded #4 BUY 1 BTC-USD @ 100.00 LIMIT GTC · DESK · desk · the replica has no line yet",
    );
    expect(describeUnmarshal(status({ decoded: 0, command: null }), null)).toBe("No command has been decoded.");
  });

  it("names a reject and counts a malformed line", () => {
    const refused = status({
      decoded: 1,
      rejected: 2,
      malformed: 1,
      lastReject: "PRICE",
      lastRejectDetail: "price 100 does not match the command 200",
      lastRejectIndex: 6,
      command: null,
    });
    expect(describeDecodeReject(refused)).toBe(
      "Last decode reject PRICE at index 6: price 100 does not match the command 200",
    );
    expect(describeUnmarshal(refused, null)).toBe(
      "Last decode reject PRICE at index 6: price 100 does not match the command 200",
    );
    expect(describeUnmarshalCounts(refused)).toBe("Decoded 1 · Rejected 2 · 1 malformed");
    expect(describeUnmarshalCounts(status({ malformed: 3, rejected: 3 }))).toBe(
      "Decoded 4 · Rejected 3 · 3 malformed",
    );
    expect(describeUnmarshalCounts(status())).toBe("Decoded 4 · Rejected 0");
    expect(describeDecodeReject(status())).toBeNull();
  });

  it("waits after a reject and marks a line that is not the replica line", () => {
    const replica = { index: 4, line };
    expect(unmarshalTone(status(), replica)).toBe("ok");
    expect(unmarshalTone(status({ rejected: 1, lastReject: "SIDE", lastRejectIndex: 2 }), replica)).toBe("wait");
    expect(unmarshalTone(status({ command: command({ line: "CANCEL 1" }) }), replica)).toBe("bad");
    expect(
      unmarshalTone(
        status({ decoded: 0, rejected: 1, malformed: 1, lastReject: "LINE", lastRejectIndex: 1, command: null }),
        null,
      ),
    ).toBe("bad");
    expect(unmarshalTone(status(), { index: 9, line: "CANCEL 1" })).toBe("wait");
  });
});