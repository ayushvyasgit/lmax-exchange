import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { LatencyReport, PathReport } from "../types";
import { LatencyStrip } from "./LatencyStrip";

function path(kind: PathReport["kind"], p50: number, p99: number, throughput: number): PathReport {
  return {
    kind,
    samples: 200,
    elapsedNanos: 1_000_000,
    throughput,
    minNanos: p50,
    maxNanos: p99,
    meanNanos: p50,
    p50Nanos: p50,
    p90Nanos: p99,
    p99Nanos: p99,
    p999Nanos: p99,
    fills: kind === "TAKE" || kind === "MATCH" ? 200 : 0,
    failures: 0,
    ok: true,
    fault: null,
    buckets: [
      { lowerNanos: p50, upperNanos: p50 + 500, count: 50 },
      { lowerNanos: p99, upperNanos: p99 + 500, count: 150 },
    ],
  };
}

const measured: LatencyReport = {
  ran: true,
  running: false,
  ok: true,
  symbol: "BTC-USD",
  warmup: 20,
  iterations: 200,
  measuredAtMillis: 10,
  totalElapsedNanos: 5_000_000,
  fault: null,
  paths: [path("TAKE", 11_000, 12_500, 50_000), path("MATCH", 900, 1_500, 2_000_000), path("REST", 20_000, 40_000, 30_000)],
};

describe("LatencyStrip", () => {
  it("shows an empty report and starts a measurement", async () => {
    const user = userEvent.setup();
    const onMeasure = vi.fn();
    render(
      <LatencyStrip
        report={{ ...measured, ran: false, ok: false, paths: [], iterations: 0, warmup: 0 }}
        error={null}
        measuring={false}
        onMeasure={onMeasure}
      />,
    );
    expect(screen.getByRole("heading", { name: "Latency" })).toBeInTheDocument();
    expect(screen.getByText("No report yet.")).toBeInTheDocument();
    expect(screen.getByText(/private book/)).toBeInTheDocument();
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Measure" }));
    expect(onMeasure).toHaveBeenCalledOnce();
  });

  it("shows the paths, the take, and the selected histogram", async () => {
    const user = userEvent.setup();
    render(<LatencyStrip report={measured} error={null} measuring={false} onMeasure={vi.fn()} />);
    expect(screen.getByText("BTC-USD · take p99 12.5 µs · 50,000 ops/s")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Take", pressed: true })).toBeInTheDocument();
    expect(screen.getByText(/output copy is included/)).toBeInTheDocument();
    expect(screen.getByText("50,000 ops/s")).toBeInTheDocument();
    expect(screen.getByText(/Take p50 11.0 µs beside a direct match p50 of 900 ns/)).toBeInTheDocument();

    await user.click(screen.getByRole("button", { name: "Rest" }));
    expect(screen.getByRole("button", { name: "Rest", pressed: true })).toBeInTheDocument();
    expect(screen.getByText(/resting limit through the journal/)).toBeInTheDocument();
  });

  it("surfaces a fault, a read error, and a measurement in progress", () => {
    const { rerender } = render(<LatencyStrip report={null} error="Latency report unavailable" measuring={false} onMeasure={vi.fn()} />);
    expect(screen.getByText("Latency report unavailable")).toBeInTheDocument();

    rerender(
      <LatencyStrip
        report={{ ...measured, ok: false, fault: "warmup take: expected one fill", paths: [] }}
        error={null}
        measuring={false}
        onMeasure={vi.fn()}
      />,
    );
    expect(screen.getByText("warmup take: expected one fill")).toBeInTheDocument();
    expect(screen.getByText(/was not changed/)).toBeInTheDocument();

    rerender(<LatencyStrip report={measured} error={null} measuring onMeasure={vi.fn()} />);
    expect(screen.getByText("Measuring a private book…")).toBeInTheDocument();
    expect(screen.getByRole("button", { name: "Measuring" })).toBeDisabled();
    expect(screen.queryByRole("table")).not.toBeInTheDocument();
    expect(screen.getByText("The private book is in the probe.")).toBeInTheDocument();
  });
});
