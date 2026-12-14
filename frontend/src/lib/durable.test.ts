import { describe, expect, it } from "vitest";
import type { DurableStatus } from "../types";
import { describeDurable, describeRecovery, shortLine } from "./durable";

function status(overrides: Partial<DurableStatus> = {}): DurableStatus {
  return {
    enabled: true,
    directory: "data/exchange",
    appended: 4,
    firstIndex: 1,
    dropped: 0,
    bytes: 900,
    chain: "abc12345",
    snapshots: 1,
    tornSnapshots: 0,
    newestSnapshotId: 2,
    newestSnapshotIndex: 3,
    recoverySnapshotId: 0,
    recoveryIndex: 0,
    suffixApplied: 0,
    suffixMatched: 0,
    genesis: false,
    tornBytes: 0,
    fault: null,
    entries: [],
    ...overrides,
  };
}

describe("describeDurable", () => {
  it("says when the log is only in memory", () => {
    expect(describeDurable(status({ enabled: false, appended: 0 }))).toBe(
      "The journal is the memory of this process.",
    );
    expect(describeRecovery(status({ enabled: false }))).toMatch(/forgets the book/);
  });

  it("names a genesis replay and a snapshot recovery", () => {
    expect(describeDurable(status({ genesis: true, suffixApplied: 4 }))).toBe(
      "4 lines · 900 bytes · chain abc12345 · replayed from the first line",
    );
    expect(describeRecovery(status({ genesis: true, suffixApplied: 4 }))).toMatch(/replayed 4 lines/);
    expect(
      describeDurable(
        status({
          recoverySnapshotId: 2,
          recoveryIndex: 3,
          suffixApplied: 1,
          dropped: 3,
        }),
      ),
    ).toBe("4 lines · 900 bytes · chain abc12345 · 3 dropped · snapshot 2 · 1 later line");
    expect(describeRecovery(status({ recoverySnapshotId: 2, recoveryIndex: 3, suffixApplied: 1 }))).toMatch(
      /Installed snapshot 2 at journal 3/,
    );
  });

  it("reports a fault, an empty file, and a torn tail", () => {
    expect(describeDurable(status({ fault: "journal file is closed" }))).toBe("journal file is closed");
    expect(describeRecovery(status({ appended: 0, snapshots: 0 }))).toMatch(/is empty/);
    expect(describeRecovery(status({ tornSnapshots: 1, tornBytes: 12, genesis: true, suffixApplied: 2 }))).toMatch(
      /1 torn/,
    );
    expect(shortLine("ENTER " + "x".repeat(80), 16)).toBe("ENTER xxxxxxxxx…");
    expect(shortLine("CANCEL 4")).toBe("CANCEL 4");
  });
});
