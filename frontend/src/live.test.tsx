import { act, render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { ExchangeApi } from "./api/client";
import { connectMarket, type MarketSocket } from "./api/stream";
import type { Instrument } from "./types";
import { App } from "./App";

const bitcoin: Instrument = {
  symbol: "BTC-USD",
  description: "Bitcoin / US Dollar",
  priceScale: 2,
  tickSize: 1,
  lotSize: 1,
};

class FakeSocket implements MarketSocket {
  static latest: FakeSocket | null = null;
  onopen: (() => void) | null = null;
  onmessage: ((event: { data: string }) => void) | null = null;
  onclose: (() => void) | null = null;
  onerror: (() => void) | null = null;
  sent: string[] = [];

  constructor(public url: string) {
    FakeSocket.latest = this;
    queueMicrotask(() => this.onopen?.());
  }

  send(data: string) {
    this.sent.push(data);
  }

  close() {
    this.onclose?.();
  }

  push(message: unknown) {
    this.onmessage?.({ data: JSON.stringify(message) });
  }
}

function api(): ExchangeApi {
  return {
    health: vi.fn(async () => ({ status: "ok" })),
    instruments: vi.fn(async () => [bitcoin]),
    accounts: vi.fn(async () => [
      { id: "DESK", name: "Desk" },
      { id: "TAKER", name: "Taker" },
    ]),
    book: vi.fn(async () => {
      throw new Error("the book should come from the socket");
    }),
    trades: vi.fn(async () => []),
    orders: vi.fn(async () => []),
    positions: vi.fn(async () => []),
    place: vi.fn(async (order) => ({
      order: {
        id: 8,
        clientOrderId: order.clientOrderId ?? null,
        symbol: order.symbol,
        accountId: order.accountId,
        side: order.side,
        type: order.type,
        timeInForce: order.timeInForce,
        price: order.price ?? null,
        quantity: order.quantity,
        executedQuantity: 0,
        leavesQuantity: order.quantity,
        status: "NEW" as const,
        rejectReason: null,
        sequence: 1,
      },
      trades: [],
      reports: [],
    })),
    cancel: vi.fn(),
    ingress: vi.fn(async () => ({
      capacity: 8,
      claimCursor: -1,
      publishedCursor: -1,
      consumerSequence: -1,
      behind: 0,
      free: 8,
      published: 0,
      processed: 0,
      entered: 0,
      cancelled: 0,
      applied: 0,
      failed: 0,
      skipped: 0,
      backpressure: 0,
      lastKind: "NONE",
      lastOrderId: 0,
      lastSymbol: "",
      lastStatus: "",
      lastEngineSequence: 0,
      running: true,
      waitStrategy: "blocking",
      occupancy: "........",
    })),
    output: vi.fn(async () => ({
      capacity: 8,
      claimCursor: -1,
      publishedCursor: -1,
      consumerSequence: -1,
      behind: 0,
      free: 8,
      published: 0,
      processed: 0,
      markets: 0,
      snapshots: 0,
      unsubscribes: 0,
      messages: 0,
      faults: 0,
      backpressure: 0,
      lastKind: "NONE",
      lastSymbol: "",
      lastEngineSequence: 0,
      lastTrades: 0,
      lastReports: 0,
      running: true,
      waitStrategy: "blocking",
      occupancy: "........",
    })),
    journal: vi.fn(async () => ({
      capacity: 4096,
      appended: 0,
      retained: 0,
      dropped: 0,
      pending: 0,
      chain: "00000000",
      entries: [],
    })),
    replay: vi.fn(),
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
      confirmedIndex: 0,
      confirmedChain: "00000000",
      primaryAppended: 0,
      primaryChain: "00000000",
      pending: 0,
      lag: 0,
      inStep: true,
      chainsEqual: true,
      prefixMatches: true,
      chainValid: true,
      rejected: 0,
      abandoned: 0,
      dropped: 0,
      retained: 0,
      lastReject: null,
      lastRejectDetail: null,
      lastRejectIndex: 0,
      bytes: 0,
      capacity: 4096,
      entries: [],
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
      enabled: false,
      directory: "",
      appended: 0,
      firstIndex: 0,
      dropped: 0,
      bytes: 0,
      chain: "00000000",
      snapshots: 0,
      tornSnapshots: 0,
      newestSnapshotId: 0,
      newestSnapshotIndex: 0,
      recoverySnapshotId: 0,
      recoveryIndex: 0,
      suffixApplied: 0,
      suffixMatched: 0,
      genesis: false,
      tornBytes: 0,
      fault: null,
      entries: [],
    })),
    unmarshal: vi.fn(async () => ({
      decoded: 0,
      rejected: 0,
      malformed: 0,
      lastReject: null,
      lastRejectDetail: null,
      lastRejectIndex: 0,
      command: null,
    })),
  };
}

