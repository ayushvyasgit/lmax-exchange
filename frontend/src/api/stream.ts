import type { StreamMessage } from "../lib/desk";

export interface SubscribeRequest {
  symbol: string;
  account: string;
  depth: number;
  trades: number;
}

export interface StreamHandlers {
  onStatus: (status: "connecting" | "live" | "down") => void;
  onMessage: (message: StreamMessage) => void;
}

export interface MarketSocket {
  onopen: (() => void) | null;
  onmessage: ((event: { data: string }) => void) | null;
  onclose: (() => void) | null;
  onerror: (() => void) | null;
  send(data: string): void;
  close(): void;
}

export type SocketFactory = (url: string) => MarketSocket;
export type MarketConnect = (request: SubscribeRequest, handlers: StreamHandlers) => () => void;

const TYPES = new Set(["snapshot", "book", "trade", "execution", "position", "error", "pong", "unsubscribed"]);

export function marketUrl(): string {
  const configured = import.meta.env.VITE_WS_URL;
  if (typeof configured === "string" && configured.length > 0) {
    return configured;
  }
  if (typeof location === "undefined") {
    return "ws://127.0.0.1:8081/ws/v1/market";
  }
  const proto = location.protocol === "https:" ? "wss:" : "ws:";
  return `${proto}//${location.host}/ws/v1/market`;
}

export function parseStreamMessage(raw: string): StreamMessage | null {
  let body: unknown;
  try {
    body = JSON.parse(raw) as unknown;
  } catch {
    return null;
  }
  if (!body || typeof body !== "object" || !("type" in body)) {
    return null;
  }
  const type = (body as { type?: unknown }).type;
  if (typeof type !== "string" || !TYPES.has(type)) {
    return null;
  }
  return body as StreamMessage;
}

export function connectMarket(
  url: string,
  request: SubscribeRequest,
  handlers: StreamHandlers,
  factory: SocketFactory = browserSocket,
): () => void {
  let stopped = false;
  let current: MarketSocket | null = null;
  let attempt = 0;
  let timer = 0;

  const open = () => {
    if (stopped) {
      return;
    }
    handlers.onStatus("connecting");
    const socket = factory(url);
    current = socket;
    socket.onopen = () => {
      attempt = 0;
      socket.send(
        JSON.stringify({
          op: "subscribe",
          symbol: request.symbol,
          account: request.account,
          depth: request.depth,
          trades: request.trades,
        }),
      );
    };
    socket.onmessage = (event) => {
      const message = parseStreamMessage(event.data);
      if (!message) {
        return;
      }
      if (message.type === "snapshot") {
        handlers.onStatus("live");
      }
      handlers.onMessage(message);
    };
    socket.onerror = () => {
      // onclose follows and decides whether to retry.
    };
    socket.onclose = () => {
      if (stopped) {
        return;
      }
      handlers.onStatus("down");
      const delay = Math.min(5_000, 300 * 2 ** attempt);
      attempt += 1;
      timer = window.setTimeout(open, delay);
    };
  };

  open();
  return () => {
    stopped = true;
    window.clearTimeout(timer);
    current?.close();
  };
}

export const browserMarket: MarketConnect = (request, handlers) => connectMarket(marketUrl(), request, handlers);

function browserSocket(url: string): MarketSocket {
  const socket = new WebSocket(url);
  const wrapped: MarketSocket = {
    onopen: null,
    onmessage: null,
    onclose: null,
    onerror: null,
    send: (data) => socket.send(data),
    close: () => socket.close(),
  };
  socket.addEventListener("open", () => wrapped.onopen?.());
  socket.addEventListener("message", (event) => wrapped.onmessage?.({ data: String(event.data) }));
  socket.addEventListener("close", () => wrapped.onclose?.());
  socket.addEventListener("error", () => wrapped.onerror?.());
  return wrapped;
}
