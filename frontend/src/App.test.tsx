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
