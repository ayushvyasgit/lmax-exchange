import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { BookSnapshot, SnapshotCatalog, SnapshotCheck } from "../types";
import { SnapshotStrip } from "./SnapshotStrip";

const catalog: SnapshotCatalog = {
  capacity: 8,
  taken: 2,
  retained: 2,
  dropped: 0,
  entries: [
    {
      id: 2,
      journalIndex: 6,
      chain: "abc12345",
      nextOrderId: 5,
      nextTradeId: 2,
      nextSequence: 9,
      orderCount: 4,
      working: 1,
      positionCount: 1,
      tradeCount: 1,
    },
    {
      id: 1,
      journalIndex: 2,
      chain: "0000aaaa",
      nextOrderId: 3,
      nextTradeId: 2,
      nextSequence: 4,
      orderCount: 2,
      working: 0,
      positionCount: 2,
      tradeCount: 1,
    },
  ],
};

const detail: BookSnapshot = {
  ...catalog.entries[0],
  orders: [
    {
      id: 4,
      clientOrderId: "desk",
      symbol: "BTC-USD",
      accountId: "DESK",
      side: "BUY",
      type: "LIMIT",
      timeInForce: "GTC",
      price: "99.00",
      quantity: 2,
      executedQuantity: 0,
      leavesQuantity: 2,
      status: "NEW",
      rejectReason: null,
      sequence: 6,
    },
  ],
  positions: [
    {
      accountId: "DESK",
      symbol: "BTC-USD",
      netQuantity: 2,
      exposure: "LONG",
      averagePrice: "99.00",
      openCost: "198.00",
      realizedPnl: "0.00",
      unrealizedPnl: "0.00",
      markPrice: "99.00",
      buyQuantity: 2,
      sellQuantity: 0,
      tradeCount: 1,
      sequence: 6,
    },
  ],
  books: [{ symbol: "BTC-USD", sequence: 6, resting: [4], trades: [] }],
};

const agreed: SnapshotCheck = {
  id: 2,
  journalIndex: 6,
  chain: "abc12345",
  liveAppended: 7,
  liveDropped: 0,
  anchored: true,
  recoverable: true,
  prefixChecked: true,
  suffixApplied: 1,
  suffixMatched: 1,
  imageAgrees: true,
  agrees: true,
  mismatches: [],
};

describe("SnapshotStrip", () => {
  it("lists the ring, the resting order, and an agreeing check", async () => {
    const user = userEvent.setup();
    const onSelect = vi.fn();
    const onTake = vi.fn();
    const onCheck = vi.fn();
    render(
      <SnapshotStrip
        catalog={catalog}
        error={null}
        selectedId={2}
        detail={detail}
        detailError={null}
        symbol="BTC-USD"
        appended={7}
        taking={false}
        checking={false}
        check={agreed}
        checkError={null}
        onSelect={onSelect}
        onTake={onTake}
        onCheck={onCheck}
      />,
    );

    expect(screen.getByRole("region", { name: "Snapshots" })).toHaveTextContent(
      "2 snapshots · journal 6 · chain abc12345",
    );
    expect(screen.getByRole("cell", { name: "abc12345" })).toBeInTheDocument();
    expect(screen.getByText("BUY 2 @ 99.00 DESK")).toBeInTheDocument();
    expect(screen.getByText("DESK LONG 2")).toBeInTheDocument();
    expect(screen.getByText("The snapshot matches the log. 1 later line matches.")).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Take snapshot" }));
    expect(onTake).toHaveBeenCalledOnce();
    await user.click(screen.getByRole("button", { name: "Check recovery" }));
    expect(onCheck).toHaveBeenCalledOnce();
    await user.click(screen.getByRole("cell", { name: "0000aaaa" }));
    expect(onSelect).toHaveBeenCalledWith(1);
  });

  it("shows an empty ring and a gap", () => {
    render(
      <SnapshotStrip
        catalog={{ capacity: 8, taken: 0, retained: 0, dropped: 0, entries: [] }}
        error={null}
        selectedId={null}
        detail={null}
        detailError={null}
        symbol="BTC-USD"
        appended={4}
        taking={false}
        checking={false}
        check={{
          ...agreed,
          id: 1,
          journalIndex: 1,
          anchored: false,
          recoverable: false,
          imageAgrees: false,
          agrees: false,
          liveAppended: 4,
          mismatches: [{ scope: "ANCHOR", index: 1, field: "GAP", expected: "2", actual: "3" }],
        }}
        checkError={null}
        onSelect={vi.fn()}
        onTake={vi.fn()}
        onCheck={vi.fn()}
      />,
    );
    expect(screen.getByText("No snapshot yet.")).toBeInTheDocument();
    expect(screen.getByText("The ring is empty.")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Check recovery" })).toBeDisabled();
    expect(screen.queryByText(/behind the retained window/)).not.toBeInTheDocument();
  });

  it("names a gap for the selected snapshot", () => {
    render(
      <SnapshotStrip
        catalog={catalog}
        error={null}
        selectedId={1}
        detail={null}
        detailError={null}
        symbol="BTC-USD"
        appended={4}
        taking={false}
        checking={false}
        check={{
          ...agreed,
          id: 1,
          journalIndex: 1,
          liveAppended: 4,
          anchored: false,
          recoverable: false,
          prefixChecked: false,
          imageAgrees: false,
          agrees: false,
          mismatches: [{ scope: "ANCHOR", index: 1, field: "GAP", expected: "2", actual: "3" }],
        }}
        checkError={null}
        onSelect={vi.fn()}
        onTake={vi.fn()}
        onCheck={vi.fn()}
      />,
    );
    expect(screen.getByText("Journal 1 is behind the retained window.")).toBeInTheDocument();
    expect(screen.getByText("Select a snapshot to see the book.")).toBeInTheDocument();
  });
});
