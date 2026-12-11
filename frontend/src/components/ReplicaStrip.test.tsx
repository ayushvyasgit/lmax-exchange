import { render, screen } from "@testing-library/react";
import { describe, expect, it } from "vitest";
import type { JournalEntry, ReplicationStatus, UnmarshalStatus } from "../types";
import { ReplicaStrip } from "./ReplicaStrip";

const line = "ENTER 7:BTC-USD BUY LIMIT GTC 10000 1 4:desk 4:DESK";

const confirmed: ReplicationStatus = {
  running: true,
  confirmedIndex: 1,
  confirmedChain: "abc12345",
  primaryAppended: 1,
  primaryChain: "abc12345",
  pending: 0,
  lag: 0,
  inStep: true,
  chainsEqual: true,
  prefixMatches: true,
  chainValid: true,
  rejected: 0,
  abandoned: 0,
  dropped: 0,
  retained: 1,
  lastReject: null,
  lastRejectDetail: null,
  lastRejectIndex: 0,
  bytes: line.length,
  capacity: 4096,
  entries: [{ index: 1, ringSequence: 0, checksum: "abc12345", line, bytes: line.length }],
};

const journal: JournalEntry = {
  index: 1,
  ringSequence: 0,
  kind: "ENTER",
  symbol: "BTC-USD",
  side: "BUY",
  type: "LIMIT",
  timeInForce: "GTC",
  price: "100.00",
  quantity: 1,
  clientOrderId: "desk",
  accountId: "DESK",
  cancelOrderId: null,
  sealed: true,
  applied: true,
  orderId: 1,
  status: "NEW",
  engineSequence: 1,
  tradeIds: [],
  rejectReason: null,
  fault: null,
  faultMessage: null,
  line,
  checksum: "abc12345",
};

const decoded: UnmarshalStatus = {
  decoded: 1,
  rejected: 0,
  malformed: 0,
  lastReject: null,
  lastRejectDetail: null,
  lastRejectIndex: 0,
  command: {
    index: 1,
    kind: "ENTER",
    symbol: "BTC-USD",
    side: "BUY",
    type: "LIMIT",
    timeInForce: "GTC",
    price: "100.00",
    priceTicks: 10000,
    quantity: 1,
    clientOrderId: "desk",
    accountId: "DESK",
    cancelOrderId: null,
    line,
  },
};

describe("ReplicaStrip", () => {
  it("shows the cursor beside the confirmed line", () => {
    render(<ReplicaStrip status={confirmed} error={null} journal={[journal]} decoded={decoded} />);
    const region = screen.getByRole("region", { name: "Replica" });
    expect(region).toHaveTextContent("Replica 1 of 1 · chain abc12345 · in step");
    expect(region).toHaveTextContent("replica abc12345 matches primary abc12345");
    expect(region).toHaveTextContent(line);
    expect(region).toHaveTextContent("Confirmed lines match the journal.");
    expect(region).toHaveTextContent(`${line.length} bytes`);
    expect(region).toHaveTextContent("Decoded #1 BUY 1 BTC-USD @ 100.00 LIMIT GTC · DESK · desk · matches this line");
    expect(region).toHaveTextContent("Decoded 1 · Rejected 0");
    expect(region.querySelector(".replica-differ")).not.toBeInTheDocument();
    expect(region.querySelector(".replica-decoded.wait")).not.toBeInTheDocument();
  });

  it("marks a line that is not the journal line and names a refusal", () => {
    render(
      <ReplicaStrip
        status={{
          ...confirmed,
          rejected: 1,
          abandoned: 1,
          lastReject: "CHECKSUM",
          lastRejectDetail: "copy disagreed",
          lastRejectIndex: 2,
        }}
        error={null}
        journal={[{ ...journal, line: "CANCEL 9", checksum: "deadbeef" }]}
        decoded={{
          ...decoded,
          rejected: 1,
          lastReject: "SIDE",
          lastRejectDetail: "side SELL does not match the command BUY",
          lastRejectIndex: 3,
          command: { ...decoded.command!, line: "CANCEL 9" },
        }}
      />,
    );
    const region = screen.getByRole("region", { name: "Replica" });
    expect(region).toHaveTextContent("1 rejected");
    expect(region).toHaveTextContent("1 line differs. Index 1 is not the journal line.");
    expect(region).toHaveTextContent("Last reject CHECKSUM at index 2: copy disagreed");
    expect(region).toHaveTextContent("disagrees with this line");
    expect(region).toHaveTextContent("Last decode reject SIDE at index 3: side SELL does not match the command BUY");
    expect(region.querySelector(".replica-decoded.bad")).toBeInTheDocument();
    expect(region.querySelector(".replica-differ")).toHaveTextContent(line);
  });

  it("says when the replica is waiting, behind, or offline", () => {
    const { rerender } = render(
      <ReplicaStrip
        status={{
          ...confirmed,
          confirmedIndex: 0,
          primaryAppended: 1,
          pending: 1,
          lag: 1,
          chainsEqual: false,
          primaryChain: "ffff0000",
          bytes: 0,
          entries: [],
        }}
        error={null}
        journal={[]}
        decoded={null}
      />,
    );
    expect(screen.getByRole("region", { name: "Replica" })).toHaveTextContent(
      "Replica 0 · chain abc12345 · waiting on 1",
    );
    expect(screen.getByRole("region", { name: "Replica" })).toHaveTextContent("No confirmed lines yet.");
    expect(screen.getByRole("region", { name: "Replica" })).toHaveTextContent(
      "replica abc12345 is catching up to primary ffff0000",
    );

    rerender(
      <ReplicaStrip
        status={{ ...confirmed, inStep: false, lag: 2, primaryAppended: 3, entries: [] }}
        error="replica offline"
        journal={[]}
        decoded={null}
      />,
    );
    const behind = screen.getByRole("region", { name: "Replica" });
    expect(behind).toHaveTextContent("Replica is 2 records behind the journal.");
    expect(behind).toHaveTextContent("replica offline");

    rerender(<ReplicaStrip status={null} error="replica offline" journal={[]} decoded={null} />);
    const offline = screen.getByRole("region", { name: "Replica" });
    expect(offline).toHaveTextContent("replica offline");
    expect(offline).toHaveTextContent("The replica appears once it can be read.");
  });
});
