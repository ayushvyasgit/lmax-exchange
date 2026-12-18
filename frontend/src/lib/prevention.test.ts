import { describe, expect, it } from "vitest";
import type { ExecutionReport, Order, PlaceOrderResponse } from "../types";
import {
  describePrevention,
  preventionDetail,
  preventionLabel,
  preventionSuffix,
  preventionText,
  PREVENTION_MODES,
} from "./prevention";

function order(overrides: Partial<Order> = {}): Order {
  return {
    id: 4,
    clientOrderId: "ui-1",
    symbol: "BTC-USD",
    accountId: "DESK",
    side: "BUY",
    type: "LIMIT",
    timeInForce: "GTC",
    price: "100.00",
    quantity: 5,
    executedQuantity: 0,
    leavesQuantity: 5,
    status: "NEW",
    rejectReason: null,
    sequence: 3,
    prevention: "DECREMENT",
    preventedQuantity: 0,
    ...overrides,
  };
}

function report(overrides: Partial<ExecutionReport> = {}): ExecutionReport {
  return {
    orderId: 1,
    side: "SELL",
    execType: "PREVENTED",
    orderStatus: "CANCELLED",
    lastQuantity: 2,
    lastPrice: null,
    cumulativeQuantity: 0,
    leavesQuantity: 0,
    tradeId: null,
    rejectReason: null,
    text: "self-trade prevented: resting order cancelled",
    sequence: 4,
    ...overrides,
  };
}

function response(partial: Partial<PlaceOrderResponse>): PlaceOrderResponse {
  return { order: order(), trades: [], reports: [], ...partial };
}

describe("prevention text", () => {
  it("names every mode and omits allow from a command line", () => {
    expect(PREVENTION_MODES.map((item) => item.mode)).toEqual([
      "ALLOW",
      "CANCEL_RESTING",
      "CANCEL_AGGRESSOR",
      "CANCEL_BOTH",
      "DECREMENT",
    ]);
    expect(preventionLabel("CANCEL_BOTH")).toBe("Cancel both");
    expect(preventionLabel(undefined)).toBe("Allow");
    expect(preventionDetail("DECREMENT")).toMatch(/Nothing prints/);
    expect(preventionSuffix("ALLOW")).toBe("");
    expect(preventionSuffix(null)).toBe("");
    expect(preventionSuffix("CANCEL_RESTING")).toBe(" · CANCEL_RESTING");
  });

  it("describes a decrement, a cancelled aggressor, and cancelled resting orders", () => {
    expect(describePrevention(response({
      order: order({ status: "CANCELLED", leavesQuantity: 0, preventedQuantity: 4 }),
    }))).toBe("Self-trade prevented. 4 removed.");
    expect(describePrevention(response({
      order: order({ leavesQuantity: 2, preventedQuantity: 3 }),
    }))).toBe("Self-trade prevented. 3 removed, 2 still open.");
    expect(describePrevention(response({
      order: order({
        status: "CANCELLED",
        prevention: "CANCEL_AGGRESSOR",
        leavesQuantity: 4,
        preventedQuantity: 0,
      }),
    }))).toBe("Self-trade prevented. Cancel aggressor cancelled the order.");
    expect(describePrevention(response({
      order: order({ prevention: "CANCEL_RESTING", leavesQuantity: 5, preventedQuantity: 0 }),
      reports: [report({}), report({ orderId: 2, sequence: 5 })],
    }))).toBe("2 resting orders cancelled. 5 working @ 100.00.");
    expect(describePrevention(response({
      order: order({ prevention: "ALLOW", preventedQuantity: 0 }),
      trades: [{
        tradeId: 1,
        symbol: "BTC-USD",
        price: "100.00",
        quantity: 5,
        aggressorOrderId: 4,
        restingOrderId: 1,
        aggressorSide: "BUY",
        sequence: 6,
      }],
    }))).toBeNull();
  });

  it("shows prevention text only on a prevention report", () => {
    expect(preventionText(report({}))).toBe("self-trade prevented: resting order cancelled");
    expect(preventionText(report({ execType: "TRADE", text: "filled" }))).toBeNull();
    expect(preventionText(report({ text: null }))).toBeNull();
  });
});
