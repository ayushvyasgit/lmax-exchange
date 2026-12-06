import { useCallback, useEffect, useState } from "react";
import type { ExchangeApi } from "./api/client";
import type { Depth, Order, Trade } from "./types";

export function useMarket(client: ExchangeApi, symbol: string, pollMs: number) {
  const [book, setBook] = useState<Depth | null>(null);
  const [trades, setTrades] = useState<Trade[]>([]);
  const [orders, setOrders] = useState<Order[]>([]);
  const [health, setHealth] = useState<"up" | "down">("down");

  const refresh = useCallback(async () => {
    const [nextBook, nextTrades, nextOrders] = await Promise.all([
      client.book(symbol, 12),
      client.trades(symbol, 30),
      client.orders(symbol, true),
    ]);
    return { nextBook, nextTrades, nextOrders };
  }, [client, symbol]);

  useEffect(() => {
    let cancelled = false;
    const pull = () => {
      refresh()
        .then((snapshot) => {
          if (cancelled) {
            return;
          }
          setBook(snapshot.nextBook);
          setTrades(snapshot.nextTrades);
          setOrders(snapshot.nextOrders);
          setHealth("up");
        })
        .catch(() => {
          if (!cancelled) {
            setHealth("down");
          }
        });
    };
    pull();
    if (pollMs <= 0) {
      return () => {
        cancelled = true;
      };
    }
    const timer = window.setInterval(pull, pollMs);
    return () => {
      cancelled = true;
      window.clearInterval(timer);
    };
  }, [pollMs, refresh]);

  const reload = useCallback(async () => {
    const snapshot = await refresh();
    setBook(snapshot.nextBook);
    setTrades(snapshot.nextTrades);
    setOrders(snapshot.nextOrders);
    setHealth("up");
  }, [refresh]);

  return { book, trades, orders, health, reload };
}
