import { formatSigned, formatTicks, parseDecimal, parseSigned } from "./price";
import type { Depth, ExecutionReport, Order, Position, Trade } from "../types";

export interface Desk {
  book: Depth | null;
  trades: Trade[];
  orders: Order[];
  positions: Position[];
  reports: ExecutionReport[];
}

export interface StreamContext {
  symbol: string;
  account: string;
  priceScale: number;
}

export type StreamMessage =
  | {
      type: "snapshot";
      symbol: string;
      account: string | null;
      book: Depth;
      trades: Trade[];
      orders: Order[];
      positions: Position[];
      reports: ExecutionReport[];
    }
  | (Depth & { type: "book" })
  | { type: "trade"; trade: Trade }
  | { type: "execution"; report: ExecutionReport }
  | { type: "position"; position: Position }
  | { type: "error"; code: string; message: string }
  | { type: "pong" }
  | { type: "unsubscribed" };

export function emptyDesk(): Desk {
  return { book: null, trades: [], orders: [], positions: [], reports: [] };
}

export function applyStream(state: Desk, message: StreamMessage, context: StreamContext): Desk {
  switch (message.type) {
    case "snapshot": {
      if (message.symbol !== context.symbol) {
        return state;
      }
      return remark(
        {
          book: message.book,
          trades: message.trades.slice(0, 30),
          orders: message.orders.filter((order) => order.symbol === context.symbol),
          positions: [...message.positions].sort((a, b) => a.symbol.localeCompare(b.symbol)),
          reports: message.reports.slice(0, 20),
        },
        context.priceScale,
      );
    }
    case "book": {
      if (message.symbol !== context.symbol) {
        return state;
      }
      return remark(
        {
          ...state,
          book: { symbol: message.symbol, sequence: message.sequence, bids: message.bids, asks: message.asks },
        },
        context.priceScale,
      );
    }
    case "trade": {
      if (message.trade.symbol !== context.symbol) {
        return state;
      }
      if (state.trades.some((trade) => trade.tradeId === message.trade.tradeId)) {
        return state;
      }
      return { ...state, trades: [message.trade, ...state.trades].slice(0, 30) };
    }
    case "execution": {
      const report = message.report;
      if (report.symbol && report.symbol !== context.symbol) {
        return state;
      }
      if (report.accountId && report.accountId !== context.account) {
        return state;
      }
      const reports = [report, ...state.reports.filter((item) => item.orderId !== report.orderId || item.sequence !== report.sequence)];
      return { ...state, orders: applyExecution(state.orders, report), reports: reports.slice(0, 20) };
    }
    case "position": {
      if (message.position.accountId !== context.account) {
        return state;
      }
      const positions = [
        ...state.positions.filter((position) => position.symbol !== message.position.symbol),
        message.position,
      ].sort((a, b) => a.symbol.localeCompare(b.symbol));
      return remark({ ...state, positions }, context.priceScale);
    }
    default:
      return state;
  }
}

export function applyExecution(orders: Order[], report: ExecutionReport): Order[] {
  const next = orderFromReport(report);
  if (!next) {
    return orders;
  }
  const rest = orders.filter((order) => order.id !== next.id);
  if (next.status === "NEW" || next.status === "PARTIALLY_FILLED") {
    return [...rest, next].sort((a, b) => a.id - b.id);
  }
  return rest;
}

export function liveMark(book: Depth, scale: number): string | null {
  const bid = book.bids[0]?.price;
  const ask = book.asks[0]?.price;
  if (bid && ask) {
    const mid = Math.floor((parseDecimal(bid, scale) + parseDecimal(ask, scale)) / 2);
    return formatTicks(mid, scale);
  }
  return bid ?? ask ?? null;
}

export function unrealizedTicks(netQuantity: number, openCostTicks: number, markTicks: number): number {
  if (netQuantity === 0) {
    return 0;
  }
  const markValue = markTicks * Math.abs(netQuantity);
  if (!Number.isSafeInteger(markValue)) {
    throw new Error("pnl is too large");
  }
  return netQuantity > 0 ? markValue - openCostTicks : openCostTicks - markValue;
}

function remark(state: Desk, scale: number): Desk {
  if (!state.book) {
    return state;
  }
  const book = state.book;
  return {
    ...state,
    positions: state.positions.map((position) =>
      position.symbol === book.symbol ? withLiveMark(position, book, scale) : position,
    ),
  };
}

function withLiveMark(position: Position, book: Depth, scale: number): Position {
  const mark = liveMark(book, scale) ?? position.markPrice;
  if (!mark) {
    return position;
  }
  if (position.netQuantity === 0) {
    return { ...position, markPrice: mark, unrealizedPnl: formatSigned(0, scale) };
  }
  const pnl = unrealizedTicks(position.netQuantity, parseSigned(position.openCost, scale), parseDecimal(mark, scale));
  return { ...position, markPrice: mark, unrealizedPnl: formatSigned(pnl, scale) };
}

function orderFromReport(report: ExecutionReport): Order | null {
  if (!report.symbol || !report.type || !report.timeInForce || report.orderQuantity == null) {
    return null;
  }
  return {
    id: report.orderId,
    clientOrderId: report.clientOrderId ?? null,
    symbol: report.symbol,
    accountId: report.accountId,
    side: report.side,
    type: report.type,
    timeInForce: report.timeInForce,
    price: report.price ?? null,
    quantity: report.orderQuantity,
    executedQuantity: report.cumulativeQuantity,
    leavesQuantity: report.leavesQuantity,
    status: report.orderStatus,
    rejectReason: report.rejectReason,
    sequence: report.sequence,
    prevention: report.prevention,
    preventedQuantity: report.preventedQuantity ?? 0,
  };
}