describe("live market", () => {
  it("drives the book, tape, blotter, and positions from the socket", async () => {
    const user = userEvent.setup();
    const client = api();
    const market = (request: { symbol: string; account: string }, handlers: Parameters<typeof connectMarket>[2]) =>
      connectMarket("ws://exchange.test/ws/v1/market", { ...request, depth: 12, trades: 30 }, handlers, (url) => new FakeSocket(url));

    render(<App client={client} market={market} pollMs={0} />);
    await waitFor(() => expect(FakeSocket.latest?.sent.length).toBe(1));
    expect(JSON.parse(FakeSocket.latest?.sent[0] ?? "{}")).toMatchObject({
      op: "subscribe",
      symbol: "BTC-USD",
      account: "TAKER",
    });
    expect(client.book).not.toHaveBeenCalled();

    await act(async () => {
      FakeSocket.latest?.push({
      type: "snapshot",
      symbol: "BTC-USD",
      account: "TAKER",
      book: {
        symbol: "BTC-USD",
        sequence: 4,
        bids: [{ price: "98.00", quantity: 2, orderCount: 1 }],
        asks: [{ price: "100.00", quantity: 3, orderCount: 1 }],
      },
      trades: [
        {
          tradeId: 9,
          symbol: "BTC-USD",
          price: "100.00",
          quantity: 1,
          aggressorOrderId: 2,
          restingOrderId: 1,
          aggressorSide: "BUY",
          sequence: 6,
        },
      ],
      orders: [],
      positions: [
        {
          accountId: "TAKER",
          symbol: "BTC-USD",
          netQuantity: 1,
          exposure: "LONG",
          averagePrice: "100.00",
          openCost: "100.00",
          realizedPnl: "0.00",
          unrealizedPnl: "0.00",
          markPrice: "100.00",
          buyQuantity: 1,
          sellQuantity: 0,
          tradeCount: 1,
          sequence: 6,
        },
      ],
      reports: [],
    });
    });

    expect(await screen.findByRole("button", { name: /Lift 100.00/ })).toBeInTheDocument();
    expect(screen.getByRole("status")).toHaveTextContent("Feed live");
    expect(screen.getByText(/#9/)).toBeInTheDocument();
    expect(screen.getByRole("cell", { name: "LONG" })).toBeInTheDocument();
    expect(screen.getByRole("cell", { name: "-1.00" })).toBeInTheDocument();

    await act(async () => {
      FakeSocket.latest?.push({
      type: "execution",
      report: {
        orderId: 11,
        clientOrderId: "ui-1",
        symbol: "BTC-USD",
        accountId: "TAKER",
        execType: "NEW",
        orderStatus: "NEW",
        side: "BUY",
        type: "LIMIT",
        timeInForce: "GTC",
        price: "99.00",
        orderQuantity: 2,
        lastQuantity: 0,
        lastPrice: null,
        cumulativeQuantity: 0,
        leavesQuantity: 2,
        tradeId: null,
        rejectReason: null,
        text: null,
        sequence: 8,
      },
    });
    });
    expect(await screen.findByRole("cell", { name: "11" })).toBeInTheDocument();
    expect(screen.getByRole("region", { name: "Execution reports" })).toHaveTextContent("NEW");

    await user.selectOptions(screen.getByLabelText("Account"), "DESK");
    await waitFor(() => {
      const sent = JSON.parse(FakeSocket.latest?.sent.at(-1) ?? "{}") as { account?: string };
      expect(sent.account).toBe("DESK");
    });
    expect(client.book).not.toHaveBeenCalled();
  });
});
