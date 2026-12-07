import { useCallback, useEffect, useReducer, useRef } from "react";
import type { ExchangeApi } from "./api/client";
import type { MarketConnect } from "./api/stream";
import { applyStream, emptyDesk, type Desk, type StreamMessage } from "./lib/desk";

type Action =
  | { type: "reset" }
  | { type: "poll"; book: Desk["book"]; trades: Desk["trades"]; orders: Desk["orders"]; positions: Desk["positions"] }
  | { type: "health"; health: "up" | "down" }
  | { type: "message"; message: StreamMessage; symbol: string; account: string; priceScale: number };

function reduce(state: Desk & { health: "up" | "down" }, action: Action): Desk & { health: "up" | "down" } {
  switch (action.type) {
    case "reset":
      return { ...emptyDesk(), health: "down" };
    case "poll":
      return {
        ...state,
        book: action.book,
        trades: action.trades,
        orders: action.orders,
        positions: action.positions,
        health: "up",
      };
    case "health":
      return { ...state, health: action.health };
    case "message":
      return {
        ...applyStream(state, action.message, {
          symbol: action.symbol,
          account: action.account,
          priceScale: action.priceScale,
        }),
        health: state.health,
      };
  }
}

export function useMarket(
  client: ExchangeApi,
  symbol: string,
  pollMs: number,
  account: string,
  connect: MarketConnect | null,
  priceScale: number,
) {
  const [state, dispatch] = useReducer(reduce, { ...emptyDesk(), health: "down" as const });
  const scaleRef = useRef(priceScale);
  scaleRef.current = priceScale;

  const refresh = useCallback(async () => {
    const [book, trades, orders, positions] = await Promise.all([
      client.book(symbol, 12),
      client.trades(symbol, 30),
      client.orders(symbol, true, account),
      client.positions(account),
    ]);
    return { book, trades, orders, positions };
  }, [account, client, symbol]);

  useEffect(() => {
    if (connect) {
      return;
    }
    let cancelled = false;
    const pull = () => {
      refresh()
        .then((snapshot) => {
          if (!cancelled) {
            dispatch({ type: "poll", ...snapshot });
          }
        })
        .catch(() => {
          if (!cancelled) {
            dispatch({ type: "health", health: "down" });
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
  }, [connect, pollMs, refresh]);

  useEffect(() => {
    if (!connect) {
      return;
    }
    dispatch({ type: "reset" });
    return connect(
      { symbol, account, depth: 12, trades: 30 },
      {
        onStatus: (status) => dispatch({ type: "health", health: status === "live" ? "up" : "down" }),
        onMessage: (message) =>
          dispatch({
            type: "message",
            message,
            symbol,
            account,
            priceScale: scaleRef.current,
          }),
      },
    );
  }, [account, connect, symbol]);

  const reload = useCallback(async () => {
    if (connect) {
      return;
    }
    const snapshot = await refresh();
    dispatch({ type: "poll", ...snapshot });
  }, [connect, refresh]);

  return { ...state, reload };
}
