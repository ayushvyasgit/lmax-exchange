import type {
  Depth,
  Instrument,
  Order,
  OrdersResponse,
  PlaceOrderRequest,
  PlaceOrderResponse,
  Trade,
} from "../types";

export class ApiError extends Error {
  readonly status: number;
  readonly code: string;

  constructor(status: number, code: string, message: string) {
    super(message);
    this.name = "ApiError";
    this.status = status;
    this.code = code;
  }
}

export interface ExchangeApi {
  health(): Promise<{ status: string }>;
  instruments(): Promise<Instrument[]>;
  book(symbol: string, depth: number): Promise<Depth>;
  trades(symbol: string, limit: number): Promise<Trade[]>;
  orders(symbol: string, working: boolean): Promise<Order[]>;
  place(order: PlaceOrderRequest): Promise<PlaceOrderResponse>;
  cancel(id: number): Promise<Order>;
}

type FetchLike = (input: RequestInfo | URL, init?: RequestInit) => Promise<Response>;

export function createHttpClient(fetchImpl: FetchLike = fetch, root = import.meta.env.VITE_API_BASE ?? ""): ExchangeApi {
  async function request<T>(path: string, init: RequestInit | undefined, ok: number[]): Promise<T> {
    const response = await fetchImpl(`${root}${path}`, {
      ...init,
      headers: {
        Accept: "application/json",
        ...(init?.body ? { "Content-Type": "application/json" } : {}),
        ...init?.headers,
      },
    });
    const text = await response.text();
    let body: unknown = null;
    if (text) {
      try {
        body = JSON.parse(text) as unknown;
      } catch {
        throw new ApiError(response.status, "BAD_RESPONSE", "response was not JSON");
      }
    }
    if (!ok.includes(response.status)) {
      const error = body as { code?: string; message?: string } | null;
      throw new ApiError(
        response.status,
        error?.code ?? `HTTP_${response.status}`,
        error?.message ?? response.statusText,
      );
    }
    return body as T;
  }

  return {
    health: () => request("/health", undefined, [200]),
    instruments: () => request("/api/v1/instruments", undefined, [200]),
    book: (symbol, depth) =>
      request(`/api/v1/books/${encodeURIComponent(symbol)}?depth=${depth}`, undefined, [200]),
    trades: (symbol, limit) =>
      request(`/api/v1/trades?symbol=${encodeURIComponent(symbol)}&limit=${limit}`, undefined, [200]),
    orders: async (symbol, working) => {
      const body = await request<OrdersResponse>(
        `/api/v1/orders?symbol=${encodeURIComponent(symbol)}&working=${working}`,
        undefined,
        [200],
      );
      return body.orders;
    },
    place: (order) =>
      request("/api/v1/orders", { method: "POST", body: JSON.stringify(order) }, [201, 422]),
    cancel: (id) => request(`/api/v1/orders/${id}`, { method: "DELETE" }, [200]),
  };
}

export const httpClient = createHttpClient();
