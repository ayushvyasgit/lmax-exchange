import { useState } from "react";
import { barPercents, bucketLabel, describeProbe, describeReport, formatNanos, formatThroughput, orderedPaths, pathDetail, pathTitle } from "../lib/latency";
import type { LatencyReport, PathKind } from "../types";

export function LatencyStrip({
  report,
  error,
  measuring,
  onMeasure,
}: {
  report: LatencyReport | null;
  error: string | null;
  measuring: boolean;
  onMeasure: () => void;
}) {
  const [kind, setKind] = useState<PathKind>("TAKE");
  const paths = report ? orderedPaths(report) : [];
  const selected = paths.find((path) => path.kind === kind) ?? paths[0] ?? null;
  const showTable = Boolean(report?.ran && paths.length > 0 && !measuring);
  const headline = measuring
    ? "Measuring a private book…"
    : error && !report
      ? error
      : report
        ? describeReport(report)
        : "Reading the latency report…";
  const note = error && report ? error : describeProbe(measuring ? null : report);
  const bars = selected ? barPercents(selected.buckets) : [];

  return (
    <section className="latency" aria-label="Latency" aria-busy={measuring}>
      <div className="latency-title">
        <h2>Latency</h2>
        <p>{headline}</p>
        <button type="button" className="measure" onClick={onMeasure} disabled={measuring}>
          {measuring ? "Measuring" : "Measure"}
        </button>
      </div>
      <div className="latency-table">
        {showTable ? (
          <table>
            <thead>
              <tr>
                <th>Path</th>
                <th>p50</th>
                <th>p99</th>
                <th>p99.9</th>
                <th>Throughput</th>
              </tr>
            </thead>
            <tbody>
              {paths.map((path) => (
                <tr key={path.kind} className={path.kind === selected?.kind ? "here" : path.ok ? undefined : "fault"}>
                  <td>
                    <button type="button" aria-pressed={path.kind === selected?.kind} onClick={() => setKind(path.kind)}>
                      {pathTitle(path.kind)}
                    </button>
                  </td>
                  <td>{formatNanos(path.p50Nanos)}</td>
                  <td>{formatNanos(path.p99Nanos)}</td>
                  <td>{formatNanos(path.p999Nanos)}</td>
                  <td>{formatThroughput(path.throughput)}</td>
                </tr>
              ))}
            </tbody>
          </table>
        ) : (
          <p className="latency-empty">{measuring ? "The private book is in the probe." : "Nothing has been measured."}</p>
        )}
      </div>
      <div className="latency-side">
        {showTable && selected ? (
          <>
            <p>{pathDetail(selected.kind)}</p>
            <div className="latency-bars" aria-hidden="true">
              {selected.buckets.map((bucket, index) => (
                <i key={`${bucket.lowerNanos}-${bucket.count}`} style={{ height: `${bars[index]}%` }} title={bucketLabel(bucket)} />
              ))}
            </div>
          </>
        ) : null}
        <p className={report && !report.ok && report.ran ? "latency-bad" : "latency-note"}>{note}</p>
      </div>
    </section>
  );
}
