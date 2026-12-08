import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import type { IngressStatus } from "../types";
import { IngressStrip } from "./IngressStrip";

const status: IngressStatus = {
  capacity: 8,
  claimCursor: 5,
  publishedCursor: 4,
  consumerSequence: 3,
  behind: 2,
  free: 6,
  published: 6,
  processed: 5,
  entered: 3,
  cancelled: 1,
  applied: 1,
  failed: 0,
  skipped: 0,
  backpressure: 2,
  lastKind: "CANCEL",
  lastOrderId: 9,
  lastSymbol: "ETH-USD",
  lastStatus: "CANCELLED",
  lastEngineSequence: 12,
  running: true,
  waitStrategy: "blocking",
  occupancy: "..#+#...",
};

describe("IngressStrip", () => {
  it("shows the cursors, the counters, and the last command", () => {
    render(<IngressStrip status={status} error={null} />);
    const region = screen.getByRole("region", { name: "Input ring" });
    expect(region).toHaveTextContent("blocking · processor running · 8 slots");
    expect(region).toHaveTextContent("claim 5 · published 4 · consumer 3 · 6 free · 2 behind");
    expect(region).toHaveTextContent("Enters 3");
    expect(region).toHaveTextContent("Cancels 1");
    expect(region).toHaveTextContent("Parks 2");
    expect(region).toHaveTextContent("CANCEL ETH-USD #9 CANCELLED · seq 12");
    expect(region.querySelectorAll(".ring-meter span.published").length).toBeGreaterThan(0);
    expect(region.querySelectorAll(".ring-meter span.claimed").length).toBeGreaterThan(0);
  });

  it("keeps the region when the cursors cannot be read", () => {
    render(<IngressStrip status={null} error="ring offline" />);
    expect(screen.getByRole("region", { name: "Input ring" })).toHaveTextContent("ring offline");
    expect(screen.queryByText(/Enters/)).not.toBeInTheDocument();
  });

  it("names a stopped processor", () => {
    render(<IngressStrip status={{ ...status, running: false }} error={null} />);
    expect(screen.getByRole("region", { name: "Input ring" })).toHaveTextContent("processor stopped");
  });
});
