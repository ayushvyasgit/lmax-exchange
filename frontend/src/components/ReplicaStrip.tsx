import {
  describeChains,
  describeReject,
  describeReplica,
  describeReplicaLines,
  formatBytes,
  replicaDisagreements,
  replicaTone,
} from "../lib/replica";
import {
  describeDecodeReject,
  describeUnmarshal,
  describeUnmarshalCounts,
  unmarshalTone,
} from "../lib/unmarshal";
import type { JournalEntry, ReplicationStatus, UnmarshalStatus } from "../types";

export function ReplicaStrip({
  status,
  error,
  journal,
  decoded,
}: {
  status: ReplicationStatus | null;
  error: string | null;
  journal: JournalEntry[];
  decoded: UnmarshalStatus | null;
}) {
  const headline = error && !status ? error : status ? describeReplica(status) : "Reading the replica…";
  const tone = status ? replicaTone(status) : "ok";
  const reject = status ? describeReject(status) : null;
  const diffs = status ? replicaDisagreements(status.entries, journal) : [];
  const newest = status?.entries[0] ?? null;
  const decodedText = decoded ? describeUnmarshal(decoded, newest) : null;
  const decodedClass = decoded ? unmarshalTone(decoded, newest) : "ok";
  const decodeReject = decoded ? describeDecodeReject(decoded) : null;

  return (
    <section className="replica" aria-label="Replica">
      <div className="replica-title">
        <h2>Replica</h2>
        <p className={tone === "bad" ? "replica-bad" : tone === "wait" ? "replica-wait" : undefined}>{headline}</p>
      </div>
      <div className="replica-line">
        {newest ? (
          <p className={diffs.includes(newest.index) ? "replica-differ" : undefined} title={newest.line}>
            <span>#{newest.index}</span>
            {newest.line}
            <span>{newest.checksum}</span>
          </p>
        ) : (
          <p className="replica-empty">{status ? "No confirmed lines yet." : "The replica appears once it can be read."}</p>
        )}
        {decodedText ? (
          <p className={decodedClass === "ok" ? "replica-decoded" : `replica-decoded ${decodedClass}`}>{decodedText}</p>
        ) : status ? (
          <p className="replica-empty">Reading the decoded command…</p>
        ) : null}
      </div>
      <div className="replica-side">
        {status ? (
          <>
            <p className="replica-chains">{describeChains(status)}</p>
            <p className="replica-counts">
              <span>
                Lag <strong>{status.lag}</strong>
              </span>
              <span>
                Rejected <strong>{status.rejected}</strong>
              </span>
              <span>
                Abandoned <strong>{status.abandoned}</strong>
              </span>
              <span>{formatBytes(status.bytes)}</span>
            </p>
            <p className={diffs.length > 0 || !status.prefixMatches ? "replica-bad" : undefined}>
              {describeReplicaLines(status, journal)}
            </p>
            {reject ? <p className="replica-bad">{reject}</p> : null}
            {decoded ? (
              <p className={decodedClass === "bad" ? "replica-bad" : undefined}>{describeUnmarshalCounts(decoded)}</p>
            ) : null}
            {decodeReject ? <p className={decodedClass === "bad" ? "replica-bad" : "replica-wait"}>{decodeReject}</p> : null}
          </>
        ) : null}
        {error && status ? <p className="replica-bad">{error}</p> : null}
      </div>
    </section>
  );
}
