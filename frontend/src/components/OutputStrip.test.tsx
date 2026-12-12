import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import type { OutputStatus } from "../types";
import { OutputStrip } from "./OutputStrip";

const status: OutputStatus = {
  capacity: 8,
  claimCursor: 6,
  publishedCursor: 5,
  consumerSequence: 4,
  behind: 2,
  free: 6,
  published: 6,
  processed: 5,
  markets: 4,
  snapshots: 1,
  unsubscribes: 1,
  messages: 9,
  faults: 0,
  backpressure: 3,
  lastKind: "MARKET",
  lastSymbol: "BTC-USD",
  lastEngineSequence: 11,
  lastTrades: 1,
  lastReports: 2,
  running: true,
  waitStrategy: "blocking",
  occupancy: "..#+#...",
};

describe("OutputStrip", () => {
  it("shows the marshaller, the cursors, and the last publication", () => {
    render(<OutputStrip status={status} error={null} />);
    const region = screen.getByRole("region", { name: "Output ring" });
    expect(region).toHaveTextContent("blocking · marshaller running · 8 slots");
    expect(region).toHaveTextContent("claim 6 · published 5 · consumer 4 · 6 free · 2 behind");
    expect(region).toHaveTextContent("Markets 4");
    expect(region).toHaveTextContent("Snapshots 1");
    expect(region).toHaveTextContent("Messages 9");
    expect(region).toHaveTextContent("Parks 3");
    expect(region).toHaveTextContent("MARKET BTC-USD · seq 11 · 1 trade · 2 reports");
    expect(region.querySelectorAll(".ring-meter span.published").length).toBeGreaterThan(0);
    expect(region.querySelectorAll(".ring-meter span.claimed").length).toBeGreaterThan(0);
  });

  it("keeps the region when the cursors cannot be read", () => {
    render(<OutputStrip status={null} error="output offline" />);
    expect(screen.getByRole("region", { name: "Output ring" })).toHaveTextContent("output offline");
    expect(screen.queryByText(/Markets/)).not.toBeInTheDocument();
  });

  it("names a stopped marshaller and keeps a later read error beside the meter", () => {
    render(<OutputStrip status={{ ...status, running: false, lastKind: "SNAPSHOT", lastSymbol: "ETH-USD" }} error="stale" />);
    const region = screen.getByRole("region", { name: "Output ring" });
    expect(region).toHaveTextContent("marshaller stopped");
    expect(region).toHaveTextContent("SNAPSHOT ETH-USD");
    expect(region).toHaveTextContent("stale");
  });
});
