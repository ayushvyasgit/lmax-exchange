import { describeCatalog, describeCheck, formatResting, positionsHere, restingHere } from "../lib/snapshot";
import type { BookSnapshot, SnapshotCatalog, SnapshotCheck } from "../types";

export function SnapshotStrip({
  catalog,
  error,
  selectedId,
  detail,
  detailError,
  symbol,
  appended,
  taking,
  checking,
  check,
  checkError,
  onSelect,
  onTake,
  onCheck,
}: {
  catalog: SnapshotCatalog | null;
  error: string | null;
  selectedId: number | null;
  detail: BookSnapshot | null;
  detailError: string | null;
  symbol: string;
  appended: number | null;
  taking: boolean;
  checking: boolean;
  check: SnapshotCheck | null;
  checkError: string | null;
  onSelect: (id: number) => void;
  onTake: () => void;
  onCheck: () => void;
}) {
  const headline = error && !catalog ? error : catalog ? describeCatalog(catalog) : "Reading snapshots…";
  const shown = check && check.id === selectedId ? check : null;
  const verdict = checkError
    ? checkError
    : shown
      ? describeCheck(shown, appended)
      : "A snapshot is the book at a journal index. Check rebuilds the live book from it.";
  const resting = detail && detail.id === selectedId ? restingHere(detail, symbol) : [];
  const positions = detail && detail.id === selectedId ? positionsHere(detail, symbol) : [];
  const bad = Boolean(checkError) || Boolean(shown && appended != null && !shown.agrees && shown.liveAppended === appended);

  return (
    <section className="snapshot" aria-label="Snapshots">
      <div className="snapshot-title">
        <h2>Snapshots</h2>
        <p>{headline}</p>
        <div className="snapshot-actions">
          <button type="button" onClick={onTake} disabled={taking || !catalog}>
            {taking ? "Taking…" : "Take snapshot"}
          </button>
          <button type="button" onClick={onCheck} disabled={checking || selectedId == null}>
            {checking ? "Checking…" : "Check recovery"}
          </button>
        </div>
      </div>
      <div className="snapshot-table">
        {catalog && catalog.entries.length > 0 ? (
          <table>
            <thead>
              <tr>
                <th>Id</th>
                <th>Journal</th>
                <th>Chain</th>
                <th>Working</th>
                <th>Positions</th>
              </tr>
            </thead>
            <tbody>
              {catalog.entries.map((entry) => (
                <tr
                  key={entry.id}
                  className={entry.id === selectedId ? "here" : undefined}
                  onClick={() => onSelect(entry.id)}
                >
                  <td>{entry.id}</td>
                  <td>{entry.journalIndex}</td>
                  <td>{entry.chain}</td>
                  <td>{entry.working}</td>
                  <td>{entry.positionCount}</td>
                </tr>
              ))}
            </tbody>
          </table>
        ) : (
          <p className="snapshot-empty">{catalog ? "The ring is empty." : "The ring appears once it can be read."}</p>
        )}
      </div>
      <div className="snapshot-detail">
        {detailError ? <p className="snapshot-bad">{detailError}</p> : null}
        {resting.length > 0 ? (
          <ul>
            {resting.map((order) => (
              <li key={order.id}>{formatResting(order)}</li>
            ))}
          </ul>
        ) : (
          <p className="snapshot-empty">
            {detail && detail.id === selectedId ? `Nothing resting on ${symbol}.` : "Select a snapshot to see the book."}
          </p>
        )}
        {positions.length > 0 ? (
          <p>
            {positions
              .map((position) => `${position.accountId} ${position.exposure} ${position.netQuantity}`)
              .join(" · ")}
          </p>
        ) : null}
        <p className={bad ? "snapshot-bad" : undefined}>{verdict}</p>
      </div>
    </section>
  );
}
