import { describe, expect, it } from "vitest";
import { describeExecution } from "./report";
import type { Order, PlaceOrderResponse, Trade } from "../types";

function order(overrides: Partial<Order>): Order {
  return {
    id: 1,
    clientOrderId: "ui-1",
    symbol: "BTC-USD",
    side: "BUY",
    type: "LIMIT",
    timeInForce: "GTC",
    price: "100.00",
    quantity: 4,
    executedQuantity: 0,
    leavesQuantity: 4,
    status: "NEW",
    rejectReason: null,
    sequence: 1,
    ...overrides,
  };
}

function trade(overrides: Partial<Trade>): Trade {
  return {
    tradeId: 1,
    symbol: "BTC-USD",
    price: "100.00",
    quantity: 4,
    aggressorOrderId: 2,
    restingOrderId: 1,
    aggressorSide: "BUY",
    sequence: 2,
    ...overrides,
  };
}

function response(partial: Partial<PlaceOrderResponse>): PlaceOrderResponse {
  return { order: order({}), trades: [], reports: [], ...partial };
}

describe("describeExecution", () => {
  it("describes a rest, a fill, a partial, and a reject", () => {
    expect(describeExecution(response({}))).toBe("Working buy 4 @ 100.00");
    expect(describeExecution(response({
      order: order({ status: "FILLED", executedQuantity: 4, leavesQuantity: 0 }),
      trades: [trade({})],
    }))).toBe("Bought 4 @ 100.00");
    expect(describeExecution(response({
      order: order({ status: "PARTIALLY_FILLED", executedQuantity: 2, leavesQuantity: 2, price: "102.00" }),
      trades: [trade({ quantity: 1, price: "100.00" }), trade({ tradeId: 2, quantity: 1, price: "101.00" })],
    }))).toBe("Bought 1 @ 100.00, 1 @ 101.00; 2 working @ 102.00");
    expect(describeExecution(response({
      order: order({ status: "REJECTED", rejectReason: "FOK_NOT_FILLABLE", leavesQuantity: 4 }),
    }))).toBe("Fill-or-kill could not be filled in full.");
    expect(describeExecution(response({
      order: order({ status: "EXPIRED", side: "SELL", executedQuantity: 1, leavesQuantity: 2 }),
      trades: [trade({ quantity: 1, aggressorSide: "SELL" })],
    }))).toBe("Sold 1 @ 100.00; remainder closed");
    expect(describeExecution(response({
      order: order({
        status: "CANCELLED",
        prevention: "DECREMENT",
        preventedQuantity: 4,
        leavesQuantity: 0,
        executedQuantity: 0,
      }),
    }))).toBe("Self-trade prevented. 4 removed.");
    expect(describeExecution(response({
      order: order({
        status: "FILLED",
        prevention: "DECREMENT",
        preventedQuantity: 2,
        executedQuantity: 3,
        leavesQuantity: 0,
      }),
      trades: [trade({ quantity: 3 })],
    }))).toBe("Bought 3 @ 100.00. 2 removed.");
  });
});
