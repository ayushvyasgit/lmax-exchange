import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { JournalEntry, JournalSnapshot, ReplayReport } from "../types";
import { JournalStrip } from "./JournalStrip";

const enter: JournalEntry = {
  index: 2,
  ringSequence: 1,
  kind: "ENTER",
  symbol: "BTC-USD",
  side: "BUY",
  type: "LIMIT",
  timeInForce: "GTC",
  price: "100.50",
  quantity: 4,
  clientOrderId: "taker",
  accountId: "TAKER",
  cancelOrderId: null,
  sealed: true,
  applied: true,
  orderId: 8,
  status: "FILLED",
  engineSequence: 5,
  tradeIds: [1],
  rejectReason: null,
  fault: null,
  faultMessage: null,
  line: "ENTER 7:BTC-USD BUY LIMIT GTC 10050 4 5:taker 5:TAKER",
  checksum: "aa11bb22",
};

const fault: JournalEntry = {
  index: 3,
  ringSequence: 2,
  kind: "CANCEL",
  symbol: null,
  side: null,
  type: null,
  timeInForce: null,
  price: null,
  quantity: null,
  clientOrderId: null,
  accountId: null,
  cancelOrderId: 99,
  sealed: true,
  applied: false,
  orderId: null,
  status: null,
  engineSequence: null,
  tradeIds: [],
  rejectReason: null,
  fault: "UNKNOWN_ORDER",
  faultMessage: "order 99 does not exist",
  line: "CANCEL 99",
  checksum: "cc33dd44",
};

const snapshot: JournalSnapshot = {
  capacity: 4096,
  appended: 3,
  retained: 2,
  dropped: 0,
  pending: 0,
  chain: "cc33dd44",
  entries: [fault, enter],
};

const agreed: ReplayReport = {
  appended: 3,
  retained: 2,
  dropped: 0,
  pending: 0,
  chainValid: true,
  complete: true,
  compared: 3,
  matched: 3,
  mismatches: [],
};

describe("JournalStrip", () => {
  it("shows the tail, the chain, and the selected symbol", () => {
    render(
      <JournalStrip
        snapshot={snapshot}
        error={null}
        replay={null}
        replayError={null}
        replaying={false}
        symbol="BTC-USD"
        onReplay={() => undefined}
      />,
    );
    const region = screen.getByRole("region", { name: "Journal" });
    expect(region).toHaveTextContent("3 records · chain cc33dd44");
    expect(region).toHaveTextContent("CANCEL #99");
    expect(region).toHaveTextContent("UNKNOWN_ORDER");
    expect(region).toHaveTextContent("ENTER BUY 4 @ 100.50 BTC-USD TAKER (taker)");
    expect(region).toHaveTextContent("FILLED #8 t1");
    expect(region.querySelector("tr.here")).toHaveTextContent("BTC-USD");
    expect(region.querySelector("tr[title='CANCEL 99']")).toBeInTheDocument();
  });

  it("runs a replay and shows that the log agrees", async () => {
    const user = userEvent.setup();
    const onReplay = vi.fn();
    const { rerender } = render(
      <JournalStrip
        snapshot={snapshot}
        error={null}
        replay={null}
        replayError={null}
        replaying={false}
        symbol="ETH-USD"
        onReplay={onReplay}
      />,
    );
    await user.click(screen.getByRole("button", { name: "Replay journal" }));
    expect(onReplay).toHaveBeenCalledOnce();
    rerender(
      <JournalStrip
        snapshot={snapshot}
        error={null}
        replay={agreed}
        replayError={null}
        replaying={false}
        symbol="ETH-USD"
        onReplay={onReplay}
      />,
    );
    const region = screen.getByRole("region", { name: "Journal" });
    expect(region).toHaveTextContent("3 of 3 records agree.");
    expect(region.querySelector("tr.here")).not.toBeInTheDocument();
  });

  it("names a mismatch and a missing log", () => {
    render(
      <JournalStrip
        snapshot={snapshot}
        error={null}
        replay={{
          ...agreed,
          matched: 2,
          mismatches: [{ index: 3, field: "FAULT", expected: "UNKNOWN_ORDER", actual: "applied" }],
        }}
        replayError={null}
        replaying={false}
        symbol="BTC-USD"
        onReplay={() => undefined}
      />,
    );
    expect(screen.getByRole("region", { name: "Journal" })).toHaveTextContent(
      "1 mismatch. Index 3 FAULT expected UNKNOWN_ORDER and saw applied.",
    );

    render(
      <JournalStrip
        snapshot={null}
        error="journal offline"
        replay={null}
        replayError={null}
        replaying={false}
        symbol="BTC-USD"
        onReplay={() => undefined}
      />,
    );
    const offline = screen.getAllByRole("region", { name: "Journal" })[1];
    expect(offline.querySelector("button")).toBeDisabled();
    expect(offline).toHaveTextContent("journal offline");
  });

  it("says when the window is empty", () => {
    render(
      <JournalStrip
        snapshot={{ ...snapshot, appended: 0, retained: 0, entries: [], chain: "00000000" }}
        error={null}
        replay={null}
        replayError={null}
        replaying={false}
        symbol="BTC-USD"
        onReplay={() => undefined}
      />,
    );
    expect(screen.getByRole("region", { name: "Journal" })).toHaveTextContent("No commands yet.");
    expect(screen.getByRole("region", { name: "Journal" })).toHaveTextContent("0 records · chain 00000000");
  });
});
