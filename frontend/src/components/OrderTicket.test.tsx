import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { Instrument } from "../types";
import { OrderTicket, type TicketValue } from "./OrderTicket";

const bitcoin: Instrument = {
  symbol: "BTC-USD",
  description: "Bitcoin / US Dollar",
  priceScale: 2,
  tickSize: 1,
  lotSize: 1,
};

const gold: Instrument = { ...bitcoin, symbol: "XAU-USD", description: "Gold / US Dollar", tickSize: 10 };

const ticket: TicketValue = {
  side: "BUY",
  type: "LIMIT",
  timeInForce: "GTC",
  prevention: "ALLOW",
  price: "",
  quantity: "1",
};

describe("OrderTicket", () => {
  it("refuses a limit with no price", async () => {
    const user = userEvent.setup();
    const onSubmit = vi.fn();
    render(
      <OrderTicket instrument={bitcoin} value={ticket} busy={false} onChange={() => {}} onSubmit={onSubmit} />,
    );
    await user.click(screen.getByRole("button", { name: "Buy BTC-USD" }));
    expect(onSubmit).not.toHaveBeenCalled();
    expect(screen.getByText("Limit orders need a price.")).toBeInTheDocument();
  });

  it("submits a limit buy with the ticket fields", async () => {
    const user = userEvent.setup();
    const onSubmit = vi.fn();
    render(
      <OrderTicket
        instrument={bitcoin}
        value={{ ...ticket, price: "100.50", quantity: "2" }}
        busy={false}
        onChange={() => {}}
        onSubmit={onSubmit}
      />,
    );
    await user.click(screen.getByRole("button", { name: "Buy BTC-USD" }));
    expect(onSubmit).toHaveBeenCalledWith({
      symbol: "BTC-USD",
      side: "BUY",
      type: "LIMIT",
      timeInForce: "GTC",
      prevention: "ALLOW",
      price: "100.50",
      quantity: 2,
    });
  });

  it("switches to a market order without sending a price", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const onSubmit = vi.fn();
    const { rerender } = render(
      <OrderTicket instrument={bitcoin} value={{ ...ticket, price: "100.00" }} busy={false} onChange={onChange} onSubmit={onSubmit} />,
    );
    await user.click(screen.getByRole("button", { name: "Market" }));
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({ type: "MARKET" }));
    rerender(
      <OrderTicket
        instrument={bitcoin}
        value={{ ...ticket, type: "MARKET", price: "100.00" }}
        busy={false}
        onChange={onChange}
        onSubmit={onSubmit}
      />,
    );
    expect(screen.getByLabelText("Price")).toBeDisabled();
    await user.click(screen.getByRole("button", { name: "Buy BTC-USD" }));
    expect(onSubmit).toHaveBeenCalledWith({
      symbol: "BTC-USD",
      side: "BUY",
      type: "MARKET",
      timeInForce: "GTC",
      prevention: "ALLOW",
      quantity: 1,
    });
  });

  it("sends the selected prevention mode", async () => {
    const user = userEvent.setup();
    const onChange = vi.fn();
    const onSubmit = vi.fn();
    const { rerender } = render(
      <OrderTicket
        instrument={bitcoin}
        value={{ ...ticket, price: "100.00" }}
        busy={false}
        onChange={onChange}
        onSubmit={onSubmit}
      />,
    );
    expect(screen.getByText("A fill against this account nets.")).toBeInTheDocument();
    await user.selectOptions(screen.getByLabelText("Self-trade prevention"), "DECREMENT");
    expect(onChange).toHaveBeenCalledWith(expect.objectContaining({ prevention: "DECREMENT" }));
    rerender(
      <OrderTicket
        instrument={bitcoin}
        value={{ ...ticket, price: "100.00", prevention: "DECREMENT" }}
        busy={false}
        onChange={onChange}
        onSubmit={onSubmit}
      />,
    );
    expect(screen.getByText("Remove the overlap from both orders. Nothing prints.")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Buy BTC-USD" }));
    expect(onSubmit).toHaveBeenCalledWith(expect.objectContaining({ prevention: "DECREMENT", price: "100.00" }));
  });

  it("explains an off-tick gold price", async () => {
    const user = userEvent.setup();
    render(
      <OrderTicket
        instrument={gold}
        value={{ ...ticket, price: "2650.05" }}
        busy={false}
        onChange={() => {}}
        onSubmit={vi.fn()}
      />,
    );
    await user.click(screen.getByRole("button", { name: "Buy XAU-USD" }));
    expect(screen.getByText(/0\.10 tick/)).toBeInTheDocument();
  });
});
