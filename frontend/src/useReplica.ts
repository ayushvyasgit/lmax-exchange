import { useEffect, useState } from "react";
import type { ExchangeApi } from "./api/client";
import type { ReplicationStatus } from "./types";

export function useReplica(client: ExchangeApi, pollMs: number) {
  const [status, setStatus] = useState<ReplicationStatus | null>(null);
  const [error, setError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    const pull = () => {
      client
        .replication(8)
        .then((next) => {
          if (!cancelled) {
            setStatus(next);
            setError(null);
          }
        })
        .catch((caught: unknown) => {
          if (!cancelled) {
            setError(caught instanceof Error ? caught.message : "Replica unavailable");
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
