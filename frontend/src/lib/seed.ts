import type { PlaceOrderRequest, Side } from "../types";
import { formatTicks } from "./price";

/** Reference mids in scale-2 ticks. Steps of one dollar stay on the gold 0.10 tick. */
const MIDS: Record<string, number> = {
  "BTC-USD": 6_500_000,
  "ETH-USD": 350_000,
  "XAU-USD": 265_000,
};

const SIZES = [4, 6, 9, 5, 3];
const DOLLAR = 100;

export function sampleLiquidity(symbol: string, nonce: number, scale = 2): PlaceOrderRequest[] {
  const mid = MIDS[symbol];
  if (mid == null) {
    return [];
  }
  const orders: PlaceOrderRequest[] = [];
  SIZES.forEach((quantity, index) => {
    const distance = DOLLAR * (index + 1);
    orders.push(limit(symbol, "BUY", formatTicks(mid - distance, scale), quantity, nonce, index));
    orders.push(limit(symbol, "SELL", formatTicks(mid + distance, scale), quantity, nonce, index));
  });
  return orders;
}

function limit(
  symbol: string,
  side: Side,
  price: string,
  quantity: number,
  nonce: number,
  index: number,
): PlaceOrderRequest {
  return {
    symbol,
    side,
    type: "LIMIT",
    timeInForce: "GTC",
    price,
    quantity,
    clientOrderId: `seed-${nonce}-${side.toLowerCase()}-${index + 1}`,
    accountId: "DESK",
  };
}
