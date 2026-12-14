import { describeDurable, describeRecovery, shortLine } from "../lib/durable";
import type { DurableStatus } from "../types";

export function DurableStrip({ status, error }: { status: DurableStatus | null; error: string | null }) {
  const headline = error && !status ? error : status ? describeDurable(status) : "Reading the durable log…";
  const detail = status ? describeRecovery(status) : "The file appears once it can be read.";
  const bad = Boolean(error) || Boolean(status?.fault);

  return (
    <section className="durable" aria-label="Durable log">
      <div className="durable-title">
        <h2>Durable</h2>
        <p>{headline}</p>
      </div>
      <div className="durable-table">
        {status && status.enabled && status.entries.length > 0 ? (
          <table>
            <thead>
              <tr>
                <th>Index</th>
                <th>Chain</th>
                <th>Line</th>
              </tr>
            </thead>
            <tbody>
              {status.entries.map((entry) => (
                <tr key={entry.index} className={entry.applied ? undefined : "fault"}>
                  <td>{entry.index}</td>
                  <td>{entry.chain}</td>
                  <td title={entry.line}>{shortLine(entry.line)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        ) : (
          <p className="durable-empty">{status?.enabled ? "The file has no sealed lines." : "Nothing is written yet."}</p>
        )}
      </div>
      <p className={bad ? "durable-bad" : "durable-note"}>{detail}</p>
    </section>
  );
}
