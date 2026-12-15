import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { beforeEach, describe, expect, it, vi } from "vitest";
import type { ExchangeApi } from "./api/client";
import type { Depth, Instrument, Order, Trade } from "./types";
import { App } from "./App";

const bitcoin: Instrument = {
  symbol: "BTC-USD",
  description: "Bitcoin / US Dollar",
  priceScale: 2,
  tickSize: 1,
  lotSize: 1,
};

const ether: Instrument = {
  symbol: "ETH-USD",
  description: "Ether / US Dollar",
  priceScale: 2,
  tickSize: 1,
  lotSize: 1,
};

const depth: Depth = {
  symbol: "BTC-USD",
  sequence: 3,
  bids: [{ price: "99.00", quantity: 2, orderCount: 1 }],
  asks: [{ price: "101.00", quantity: 4, orderCount: 1 }],
};

const trade: Trade = {
  tradeId: 9,
  symbol: "BTC-USD",
  price: "100.00",
  quantity: 1,
  aggressorOrderId: 2,
  restingOrderId: 1,
  aggressorSide: "BUY",
  sequence: 6,
};

const working: Order = {
  id: 7,
  clientOrderId: "desk",
  symbol: "BTC-USD",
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

function client(overrides: Partial<ExchangeApi> = {}): ExchangeApi {
  return {
    health: vi.fn(async () => ({ status: "ok" })),
    instruments: vi.fn(async () => [bitcoin, ether]),
    book: vi.fn(async () => depth),
    trades: vi.fn(async () => [trade]),
    accounts: vi.fn(async () => [
      { id: "DESK", name: "Desk" },
      { id: "TAKER", name: "Taker" },
    ]),
    positions: vi.fn(async () => []),
    orders: vi.fn(async () => [working]),
    place: vi.fn(async (order) => ({
      order: {
        ...working,
        id: 8,
        side: order.side,
        type: order.type,
        price: order.price ?? null,
        quantity: order.quantity,
        executedQuantity: order.quantity,
        leavesQuantity: 0,
        status: "FILLED" as const,
      },
      trades: [{ ...trade, quantity: order.quantity, price: "101.00", aggressorSide: order.side }],
      reports: [],
    })),
    cancel: vi.fn(async () => ({ ...working, status: "CANCELLED" as const, leavesQuantity: 2 })),
    ingress: vi.fn(async () => ({
      capacity: 8,
      claimCursor: 2,
      publishedCursor: 2,
      consumerSequence: 2,
      behind: 0,
      free: 8,
      published: 2,
      processed: 2,
      entered: 1,
      cancelled: 0,
      applied: 1,
      failed: 0,
      skipped: 0,
      backpressure: 0,
      lastKind: "ENTER",
      lastOrderId: 4,
      lastSymbol: "BTC-USD",
      lastStatus: "NEW",
      lastEngineSequence: 3,
      running: true,
      waitStrategy: "blocking",
      occupancy: "........",
    })),
    output: vi.fn(async () => ({
      capacity: 8,
      claimCursor: 4,
      publishedCursor: 4,
      consumerSequence: 4,
      behind: 0,
      free: 8,
      published: 4,
      processed: 4,
      markets: 3,
      snapshots: 1,
      unsubscribes: 0,
      messages: 6,
      faults: 0,
      backpressure: 0,
      lastKind: "MARKET",
      lastSymbol: "BTC-USD",
      lastEngineSequence: 4,
      lastTrades: 1,
      lastReports: 2,
      running: true,
      waitStrategy: "blocking",
      occupancy: "..#.....",
    })),
    journal: vi.fn(async () => ({
      capacity: 4096,
      appended: 1,
      retained: 1,
      dropped: 0,
      pending: 0,
      chain: "abc12345",
      entries: [
        {
          index: 1,
          ringSequence: 0,
          kind: "ENTER" as const,
          symbol: "BTC-USD",
          side: "BUY" as const,
          type: "LIMIT" as const,
          timeInForce: "GTC" as const,
          price: "99.00",
          quantity: 2,
          clientOrderId: "desk",
          accountId: "DESK",
          cancelOrderId: null,
          sealed: true,
          applied: true,
          orderId: 7,
          status: "NEW",
          engineSequence: 2,
          tradeIds: [],
          rejectReason: null,
          fault: null,
          faultMessage: null,
          line: "ENTER 7:BTC-USD BUY LIMIT GTC 9900 2 4:desk 4:DESK",
          checksum: "abc12345",
        },
      ],
    })),
    replay: vi.fn(async () => ({
      appended: 1,
      retained: 1,
      dropped: 0,
      pending: 0,
      chainValid: true,
      complete: true,
      compared: 1,
      matched: 1,
      mismatches: [],
    })),
    snapshots: vi.fn(async () => ({
      capacity: 8,
      taken: 0,
      retained: 0,
      dropped: 0,
      entries: [],
    })),
    takeSnapshot: vi.fn(),
    snapshot: vi.fn(),
    checkSnapshot: vi.fn(),
    replication: vi.fn(async () => ({
      running: true,
      confirmedIndex: 1,
      confirmedChain: "abc12345",
      primaryAppended: 1,
      primaryChain: "abc12345",
      pending: 0,
      lag: 0,
      inStep: true,
      chainsEqual: true,
      prefixMatches: true,
      chainValid: true,
      rejected: 0,
      abandoned: 0,
      dropped: 0,
      retained: 1,
      lastReject: null,
      lastRejectDetail: null,
      lastRejectIndex: 0,
      bytes: 48,
      capacity: 4096,
      entries: [
        {
          index: 1,
          ringSequence: 0,
          checksum: "abc12345",
          line: "ENTER 7:BTC-USD BUY LIMIT GTC 9900 2 4:desk 4:DESK",
          bytes: 48,
        },
      ],
    })),
    unmarshal: vi.fn(async () => ({
      decoded: 1,
      rejected: 0,
      malformed: 0,
      lastReject: null,
      lastRejectDetail: null,
      lastRejectIndex: 0,
      command: {
        index: 1,
        kind: "ENTER" as const,
        symbol: "BTC-USD",
        side: "BUY" as const,
        type: "LIMIT" as const,
        timeInForce: "GTC" as const,
        price: "99.00",
        priceTicks: 9900,
        quantity: 2,
        clientOrderId: "desk",
        accountId: "DESK",
        cancelOrderId: null,
        line: "ENTER 7:BTC-USD BUY LIMIT GTC 9900 2 4:desk 4:DESK",
      },
    })),
    latency: vi.fn(async () => ({
      ran: false,
      running: false,
      ok: false,
      symbol: "",
      warmup: 0,
      iterations: 0,
      measuredAtMillis: 0,
      totalElapsedNanos: 0,
      fault: null,
      paths: [],
    })),
    measureLatency: vi.fn(),
    durability: vi.fn(async () => ({
      enabled: true,
      directory: "data/exchange",
      appended: 1,
      firstIndex: 1,
      dropped: 0,
      bytes: 180,
      chain: "abc12345",
      snapshots: 0,
      tornSnapshots: 0,
      newestSnapshotId: 0,
      newestSnapshotIndex: 0,
      recoverySnapshotId: 0,
      recoveryIndex: 0,
      suffixApplied: 1,
      suffixMatched: 1,
      genesis: true,
      tornBytes: 0,
      fault: null,
      entries: [
        {
          index: 1,
          chain: "abc12345",
          line: "ENTER 7:BTC-USD BUY LIMIT GTC 9900 2 4:desk 4:DESK",
          applied: true,
          orderId: 7,
        },
      ],
    })),
    ...overrides,
  };
}

describe("App", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it("names the exchange and shows the live book", async () => {
    render(<App client={client()} pollMs={0} />);
    expect(await screen.findByRole("button", { name: /Lift 101.00/ })).toBeInTheDocument();
    expect(screen.getByRole("heading", { name: "LMAX Exchange" })).toBeInTheDocument();
    expect(screen.getByText(/#9/)).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("Engine live");
    expect(screen.getByRole("cell", { name: "7" })).toBeInTheDocument();
    expect(await screen.findByRole("region", { name: "Input ring" })).toHaveTextContent(
      "ENTER BTC-USD #4 NEW · seq 3",
    );
    expect(screen.getByText(/claim 2 · published 2 · consumer 2/)).toBeInTheDocument();
    expect(await screen.findByRole("region", { name: "Output ring" })).toHaveTextContent(
      "MARKET BTC-USD · seq 4 · 1 trade · 2 reports",
    );
    expect(screen.getByRole("region", { name: "Output ring" })).toHaveTextContent("Messages 6");
    expect(await screen.findByRole("region", { name: "Journal" })).toHaveTextContent(
      "ENTER BUY 2 @ 99.00 BTC-USD DESK (desk)",
    );
    expect(await screen.findByText("No snapshot yet.")).toBeInTheDocument();
    expect(await screen.findByRole("region", { name: "Replica" })).toHaveTextContent(
      "Replica 1 of 1 · chain abc12345 · in step",
    );
    expect(screen.getByRole("region", { name: "Replica" })).toHaveTextContent("Confirmed lines match the journal.");
    expect(screen.getByRole("region", { name: "Replica" })).toHaveTextContent(
      "Decoded #1 BUY 2 BTC-USD @ 99.00 LIMIT GTC · DESK · desk · matches this line",
    );
    expect(screen.getByRole("region", { name: "Latency" })).toHaveTextContent("No report yet.");
  });

  it("keeps the book when the ring cannot be read", async () => {
    const api = client({
      ingress: vi.fn(async () => {
        throw new Error("ring offline");
      }),
    });
    render(<App client={api} pollMs={0} />);
    expect(await screen.findByRole("button", { name: /Lift 101.00/ })).toBeInTheDocument();
    expect(await screen.findByText("ring offline")).toBeInTheDocument();
  });

  it("keeps the book when the output ring cannot be read", async () => {
    const api = client({
      output: vi.fn(async () => {
        throw new Error("output offline");
      }),
    });
    render(<App client={api} pollMs={0} />);
    expect(await screen.findByRole("button", { name: /Lift 101.00/ })).toBeInTheDocument();
    expect(await screen.findByRole("region", { name: "Output ring" })).toHaveTextContent("output offline");
    expect(screen.getByRole("region", { name: "Input ring" })).toHaveTextContent("ENTER BTC-USD #4 NEW · seq 3");
  });

  it("sends the ticket and cancels a working order", async () => {
    const user = userEvent.setup();
    const api = client();
    render(<App client={api} pollMs={0} />);
    await screen.findByRole("button", { name: "Buy BTC-USD" });

    await user.type(screen.getByLabelText("Price"), "101.00");
    await user.click(screen.getByRole("button", { name: "Buy BTC-USD" }));
    await waitFor(() => expect(api.place).toHaveBeenCalled());
    const placed = vi.mocked(api.place).mock.calls[0][0];
    expect(placed).toMatchObject({ symbol: "BTC-USD", side: "BUY", type: "LIMIT", price: "101.00", quantity: 1 });
    expect(placed.clientOrderId).toMatch(/^ui-/);
    expect(await screen.findByText("Bought 1 @ 101.00")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Cancel" }));
    await waitFor(() => expect(api.cancel).toHaveBeenCalledWith(7));

    await user.click(screen.getByRole("button", { name: "Replay journal" }));
    await waitFor(() => expect(api.replay).toHaveBeenCalled());
    expect(await screen.findByText("1 of 1 record agrees.")).toBeInTheDocument();
  });

  it("loads another symbol and seeds a ladder", async () => {
    const user = userEvent.setup();
    const api = client();
    render(<App client={api} pollMs={0} />);
    await screen.findByRole("button", { name: /ETH-USD/ });
    await user.click(screen.getByRole("button", { name: /ETH-USD/ }));
    await waitFor(() => expect(api.book).toHaveBeenCalledWith("ETH-USD", 12));

    await user.click(screen.getByRole("button", { name: "Sample liquidity" }));
    await waitFor(() => expect(vi.mocked(api.place).mock.calls.length).toBe(10));
    expect(vi.mocked(api.place).mock.calls[0][0].symbol).toBe("ETH-USD");
  });
});
