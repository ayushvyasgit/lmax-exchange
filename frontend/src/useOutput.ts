import { useEffect, useState } from "react";
import type { ExchangeApi } from "./api/client";
import type { OutputStatus } from "./types";

export function useOutput(client: ExchangeApi, pollMs: number) {
  const [status, setStatus] = useState<OutputStatus | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    const pull = () => {
      client
        .output()
        .then((next) => {
          if (!cancelled) {
            setStatus(next);
            setError(null);
          }
        })
        .catch((caught: unknown) => {
          if (!cancelled) {
            setError(caught instanceof Error ? caught.message : "Output unavailable");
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

  return { status, error };
}
