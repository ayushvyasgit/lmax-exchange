import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { Order } from "../types";
import { WorkingOrders } from "./WorkingOrders";

function order(overrides: Partial<Order> = {}): Order {
  return {
    id: 7,
    clientOrderId: "ui-1",
    symbol: "BTC-USD",
    accountId: "TAKER",
    side: "BUY",
    type: "LIMIT",
    timeInForce: "GTC",
    price: "100.00",
    quantity: 6,
    executedQuantity: 0,
    leavesQuantity: 4,
    status: "NEW",
    rejectReason: null,
    sequence: 3,
    prevention: "DECREMENT",
    preventedQuantity: 2,
    ...overrides,
  };
}

describe("WorkingOrders", () => {
  it("shows the prevention mode and the quantity already removed", async () => {
    const user = userEvent.setup();
    const onCancel = vi.fn();
    render(<WorkingOrders orders={[order()]} account="TAKER" busyId={null} onCancel={onCancel} />);
    expect(screen.getByRole("region", { name: "Working orders" })).toHaveTextContent("Decrement");
    expect(screen.getByRole("cell", { name: "2" })).toBeInTheDocument();
    expect(screen.getByRole("cell", { name: "4" })).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Cancel" }));
    expect(onCancel).toHaveBeenCalledWith(7);
  });

  it("treats a missing mode as allow", () => {
    render(
      <WorkingOrders
        orders={[order({ prevention: undefined, preventedQuantity: undefined, leavesQuantity: 6 })]}
        account="TAKER"
        busyId={null}
        onCancel={() => {}}
      />,
    );
    const region = screen.getByRole("region", { name: "Working orders" });
    expect(region).toHaveTextContent("Allow");
    expect(region).toHaveTextContent("0");
  });
});
