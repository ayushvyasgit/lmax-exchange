import type { ExecutionReport } from "../types";
import { preventionText } from "../lib/prevention";
import { formatQuantity } from "../lib/price";

export function Executions({ reports }: { reports: ExecutionReport[] }) {
  return (
    <section className="blotter-view" aria-label="Execution reports">
      <header className="panel-head">
        <h2>Executions</h2>
        <p>{reports.length === 0 ? "Waiting for a report" : "Newest first"}</p>
      </header>
      {reports.length === 0 ? (
        <p className="empty">No reports yet.</p>
      ) : (
        <ol className="execs-list">
          {reports.map((report) => (
            <li key={`${report.orderId}-${report.sequence}-${report.execType}`}>
              <span className={report.side === "BUY" ? "buy" : "sell"}>{report.execType}</span>
              <span>
                {report.side} {describeQty(report)}
              </span>
              <small>
                #{report.orderId} · {report.orderStatus}
                {preventionText(report) ? ` · ${preventionText(report)}` : ""}
              </small>
            </li>
          ))}
        </ol>
      )}
    </section>
  );
}

function describeQty(report: ExecutionReport): string {
  if (report.lastQuantity > 0) {
    return `${formatQuantity(report.lastQuantity)} @ ${report.lastPrice ?? "—"}`;
  }
  return formatQuantity(report.leavesQuantity);
}
