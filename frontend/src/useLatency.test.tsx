import { render, screen, waitFor } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import { describe, expect, it, vi } from "vitest";
import type { ExchangeApi } from "./api/client";
import type { LatencyReport } from "./types";
import { useLatency } from "./useLatency";

const empty: LatencyReport = {
  ran: false,
  running: false,
  ok: false,
  symbol: "",
  warmup: 0,
  iterations: 0,
  measuredAtMillis: 0,
  totalElapsedNanos: 0,
  fault: null,
  paths: [],
};

const finished: LatencyReport = {
  ...empty,
  ran: true,
  ok: true,
  symbol: "ETH-USD",
  warmup: 20,
  iterations: 200,
  measuredAtMillis: 77,
  totalElapsedNanos: 1_000,
  paths: [],
};

function Harness({ client }: { client: ExchangeApi }) {
  const latency = useLatency(client, 0);
  return (
    <div>
      <p>{latency.report ? (latency.report.ran ? latency.report.symbol : "empty") : "none"}</p>
      <p>{latency.error ?? ""}</p>
      <button type="button" onClick={() => void latency.measure("ETH-USD")}>
        Go
      </button>
    </div>
  );
}

describe("useLatency", () => {
  it("loads the report and publishes the one the probe finishes", async () => {
    const user = userEvent.setup();
    let started = false;
    const client = {
      latency: vi.fn(async () => (started ? finished : empty)),
      measureLatency: vi.fn(async (request: { symbol?: string; iterations?: number; warmup?: number }) => {
        expect(request).toEqual({ iterations: 200, warmup: 20, symbol: "ETH-USD" });
        started = true;
        return { ...finished, running: true };
      }),
    } as unknown as ExchangeApi;

    render(<Harness client={client} />);
    expect(await screen.findByText("empty")).toBeInTheDocument();
    await user.click(screen.getByRole("button", { name: "Go" }));
    await waitFor(() => expect(screen.getByText("ETH-USD")).toBeInTheDocument());
    expect(client.measureLatency).toHaveBeenCalledOnce();
  });

  it("keeps the last error when the report cannot be read", async () => {
    const client = {
      latency: vi.fn(async () => {
        throw new Error("latency offline");
      }),
      measureLatency: vi.fn(),
    } as unknown as ExchangeApi;
    render(<Harness client={client} />);
    expect(await screen.findByText("latency offline")).toBeInTheDocument();
  });
});
