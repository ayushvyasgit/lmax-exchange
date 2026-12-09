import { describeJournal, describeReplay, entryHere, formatCommand, formatResult, resultTone } from "../lib/journal";
import type { JournalSnapshot, ReplayReport } from "../types";

export function JournalStrip({
  snapshot,
  error,
  replay,
  replayError,
  replaying,
  symbol,
  onReplay,
}: {
  snapshot: JournalSnapshot | null;
  error: string | null;
  replay: ReplayReport | null;
  replayError: string | null;
  replaying: boolean;
  symbol: string;
  onReplay: () => void;
}) {
  const headline = error && !snapshot ? error : snapshot ? describeJournal(snapshot) : "Reading the journal…";
  const verdict = replayError
    ? replayError
    : replay && snapshot
      ? describeReplay(replay, snapshot.appended)
      : "Replay checks order ids, trade ids, and the checksum chain.";

  return (
    <section className="journal" aria-label="Journal">
      <div className="journal-title">
        <h2>Journal</h2>
        <p>{headline}</p>
      </div>
      <div className="journal-table">
        {snapshot && snapshot.entries.length > 0 ? (
          <table>
            <thead>
              <tr>
                <th>Index</th>
                <th>Command</th>
                <th>Result</th>
                <th>Chain</th>
              </tr>
            </thead>
            <tbody>
              {snapshot.entries.map((entry) => (
                <tr key={entry.index} className={entryHere(entry, symbol) ? "here" : undefined} title={entry.line}>
                  <td>{entry.index}</td>
                  <td className={entry.side === "BUY" ? "buy" : entry.side === "SELL" ? "sell" : undefined}>
                    {formatCommand(entry)}
                  </td>
                  <td className={resultTone(entry) === "fault" ? "sell" : undefined}>{formatResult(entry)}</td>
                  <td>{entry.checksum}</td>
                </tr>
              ))}
            </tbody>
          </table>
        ) : (
          <p className="journal-empty">{snapshot ? "No commands yet." : "The log appears once it can be read."}</p>
        )}
      </div>
      <div className="journal-replay">
        <button type="button" onClick={onReplay} disabled={replaying || !snapshot}>
          {replaying ? "Replaying…" : "Replay journal"}
        </button>
        <p className={replayError || (replay && snapshot && replay.appended === snapshot.appended && !replay.chainValid) ? "journal-bad" : undefined}>
          {verdict}
        </p>
      </div>
    </section>
  );
}
