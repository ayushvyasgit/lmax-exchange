import { describe, expect, it } from "vitest";
import type { JournalEntry, ReplicationStatus } from "../types";
import {
  describeChains,
  describeReject,
  describeReplica,
  describeReplicaLines,
  formatBytes,
  replicaDisagreements,
  replicaTone,
} from "./replica";

function status(overrides: Partial<ReplicationStatus> = {}): ReplicationStatus {
  return {
    running: true,
    confirmedIndex: 2,
    confirmedChain: "abc12345",
    primaryAppended: 2,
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
    retained: 2,
    lastReject: null,
    lastRejectDetail: null,
    lastRejectIndex: 0,
    bytes: 80,
    capacity: 4096,
    entries: [
      {
        index: 2,
        ringSequence: 3,
        checksum: "abc12345",
        line: "CANCEL 4",
        bytes: 8,
      },
    ],
    ...overrides,
  };
}

function journal(overrides: Partial<JournalEntry> = {}): JournalEntry {
  return {
    index: 2,
    ringSequence: 3,
    kind: "CANCEL",
    symbol: "BTC-USD",
    side: null,
    type: null,
    timeInForce: null,
    price: null,
    quantity: null,
    clientOrderId: null,
    accountId: null,
    cancelOrderId: 4,
    sealed: true,
    applied: true,
    orderId: 4,
    status: "CANCELLED",
    engineSequence: 4,
    tradeIds: [],
    rejectReason: null,
    fault: null,
    faultMessage: null,
    line: "CANCEL 4",
    checksum: "abc12345",
    ...overrides,
  };
}

describe("replica cursor", () => {
  it("describes an empty replica, a waiting line, and a caught-up chain", () => {
    expect(describeReplica(status({ confirmedIndex: 0, primaryAppended: 0, confirmedChain: "00000000", primaryChain: "00000000", retained: 0, entries: [], bytes: 0 }))).toBe(
      "Replica is empty · chain 00000000",
    );
    expect(
      describeReplica(
        status({
          confirmedIndex: 4,
          primaryAppended: 5,
          pending: 1,
          lag: 1,
          chainsEqual: false,
          primaryChain: "ffff0000",
          entries: [],
        }),
      ),
    ).toBe("Replica 4 · chain abc12345 · waiting on 5");
    expect(describeReplica(status())).toBe("Replica 2 of 2 · chain abc12345 · in step");
    expect(describeReplica(status({ pending: 1, lag: 0 }))).toBe("Replica 2 of 2 · chain abc12345 · in step · 1 open");
    expect(describeReplica(status({ dropped: 3, rejected: 1, lastReject: "CHECKSUM", lastRejectIndex: 9 }))).toBe(
      "Replica 2 of 2 · chain abc12345 · in step · 3 dropped · 1 rejected",
    );
  });

  it("names a broken chain, a lag, a replica that ran ahead, and a stopped thread", () => {
    expect(describeReplica(status({ chainValid: false, inStep: false, prefixMatches: false }))).toBe(
      "Replica chain broke after 2.",
    );
    expect(describeReplica(status({ prefixMatches: false, inStep: false }))).toBe(
      "Replica bytes differ from the journal at index 2.",
    );
    expect(describeReplica(status({ lag: 1, inStep: false, primaryAppended: 3 }))).toBe(
      "Replica is 1 record behind the journal.",
    );
    expect(describeReplica(status({ lag: 2, inStep: false, primaryAppended: 4 }))).toBe(
      "Replica is 2 records behind the journal.",
    );
    expect(describeReplica(status({ lag: -1, inStep: false, confirmedIndex: 3, primaryAppended: 2 }))).toBe(
      "Replica is 1 record ahead of the journal.",
    );
    expect(describeReplica(status({ running: false }))).toBe("Replica is stopped.");
    expect(describeChains(status())).toBe("replica abc12345 matches primary abc12345");
    expect(describeChains(status({ chainsEqual: false, primaryChain: "ffff0000" }))).toBe(
      "replica abc12345 is catching up to primary ffff0000",
    );
  });

  it("compares the replica's own lines with the journal tail", () => {
    const current = status();
    expect(describeReplicaLines(current, [journal()])).toBe("Confirmed lines match the journal.");
    expect(replicaDisagreements(current.entries, [journal()])).toEqual([]);
    const drifted = journal({ line: "CANCEL 9", checksum: "deadbeef" });
    expect(describeReplicaLines(current, [drifted])).toBe("1 line differs. Index 2 is not the journal line.");
    expect(replicaDisagreements(current.entries, [drifted])).toEqual([2]);
    expect(describeReplicaLines(status({ prefixMatches: false, entries: [] }), [])).toBe(
      "The replica prefix does not match the journal.",
    );
    expect(describeReplicaLines(status({ confirmedIndex: 0, entries: [], bytes: 0 }), [])).toBe(
      "The replica has not confirmed a line.",
    );
  });

  it("tones a healthy cursor, a wait, and a refusal", () => {
    expect(replicaTone(status())).toBe("ok");
    expect(replicaTone(status({ pending: 1 }))).toBe("wait");
    expect(replicaTone(status({ chainsEqual: false }))).toBe("wait");
    expect(replicaTone(status({ rejected: 2, lastReject: "LINK" }))).toBe("wait");
    expect(replicaTone(status({ inStep: false, lag: 1 }))).toBe("bad");
    expect(replicaTone(status({ running: false }))).toBe("bad");
    expect(replicaTone(status({ chainValid: false }))).toBe("bad");
    expect(describeReject(status())).toBeNull();
    expect(describeReject(status({ rejected: 1, lastReject: "CHECKSUM", lastRejectDetail: "copy disagreed", lastRejectIndex: 4 }))).toBe(
      "Last reject CHECKSUM at index 4: copy disagreed",
    );
    expect(formatBytes(0)).toBe("0 bytes");
    expect(formatBytes(1)).toBe("1 byte");
    expect(formatBytes(80)).toBe("80 bytes");
  });
});
