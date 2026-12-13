import { useEffect, useState } from "react";
import type { ExchangeApi } from "./api/client";
import type { BookSnapshot, SnapshotCatalog, SnapshotCheck } from "./types";

export function useSnapshots(client: ExchangeApi, pollMs: number) {
  const [catalog, setCatalog] = useState<SnapshotCatalog | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [selectedId, setSelectedId] = useState<number | null>(null);
  const [detail, setDetail] = useState<BookSnapshot | null>(null);
  const [detailError, setDetailError] = useState<string | null>(null);
  const [taking, setTaking] = useState(false);
  const [checking, setChecking] = useState(false);
  const [check, setCheck] = useState<SnapshotCheck | null>(null);
  const [checkError, setCheckError] = useState<string | null>(null);

  useEffect(() => {
    let cancelled = false;
    const pull = () => {
      client
        .snapshots()
        .then((next) => {
          if (cancelled) {
            return;
          }
          setCatalog(next);
          setError(null);
          setSelectedId((current) => {
            if (current != null && next.entries.some((entry) => entry.id === current)) {
              return current;
            }
            return next.entries[0]?.id ?? null;
          });
        })
        .catch((caught: unknown) => {
          if (!cancelled) {
            setError(caught instanceof Error ? caught.message : "Snapshots unavailable");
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

  useEffect(() => {
    if (selectedId == null) {
      setDetail(null);
      setDetailError(null);
      return;
    }
    let cancelled = false;
    client
      .snapshot(selectedId)
      .then((next) => {
        if (!cancelled) {
          setDetail(next);
          setDetailError(null);
        }
      })
      .catch((caught: unknown) => {
        if (!cancelled) {
          setDetailError(caught instanceof Error ? caught.message : "Snapshot unavailable");
        }
      });
    return () => {
      cancelled = true;
    };
  }, [client, selectedId]);

  function select(id: number) {
    setSelectedId(id);
    setCheck(null);
    setCheckError(null);
  }

  async function take() {
    setTaking(true);
    setCheck(null);
    setCheckError(null);
    try {
      const shot = await client.takeSnapshot();
      setSelectedId(shot.id);
      setDetail(shot);
      setDetailError(null);
      setCatalog(await client.snapshots());
      setError(null);
    } catch (caught: unknown) {
      setError(caught instanceof Error ? caught.message : "Snapshot failed");
    } finally {
      setTaking(false);
    }
  }

  async function checkNow() {
    if (selectedId == null) {
      return;
    }
    const id = selectedId;
    setChecking(true);
    setCheckError(null);
    try {
      setCheck(await client.checkSnapshot(id));
    } catch (caught: unknown) {
      setCheckError(caught instanceof Error ? caught.message : "Check failed");
    } finally {
      setChecking(false);
    }
  }

  return {
    catalog,
    error,
    selectedId,
    detail,
    detailError,
    taking,
    checking,
    check,
    checkError,
    select,
    take,
    checkNow,
  };
}
