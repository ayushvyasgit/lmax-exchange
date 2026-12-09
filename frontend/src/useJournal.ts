import { useEffect, useState } from "react";
import type { ExchangeApi } from "./api/client";
import type { JournalSnapshot, ReplayReport } from "./types";

export function useJournal(client: ExchangeApi, pollMs: number) {
  const [snapshot, setSnapshot] = useState<JournalSnapshot | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [replay, setReplay] = useState<ReplayReport | null>(null);
  const [replayError, setReplayError] = useState<string | null>(null);
  const [replaying, setReplaying] = useState(false);

  useEffect(() => {
    let cancelled = false;
    const pull = () => {
      client
        .journal(16)
        .then((next) => {
          if (!cancelled) {
            setSnapshot(next);
            setError(null);
          }
        })
        .catch((caught: unknown) => {
          if (!cancelled) {
            setError(caught instanceof Error ? caught.message : "Journal unavailable");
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

  async function replayNow() {
    setReplaying(true);
    setReplayError(null);
    try {
      setReplay(await client.replay());
    } catch (caught: unknown) {
      setReplayError(caught instanceof Error ? caught.message : "Replay failed");
    } finally {
      setReplaying(false);
    }
  }

  return { snapshot, error, replay, replayError, replaying, replayNow };
}
