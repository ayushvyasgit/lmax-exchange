import { describe, expect, it } from "vitest";
import { applyStream, emptyDesk, liveMark, unrealizedTicks, type StreamMessage } from "./desk";
import type { ExecutionReport, Order, Position } from "../types";

const context = { symbol: "BTC-USD", account: "TAKER", priceScale: 2 };

const longPosition: Position = {
  accountId: "TAKER",
  symbol: "BTC-USD",
  netQuantity: 2,
  exposure: "LONG",
  averagePrice: "100.00",
  openCost: "200.00",
  realizedPnl: "0.00",
  unrealizedPnl: "0.00",
  markPrice: "100.00",
  buyQuantity: 2,
  sellQuantity: 0,
  tradeCount: 1,
  sequence: 4,
};

function report(partial: Partial<ExecutionReport> & Pick<ExecutionReport, "execType" | "orderStatus">): ExecutionReport {
  return {
    orderId: 7,
    clientOrderId: "ui-1",
    symbol: "BTC-USD",
    accountId: "TAKER",
    side: "BUY",
    type: "LIMIT",
    timeInForce: "GTC",
    price: "99.00",
    orderQuantity: 2,
    lastQuantity: 0,
    lastPrice: null,
    cumulativeQuantity: 0,
    leavesQuantity: 2,
    tradeId: null,
    rejectReason: null,
    text: null,
    sequence: 2,
    ...partial,
  };
}

describe("applyStream", () => {
  it("replaces the desk from a snapshot and ignores another symbol", () => {
    const snapshot: StreamMessage = {
      type: "snapshot",
      symbol: "BTC-USD",
      account: "TAKER",
      book: { symbol: "BTC-USD", sequence: 3, bids: [{ price: "99.00", quantity: 2, orderCount: 1 }], asks: [] },
      trades: [],
      orders: [resting(7)],
      positions: [longPosition],
      reports: [],
    };
    const next = applyStream(emptyDesk(), snapshot, context);
    expect(next.orders.map((order) => order.id)).toEqual([7]);
    expect(next.positions[0]?.markPrice).toBe("99.00");
    expect(next.positions[0]?.unrealizedPnl).toBe("-2.00");
    expect(applyStream(next, { ...snapshot, symbol: "ETH-USD" }, context).book?.symbol).toBe("BTC-USD");
  });

  it("prepends a print once and keeps a partial working", () => {
    const opened = applyStream(
      emptyDesk(),
      { type: "execution", report: report({ execType: "NEW", orderStatus: "NEW" }) },
      context,
    );
    expect(opened.orders).toHaveLength(1);
    const partial = applyStream(
      opened,
      {
        type: "execution",
        report: report({
          execType: "TRADE",
          orderStatus: "PARTIALLY_FILLED",
          lastQuantity: 1,
          lastPrice: "99.00",
          cumulativeQuantity: 1,
          leavesQuantity: 1,
          tradeId: 4,
          sequence: 5,
        }),
      },
      context,
    );
    expect(partial.orders[0]?.leavesQuantity).toBe(1);
    expect(partial.reports).toHaveLength(2);

    const withPrint = applyStream(
      partial,
      {
        type: "trade",
        trade: {
          tradeId: 4,
          symbol: "BTC-USD",
          price: "99.00",
          quantity: 1,
          aggressorOrderId: 8,
          restingOrderId: 7,
          aggressorSide: "SELL",
          sequence: 5,
        },
      },
      context,
    );
    expect(applyStream(withPrint, withPrint.trades.length ? { type: "trade", trade: withPrint.trades[0] } : { type: "pong" }, context).trades).toHaveLength(1);
    const filled = applyStream(
      withPrint,
      {
        type: "execution",
        report: report({
          execType: "TRADE",
          orderStatus: "FILLED",
          lastQuantity: 1,
          lastPrice: "99.00",
          cumulativeQuantity: 2,
          leavesQuantity: 0,
          tradeId: 5,
          sequence: 6,
        }),
      },
      context,
    );
    expect(filled.orders).toHaveLength(0);
  });

  it("keeps a decremented order and drops one that prevention cancelled", () => {
    const opened = applyStream(
      emptyDesk(),
      { type: "execution", report: report({ execType: "NEW", orderStatus: "NEW", prevention: "DECREMENT" }) },
      context,
    );
    const reduced = applyStream(
      opened,
      {
        type: "execution",
        report: report({
          execType: "PREVENTED",
          orderStatus: "NEW",
          prevention: "DECREMENT",
          lastQuantity: 1,
          leavesQuantity: 1,
          preventedQuantity: 1,
          text: "self-trade prevented: quantity decremented",
          sequence: 5,
        }),
      },
      context,
    );
    expect(reduced.orders).toHaveLength(1);
    expect(reduced.orders[0]?.leavesQuantity).toBe(1);
    expect(reduced.orders[0]?.preventedQuantity).toBe(1);
    expect(reduced.orders[0]?.prevention).toBe("DECREMENT");

    const cancelled = applyStream(
      reduced,
      {
        type: "execution",
        report: report({
          execType: "PREVENTED",
          orderStatus: "CANCELLED",
          prevention: "CANCEL_AGGRESSOR",
          lastQuantity: 1,
          leavesQuantity: 0,
          preventedQuantity: 2,
          sequence: 6,
        }),
      },
      context,
    );
    expect(cancelled.orders).toHaveLength(0);
    expect(cancelled.reports[0]?.execType).toBe("PREVENTED");
  });

  it("ignores another account and marks a short from the touch", () => {
    const ignored = applyStream(
      emptyDesk(),
      { type: "execution", report: report({ accountId: "DESK", execType: "NEW", orderStatus: "NEW" }) },
      context,
    );
    expect(ignored.orders).toHaveLength(0);

    const short: Position = { ...longPosition, netQuantity: -2, exposure: "SHORT", sellQuantity: 2, buyQuantity: 0 };
    const marked = applyStream(
      { ...emptyDesk(), positions: [short] },
      {
        type: "book",
        symbol: "BTC-USD",
        sequence: 8,
        bids: [{ price: "99.00", quantity: 1, orderCount: 1 }],
        asks: [{ price: "101.00", quantity: 1, orderCount: 1 }],
      },
      context,
    );
    expect(marked.positions[0]?.markPrice).toBe("100.00");
    expect(marked.positions[0]?.unrealizedPnl).toBe("0.00");
    expect(liveMark(marked.book!, 2)).toBe("100.00");
    expect(unrealizedTicks(-2, 20_000, 10_100)).toBe(-200);
  });
});

function resting(id: number): Order {
  return {
    id,
    clientOrderId: "desk",
    symbol: "BTC-USD",
    accountId: "TAKER",
    side: "BUY",
    type: "LIMIT",
    timeInForce: "GTC",
    price: "99.00",
    quantity: 2,
    executedQuantity: 0,
    leavesQuantity: 2,
    status: "NEW",
    rejectReason: null,
    sequence: 2,
  };
}
