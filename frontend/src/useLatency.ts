import { useEffect, useRef, useState } from "react";
import type { ExchangeApi } from "./api/client";
import { PROBE_ITERATIONS, PROBE_WARMUP } from "./lib/latency";
import type { LatencyReport } from "./types";

const ATTEMPTS = 80;
const PAUSE_MS = 100;

export function useLatency(client: ExchangeApi, pollMs: number) {
  const [report, setReport] = useState<LatencyReport | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [measuring, setMeasuring] = useState(false);
  const seen = useRef(0);

  useEffect(() => {
    let cancelled = false;
    const pull = () => {
      client
        .latency()
        .then((next) => {
          if (cancelled) {
            return;
          }
          seen.current = next.measuredAtMillis;
          setReport(next);
          setError(null);
        })
        .catch((caught: unknown) => {
          if (!cancelled) {
            setError(caught instanceof Error ? caught.message : "Latency report unavailable");
          }
        });
    };
    pull();
    if (pollMs <= 0) {
      return () => {
        cancelled = true;
      };
    }
    const timer = window.setInterval(pull, pollMs);
    return () => {
      cancelled = true;
      window.clearInterval(timer);
    };
  }, [client, pollMs]);

  async function measure(symbol: string) {
    setMeasuring(true);
    setError(null);
    const before = seen.current;
    try {
      await client.measureLatency({ iterations: PROBE_ITERATIONS, warmup: PROBE_WARMUP, symbol });
      for (let attempt = 0; attempt < ATTEMPTS; attempt += 1) {
        const next = await client.latency();
        seen.current = next.measuredAtMillis;
        setReport(next);
        if (!next.running && next.ran && next.measuredAtMillis !== before) {
          setError(null);
          return;
        }
        await wait(PAUSE_MS);
      }
      setError("The probe did not finish");
    } catch (caught) {
      setError(caught instanceof Error ? caught.message : "Could not measure");
    } finally {
      setMeasuring(false);
    }
  }

  return { report, error, measuring, measure };
}

function wait(ms: number) {
  return new Promise<void>((resolve) => {
    window.setTimeout(resolve, ms);
  });
}
