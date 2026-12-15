import { describe, expect, it } from "vitest";
import type { LatencyReport, PathReport } from "../types";
import {
  PROBE_ITERATIONS,
  PROBE_WARMUP,
  barPercents,
  bucketLabel,
  describeProbe,
  describeReport,
  formatNanos,
  formatThroughput,
  orderedPaths,
  pathDetail,
  pathTitle,
} from "./latency";

function path(kind: PathReport["kind"], overrides: Partial<PathReport> = {}): PathReport {
  return {
    kind,
    samples: 200,
    elapsedNanos: 4_000_000,
    throughput: 50_000,
    minNanos: 8_000,
    maxNanos: 40_000,
    meanNanos: 12_000,
    p50Nanos: 11_000,
    p90Nanos: 18_000,
    p99Nanos: 12_500,
    p999Nanos: 30_000,
    fills: kind === "MATCH" || kind === "TAKE" ? 200 : 0,
    failures: 0,
    ok: true,
    fault: null,
    buckets: [
      { lowerNanos: 8_192, upperNanos: 8_448, count: 40 },
      { lowerNanos: 12_288, upperNanos: 12_672, count: 160 },
    ],
    ...overrides,
  };
}

const report: LatencyReport = {
  ran: true,
  running: false,
  ok: true,
  symbol: "BTC-USD",
  warmup: PROBE_WARMUP,
  iterations: PROBE_ITERATIONS,
  measuredAtMillis: 1_700_000_000_000,
  totalElapsedNanos: 20_000_000,
  fault: null,
  paths: [path("TAKE"), path("MATCH", { p50Nanos: 900, p99Nanos: 1_500, throughput: 2_000_000 })],
};

describe("latency formatting", () => {
  it("formats nanoseconds, microseconds, milliseconds, and seconds", () => {
    expect(formatNanos(0)).toBe("0 ns");
    expect(formatNanos(840)).toBe("840 ns");
    expect(formatNanos(1_500)).toBe("1.50 µs");
    expect(formatNanos(12_500)).toBe("12.5 µs");
    expect(formatNanos(1_200_000)).toBe("1.20 ms");
    expect(formatNanos(1_500_000_000)).toBe("1.50 s");
    expect(formatNanos(Number.NaN)).toBe("—");
    expect(formatNanos(-1)).toBe("—");
  });

  it("groups throughput", () => {
    expect(formatThroughput(48231)).toBe("48,231 ops/s");
    expect(formatThroughput(12)).toBe("12 ops/s");
    expect(formatThroughput(1_250_000)).toBe("1,250,000 ops/s");
    expect(formatThroughput(-5)).toBe("—");
  });

  it("describes a take against the direct match", () => {
    expect(pathTitle("REST")).toBe("Rest");
    expect(pathDetail("READ")).toMatch(/journal does not store/);
    expect(describeReport({ ...report, ran: false, paths: [] })).toBe("No report yet.");
    expect(describeReport({ ...report, running: true })).toBe("Measuring a private book…");
    expect(describeReport({ ...report, ok: false, fault: "warmup take: expected one fill" })).toBe(
      "warmup take: expected one fill",
    );
    expect(describeReport(report)).toBe("BTC-USD · take p99 12.5 µs · 50,000 ops/s");
    expect(describeProbe(null)).toMatch(/private book/);
    expect(describeProbe(report)).toBe(
      "Take p50 11.0 µs beside a direct match p50 of 900 ns. Samples are the caller's round trip.",
    );
    expect(describeProbe({ ...report, ok: false, fault: "no" })).toMatch(/was not changed/);
  });

  it("orders paths and scales bars against the busiest bucket", () => {
    expect(orderedPaths(report).map((item) => item.kind)).toEqual(["MATCH", "TAKE"]);
    expect(barPercents(report.paths[0].buckets)).toEqual([25, 100]);
    expect(barPercents([])).toEqual([]);
    expect(barPercents([{ lowerNanos: 1, upperNanos: 2, count: 0 }])).toEqual([0]);
    expect(bucketLabel({ lowerNanos: 12_500, upperNanos: 13_000, count: 9 })).toBe("12.5 µs – 13.0 µs · 9");
  });
});
