import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import type { ExecutionReport } from "../types";
import { Executions } from "./Executions";

function report(overrides: Partial<ExecutionReport> = {}): ExecutionReport {
  return {
    orderId: 4,
    side: "BUY",
    execType: "PREVENTED",
    orderStatus: "CANCELLED",
    lastQuantity: 3,
    lastPrice: null,
    cumulativeQuantity: 0,
    leavesQuantity: 0,
    tradeId: null,
    rejectReason: null,
    text: "self-trade prevented: aggressor cancelled",
    sequence: 8,
    ...overrides,
  };
}

describe("Executions", () => {
  it("prints the prevention text beside a prevented report", () => {
    render(<Executions reports={[report(), report({ orderId: 2, execType: "NEW", orderStatus: "NEW", lastQuantity: 0, text: null, sequence: 2 })]} />);
    const region = screen.getByRole("region", { name: "Execution reports" });
    expect(region).toHaveTextContent("PREVENTED");
    expect(region).toHaveTextContent("self-trade prevented: aggressor cancelled");
    expect(region).toHaveTextContent("NEW");
    expect(region).not.toHaveTextContent("null");
  });
});
