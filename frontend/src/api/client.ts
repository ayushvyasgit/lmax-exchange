import type {
  Account,
  Depth,
  Instrument,
  Order,
  OrdersResponse,
  PlaceOrderRequest,
  IngressStatus,
  BookSnapshot,
  JournalSnapshot,
  OutputStatus,
  DurableStatus,
  LatencyReport,
  ProbeRequest,
  SnapshotCatalog,
  SnapshotCheck,
  PlaceOrderResponse,
  ReplicationStatus,
  UnmarshalStatus,
  Position,
  ReplayReport,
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

interface PositionsResponse {
  account: string;
  positions: Position[];
}

export interface ExchangeApi {
  health(): Promise<{ status: string }>;
  instruments(): Promise<Instrument[]>;
  accounts(): Promise<Account[]>;
  book(symbol: string, depth: number): Promise<Depth>;
  trades(symbol: string, limit: number): Promise<Trade[]>;
  orders(symbol: string, working: boolean, account?: string): Promise<Order[]>;
  positions(account: string): Promise<Position[]>;
  place(order: PlaceOrderRequest): Promise<PlaceOrderResponse>;
  cancel(id: number): Promise<Order>;
  ingress(): Promise<IngressStatus>;
  output(): Promise<OutputStatus>;
  journal(limit?: number): Promise<JournalSnapshot>;
  replay(): Promise<ReplayReport>;
  snapshots(): Promise<SnapshotCatalog>;
  takeSnapshot(): Promise<BookSnapshot>;
  snapshot(id: number): Promise<BookSnapshot>;
  checkSnapshot(id: number): Promise<SnapshotCheck>;
  durability(): Promise<DurableStatus>;
  latency(): Promise<LatencyReport>;
  measureLatency(request: ProbeRequest): Promise<LatencyReport>;
  replication(limit?: number): Promise<ReplicationStatus>;
  unmarshal(): Promise<UnmarshalStatus>;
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
    accounts: () => request("/api/v1/accounts", undefined, [200]),
    book: (symbol, depth) =>
      request(`/api/v1/books/${encodeURIComponent(symbol)}?depth=${depth}`, undefined, [200]),
    trades: (symbol, limit) =>
      request(`/api/v1/trades?symbol=${encodeURIComponent(symbol)}&limit=${limit}`, undefined, [200]),
    orders: async (symbol, working, account) => {
      const accountQuery = account ? `&account=${encodeURIComponent(account)}` : "";
      const body = await request<OrdersResponse>(
        `/api/v1/orders?symbol=${encodeURIComponent(symbol)}&working=${working}${accountQuery}`,
        undefined,
        [200],
      );
      return body.orders;
    },
    positions: async (account) => {
      const body = await request<PositionsResponse>(
        `/api/v1/positions?account=${encodeURIComponent(account)}`,
        undefined,
        [200],
      );
      return body.positions;
    },
    place: (order) =>
      request("/api/v1/orders", { method: "POST", body: JSON.stringify(order) }, [201, 422]),
    cancel: (id) => request(`/api/v1/orders/${id}`, { method: "DELETE" }, [200]),
    ingress: () => request("/api/v1/ingress", undefined, [200]),
    output: () => request("/api/v1/output", undefined, [200]),
    journal: (limit = 16) => request(`/api/v1/journal?limit=${limit}`, undefined, [200]),
    replay: () => request("/api/v1/journal/replay", undefined, [200]),
    snapshots: () => request("/api/v1/snapshots", undefined, [200]),
    takeSnapshot: () => request("/api/v1/snapshots", { method: "POST" }, [201]),
    snapshot: (id) => request(`/api/v1/snapshots/${id}`, undefined, [200]),
    checkSnapshot: (id) => request(`/api/v1/snapshots/${id}/check`, undefined, [200]),
    durability: () => request("/api/v1/durability", undefined, [200]),
    latency: () => request("/api/v1/latency", undefined, [200]),
    measureLatency: (body) =>
      request("/api/v1/latency", { method: "POST", body: JSON.stringify(body) }, [202]),
    replication: (limit = 8) => request(`/api/v1/replication?limit=${limit}`, undefined, [200]),
    unmarshal: () => request("/api/v1/unmarshal", undefined, [200]),
  };
}

export const httpClient = createHttpClient();
