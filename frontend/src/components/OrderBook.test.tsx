import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { Depth } from "../types";
import { OrderBook } from "./OrderBook";

const depth: Depth = {
  symbol: "BTC-USD",
  sequence: 4,
  bids: [{ price: "100.00", quantity: 2, orderCount: 1 }],
  asks: [
    { price: "101.00", quantity: 1, orderCount: 1 },
    { price: "102.00", quantity: 3, orderCount: 2 },
  ],
};

describe("OrderBook", () => {
  it("shows the best ask against the spread and lifts it as a buy", async () => {
    const user = userEvent.setup();
    const onSelectPrice = vi.fn();
    render(<OrderBook depth={depth} priceScale={2} onSelectPrice={onSelectPrice} />);

    const text = document.body.textContent ?? "";
    expect(text.indexOf("102.00")).toBeLessThan(text.indexOf("101.00"));
    expect(text.indexOf("101.00")).toBeLessThan(text.indexOf("100.00"));
    expect(screen.getByText("1.00")).toBeInTheDocument();
    expect(screen.getByText("seq 4", { exact: false })).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: /Lift 101.00/ }));
    expect(onSelectPrice).toHaveBeenCalledWith("BUY", "101.00");
    await user.click(screen.getByRole("button", { name: /Hit 100.00/ }));
    expect(onSelectPrice).toHaveBeenCalledWith("SELL", "100.00");
  });

  it("shows an empty book without a spread", () => {
    render(
      <OrderBook
        depth={{ symbol: "ETH-USD", sequence: 0, bids: [], asks: [] }}
        priceScale={2}
        onSelectPrice={vi.fn()}
      />,
    );
    expect(screen.getByText(/Book is empty/)).toBeInTheDocument();
    expect(screen.getByText("—")).toBeInTheDocument();
  });
});
