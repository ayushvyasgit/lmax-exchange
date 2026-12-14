import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import type { DurableStatus } from "../types";
import { DurableStrip } from "./DurableStrip";

const recovered: DurableStatus = {
  enabled: true,
  directory: "data/exchange",
  appended: 6,
  firstIndex: 3,
  dropped: 2,
  bytes: 1400,
  chain: "abc12345",
  snapshots: 2,
  tornSnapshots: 0,
  newestSnapshotId: 4,
  newestSnapshotIndex: 5,
  recoverySnapshotId: 4,
  recoveryIndex: 5,
  suffixApplied: 1,
  suffixMatched: 1,
  genesis: false,
  tornBytes: 0,
  fault: null,
  entries: [
    { index: 6, chain: "abc12345", line: "ENTER 7:BTC-USD BUY LIMIT GTC 9900 1 5:again 4:DESK", applied: true, orderId: 8 },
    { index: 5, chain: "00aa00aa", line: "CANCEL 4", applied: false, orderId: 0 },
  ],
};

describe("DurableStrip", () => {
  it("shows the file, the recovery, and the newest lines", () => {
    render(<DurableStrip status={recovered} error={null} />);
    expect(screen.getByRole("heading", { name: "Durable" })).toBeInTheDocument();
    expect(screen.getByText(/snapshot 4 · 1 later line/)).toBeInTheDocument();
    expect(screen.getByText(/Installed snapshot 4 at journal 5/)).toBeInTheDocument();
    expect(screen.getByText("6")).toBeInTheDocument();
    expect(screen.getByText("CANCEL 4")).toBeInTheDocument();
    expect(screen.getByText(/ENTER 7:BTC-USD/)).toBeInTheDocument();
  });

  it("says when a restart would forget the book", () => {
    render(
      <DurableStrip
        status={{ ...recovered, enabled: false, appended: 0, entries: [], directory: "" }}
        error={null}
      />,
    );
    expect(screen.getByText("The journal is the memory of this process.")).toBeInTheDocument();
    expect(screen.getByText(/forgets the book/)).toBeInTheDocument();
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
  });

  it("surfaces a read error and a closed file", () => {
    const { rerender } = render(<DurableStrip status={null} error="Durable log unavailable" />);
    expect(screen.getByText("Durable log unavailable")).toBeInTheDocument();
    rerender(<DurableStrip status={{ ...recovered, fault: "journal file is closed" }} error={null} />);
    expect(screen.getByText("journal file is closed")).toBeInTheDocument();
    expect(screen.getByText(/loads the lines that were sealed/)).toBeInTheDocument();
  });
});
