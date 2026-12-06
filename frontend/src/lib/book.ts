import type { Depth, DepthLevel } from "../types";
import { formatTicks, parseDecimal } from "./price";

export interface LadderRow {
  price: string;
  quantity: number;
  orderCount: number;
  cumulative: number;
  depth: number;
}

export interface Ladder {
  asks: LadderRow[];
  bids: LadderRow[];
  spread: string | null;
  mid: string | null;
  bestBid: string | null;
  bestAsk: string | null;
}

interface CountedLevel {
  price: string;
  quantity: number;
  orderCount: number;
  cumulative: number;
}

/** Asks are returned worst-first so the best ask sits against the spread. Cumulative size builds away from the mid. */
export function presentBook(depth: Depth, priceScale: number): Ladder {
  const bids = withDepth(cumulative(depth.bids), depth);
  const asks = withDepth(cumulative(depth.asks), depth).slice().reverse();
  const bestBid = depth.bids[0]?.price ?? null;
  const bestAsk = depth.asks[0]?.price ?? null;
  if (!bestBid || !bestAsk) {
    return { asks, bids, spread: null, mid: null, bestBid, bestAsk };
  }
  const bidTicks = parseDecimal(bestBid, priceScale);
  const askTicks = parseDecimal(bestAsk, priceScale);
  if (askTicks < bidTicks) {
    return { asks, bids, spread: null, mid: null, bestBid, bestAsk };
  }
  return {
    asks,
    bids,
    spread: formatTicks(askTicks - bidTicks, priceScale),
    mid: formatMid(bidTicks, askTicks, priceScale),
    bestBid,
    bestAsk,
  };
}

export function formatMid(bidTicks: number, askTicks: number, scale: number): string {
  const sum = bidTicks + askTicks;
  if (sum % 2 === 0) {
    return formatTicks(sum / 2, scale);
  }
  return formatTicks(sum * 5, scale + 1);
}

function cumulative(levels: DepthLevel[]): CountedLevel[] {
  let running = 0;
  return levels.map((level) => {
    running += level.quantity;
    return {
      price: level.price,
      quantity: level.quantity,
      orderCount: level.orderCount,
      cumulative: running,
    };
  });
}

function withDepth(levels: CountedLevel[], depth: Depth): LadderRow[] {
  const maxQuantity = Math.max(
    1,
    ...depth.bids.map((level) => level.quantity),
    ...depth.asks.map((level) => level.quantity),
  );
  return levels.map((level) => ({ ...level, depth: level.quantity / maxQuantity }));
}
