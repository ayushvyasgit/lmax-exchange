import { describe, expect, it, vi } from "vitest";
import { ApiError, createHttpClient } from "./client";

function jsonResponse(status: number, body: unknown): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: { "Content-Type": "application/json" },
  });
}

describe("createHttpClient", () => {
  it("posts an order and treats an engine reject as a result", async () => {
    const fetchImpl = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      expect(String(input)).toBe("/api/v1/orders");
      expect(init?.method).toBe("POST");
      expect(JSON.parse(String(init?.body))).toMatchObject({ symbol: "BTC-USD", side: "BUY", quantity: 1 });
      return jsonResponse(422, {
        order: { id: 4, status: "REJECTED", rejectReason: "NO_LIQUIDITY" },
        trades: [],
        reports: [],
      });
    });
    const client = createHttpClient(fetchImpl, "");
    const result = await client.place({
      symbol: "BTC-USD",
      side: "BUY",
      type: "MARKET",
      timeInForce: "IOC",
      quantity: 1,
    });
    expect(result.order.status).toBe("REJECTED");
  });

  it("raises a coded error when the engine refuses the command", async () => {
    const fetchImpl = vi.fn(async () =>
      jsonResponse(409, { code: "DUPLICATE_CLIENT_ORDER_ID", message: "already in use" }),
    );
    const client = createHttpClient(fetchImpl, "http://exchange.test");
    await expect(client.cancel(3)).rejects.toMatchObject({
      name: "ApiError",
      status: 409,
      code: "DUPLICATE_CLIENT_ORDER_ID",
      message: "already in use",
    } satisfies Partial<ApiError>);
  });

  it("loads the book and the working orders for a symbol", async () => {
    const fetchImpl = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.includes("/books/")) {
        expect(url).toBe("http://exchange.test/api/v1/books/BTC-USD?depth=12");
        return jsonResponse(200, { symbol: "BTC-USD", sequence: 2, bids: [], asks: [] });
      }
      expect(url.startsWith("http://exchange.test/api/v1/orders?symbol=BTC-USD&working=true")).toBe(true);
      return jsonResponse(200, { symbol: "BTC-USD", orders: [{ id: 1 }] });
    });
    const client = createHttpClient(fetchImpl, "http://exchange.test");
    await expect(client.book("BTC-USD", 12)).resolves.toMatchObject({ sequence: 2 });
    await expect(client.orders("BTC-USD", true)).resolves.toEqual([{ id: 1 }]);
    await expect(client.orders("BTC-USD", true, "TAKER")).resolves.toEqual([{ id: 1 }]);
    expect(String(fetchImpl.mock.calls.at(-1)?.[0])).toBe(
      "http://exchange.test/api/v1/orders?symbol=BTC-USD&working=true&account=TAKER",
    );
  });

  it("loads accounts and positions", async () => {
    const fetchImpl = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.endsWith("/accounts")) {
        return jsonResponse(200, [{ id: "DESK", name: "Desk" }]);
      }
      expect(url).toBe("http://exchange.test/api/v1/positions?account=TAKER");
      return jsonResponse(200, { account: "TAKER", positions: [] });
    });
    const client = createHttpClient(fetchImpl, "http://exchange.test");
    await expect(client.accounts()).resolves.toEqual([{ id: "DESK", name: "Desk" }]);
    await expect(client.positions("TAKER")).resolves.toEqual([]);
  });

  it("reads the input ring cursors", async () => {
    const fetchImpl = vi.fn(async (input: RequestInfo | URL) => {
      expect(String(input)).toBe("http://exchange.test/api/v1/ingress");
      return jsonResponse(200, {
        capacity: 1024,
        claimCursor: 3,
        publishedCursor: 3,
        consumerSequence: 3,
        behind: 0,
        free: 1024,
        entered: 2,
        lastKind: "ENTER",
        occupancy: "#...",
      });
    });
    const client = createHttpClient(fetchImpl, "http://exchange.test");
    await expect(client.ingress()).resolves.toMatchObject({
      capacity: 1024,
      claimCursor: 3,
      entered: 2,
      lastKind: "ENTER",
      occupancy: "#...",
    });
  });

  it("reads the journal tail and asks for a replay", async () => {
    const fetchImpl = vi.fn(async (input: RequestInfo | URL) => {
      const url = String(input);
      if (url.endsWith("/journal/replay")) {
        return jsonResponse(200, {
          appended: 1,
          retained: 1,
          dropped: 0,
          pending: 0,
          chainValid: true,
          complete: true,
          compared: 1,
          matched: 1,
          mismatches: [],
        });
      }
      expect(url).toBe("http://exchange.test/api/v1/journal?limit=8");
      return jsonResponse(200, {
        capacity: 4096,
        appended: 1,
        retained: 1,
        dropped: 0,
        pending: 0,
        chain: "abc12345",
        entries: [{ index: 1, kind: "CANCEL", checksum: "abc12345" }],
      });
    });
    const client = createHttpClient(fetchImpl, "http://exchange.test");
    await expect(client.journal(8)).resolves.toMatchObject({
      appended: 1,
      chain: "abc12345",
      entries: [{ kind: "CANCEL" }],
    });
    await expect(client.replay()).resolves.toMatchObject({ matched: 1, chainValid: true });
  });

  it("reads the replica cursor", async () => {
    const fetchImpl = vi.fn(async (input: RequestInfo | URL) => {
      expect(String(input)).toBe("http://exchange.test/api/v1/replication?limit=8");
      return jsonResponse(200, {
        running: true,
        confirmedIndex: 2,
        confirmedChain: "abc12345",
        primaryAppended: 2,
        primaryChain: "abc12345",
        lag: 0,
        inStep: true,
        chainsEqual: true,
        entries: [{ index: 2, checksum: "abc12345", line: "CANCEL 4" }],
      });
    });
    const client = createHttpClient(fetchImpl, "http://exchange.test");
    await expect(client.replication()).resolves.toMatchObject({
      confirmedIndex: 2,
      confirmedChain: "abc12345",
      inStep: true,
      entries: [{ line: "CANCEL 4" }],
    });
  });

  it("reads the decoded command", async () => {
    const fetchImpl = vi.fn(async (input: RequestInfo | URL) => {
      expect(String(input)).toBe("http://exchange.test/api/v1/unmarshal");
      return jsonResponse(200, {
        decoded: 2,
        rejected: 1,
        malformed: 0,
        lastReject: "PRICE",
        lastRejectDetail: "price 1 does not match the command 2",
        lastRejectIndex: 3,
        command: {
          index: 2,
          kind: "ENTER",
          symbol: "BTC-USD",
          side: "BUY",
          price: "100.00",
          line: "ENTER 7:BTC-USD BUY LIMIT GTC 10000 1 4:desk 4:DESK",
        },
      });
    });
    const client = createHttpClient(fetchImpl, "http://exchange.test");
    await expect(client.unmarshal()).resolves.toMatchObject({
      decoded: 2,
      rejected: 1,
      lastReject: "PRICE",
      command: { index: 2, side: "BUY", price: "100.00" },
    });
  });

  it("takes a snapshot and checks that it still rebuilds the book", async () => {
    const fetchImpl = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      if (init?.method === "POST") {
        expect(url).toBe("http://exchange.test/api/v1/snapshots");
        return jsonResponse(201, { id: 4, journalIndex: 6, chain: "abc12345", orderCount: 2, orders: [] });
      }
      if (url.endsWith("/check")) {
        expect(url).toBe("http://exchange.test/api/v1/snapshots/4/check");
        return jsonResponse(200, {
          id: 4,
          journalIndex: 6,
          agrees: true,
          prefixChecked: true,
          suffixApplied: 0,
          mismatches: [],
        });
      }
      if (url.endsWith("/snapshots/4")) {
        return jsonResponse(200, { id: 4, journalIndex: 6, orders: [{ id: 1, status: "NEW" }] });
      }
      expect(url).toBe("http://exchange.test/api/v1/snapshots");
      return jsonResponse(200, { capacity: 8, taken: 1, retained: 1, dropped: 0, entries: [{ id: 4 }] });
    });
    const client = createHttpClient(fetchImpl, "http://exchange.test");
    await expect(client.snapshots()).resolves.toMatchObject({ taken: 1, entries: [{ id: 4 }] });
    await expect(client.takeSnapshot()).resolves.toMatchObject({ id: 4, journalIndex: 6 });
    await expect(client.snapshot(4)).resolves.toMatchObject({ orders: [{ status: "NEW" }] });
    await expect(client.checkSnapshot(4)).resolves.toMatchObject({ agrees: true, suffixApplied: 0 });
  });

  it("reads the durable cursor without posting", async () => {
    const fetchImpl = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      expect(String(input)).toBe("http://exchange.test/api/v1/durability");
      expect(init?.method).toBeUndefined();
      return jsonResponse(200, {
        enabled: true,
        directory: "data/exchange",
        appended: 4,
        firstIndex: 1,
        dropped: 0,
        bytes: 900,
        chain: "abc12345",
        snapshots: 1,
        tornSnapshots: 0,
        newestSnapshotId: 2,
        newestSnapshotIndex: 3,
        recoverySnapshotId: 2,
        recoveryIndex: 3,
        suffixApplied: 1,
        suffixMatched: 1,
        genesis: false,
        tornBytes: 0,
        fault: null,
        entries: [{ index: 4, chain: "abc12345", line: "CANCEL 4", applied: true, orderId: 4 }],
      });
    });
    const client = createHttpClient(fetchImpl, "http://exchange.test");
    await expect(client.durability()).resolves.toMatchObject({
      enabled: true,
      appended: 4,
      recoverySnapshotId: 2,
      entries: [{ line: "CANCEL 4" }],
    });
  });

  it("reads the latency report and starts a private probe", async () => {
    const fetchImpl = vi.fn(async (input: RequestInfo | URL, init?: RequestInit) => {
      const url = String(input);
      expect(url).toBe("http://exchange.test/api/v1/latency");
      if (init?.method === "POST") {
        expect(JSON.parse(String(init.body))).toEqual({ iterations: 200, warmup: 20, symbol: "BTC-USD" });
        return jsonResponse(202, { ran: false, running: true, ok: false, symbol: "", paths: [] });
      }
      return jsonResponse(200, {
        ran: true,
        running: false,
        ok: true,
        symbol: "BTC-USD",
        warmup: 20,
        iterations: 200,
        measuredAtMillis: 9,
        totalElapsedNanos: 1000,
        fault: null,
        paths: [{ kind: "TAKE", p99Nanos: 12500, throughput: 50000, samples: 200, ok: true }],
      });
    });
    const client = createHttpClient(fetchImpl, "http://exchange.test");
    await expect(client.latency()).resolves.toMatchObject({
      ran: true,
      symbol: "BTC-USD",
      paths: [{ kind: "TAKE", throughput: 50000 }],
    });
    await expect(client.measureLatency({ iterations: 200, warmup: 20, symbol: "BTC-USD" })).resolves.toMatchObject({
      running: true,
    });
  });

  it("reads the output ring cursors", async () => {
    const fetchImpl = vi.fn(async (input: RequestInfo | URL) => {
      expect(String(input)).toBe("http://exchange.test/api/v1/output");
      return jsonResponse(200, {
        capacity: 1024,
        claimCursor: 4,
        publishedCursor: 4,
        consumerSequence: 3,
        behind: 1,
        free: 1023,
        markets: 3,
        snapshots: 1,
        messages: 8,
        lastKind: "MARKET",
        lastSymbol: "BTC-USD",
        lastEngineSequence: 6,
        lastTrades: 1,
        lastReports: 2,
        running: true,
        occupancy: "#...",
      });
    });
    const client = createHttpClient(fetchImpl, "http://exchange.test");
    await expect(client.output()).resolves.toMatchObject({
      capacity: 1024,
      markets: 3,
      messages: 8,
      lastKind: "MARKET",
      lastSymbol: "BTC-USD",
      occupancy: "#...",
    });
  });
});
