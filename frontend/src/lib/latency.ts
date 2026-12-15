import type { LatencyBucket, LatencyReport, PathKind, PathReport } from "../types";

/** The button asks for this many measured iterations. The server caps the count. */
export const PROBE_ITERATIONS = 200;
export const PROBE_WARMUP = 20;

const PATH_ORDER: PathKind[] = ["MATCH", "READ", "REST", "TAKE", "CANCEL"];

export function formatNanos(nanos: number): string {
  if (!Number.isFinite(nanos) || nanos < 0) {
    return "—";
  }
  if (nanos < 1_000) {
    return `${Math.round(nanos)} ns`;
  }
  if (nanos < 1_000_000) {
    const micros = nanos / 1_000;
    return `${micros.toFixed(micros < 10 ? 2 : 1)} µs`;
  }
  if (nanos < 1_000_000_000) {
    return `${(nanos / 1_000_000).toFixed(2)} ms`;
  }
  return `${(nanos / 1_000_000_000).toFixed(2)} s`;
}

export function formatThroughput(ops: number): string {
  if (!Number.isFinite(ops) || ops < 0) {
    return "—";
  }
  const text = String(Math.round(ops)).replace(/\B(?=(\d{3})+(?!\d))/g, ",");
  return `${text} ops/s`;
}

export function pathTitle(kind: PathKind): string {
  switch (kind) {
    case "MATCH":
      return "Match";
    case "READ":
      return "Read";
    case "REST":
      return "Rest";
    case "TAKE":
      return "Take";
    case "CANCEL":
      return "Cancel";
  }
}

export function pathDetail(kind: PathKind): string {
  switch (kind) {
    case "MATCH":
      return "One-level take on the engine. The ring is not on this path.";
    case "READ":
      return "Depth through the ring. The journal does not store a read.";
    case "REST":
      return "A resting limit through the journal, the replica, and the match.";
    case "TAKE":
      return "A one-level take through that same path. The output copy is included. Encoding is not.";
    case "CANCEL":
      return "A cancel through that same path.";
  }
}

export function orderedPaths(report: LatencyReport): PathReport[] {
  return [...report.paths].sort((left, right) => PATH_ORDER.indexOf(left.kind) - PATH_ORDER.indexOf(right.kind));
}

export function describeReport(report: LatencyReport): string {
  if (report.running) {
    return "Measuring a private book…";
  }
  if (!report.ran) {
    return "No report yet.";
  }
  if (!report.ok) {
    return report.fault ?? "The probe failed.";
  }
  const take = report.paths.find((path) => path.kind === "TAKE");
  if (!take) {
    return `${report.symbol} · ${report.iterations} samples`;
  }
  return `${report.symbol} · take p99 ${formatNanos(take.p99Nanos)} · ${formatThroughput(take.throughput)}`;
}

export function describeProbe(report: LatencyReport | null): string {
  if (!report || !report.ran || report.running) {
    return "Measure times a private book. The live orders stay where they are, and the engine does not read the clock.";
  }
  if (!report.ok) {
    return "The private book did not do what the probe asked. The live book was not changed.";
  }
  const take = report.paths.find((path) => path.kind === "TAKE");
  const match = report.paths.find((path) => path.kind === "MATCH");
  if (!take || !match) {
    return "The report has no take to set beside the direct match.";
  }
  return `Take p50 ${formatNanos(take.p50Nanos)} beside a direct match p50 of ${formatNanos(match.p50Nanos)}. Samples are the caller's round trip.`;
}

/** Bar heights as a percent of the busiest bucket. Empty counts stay at zero. */
export function barPercents(buckets: LatencyBucket[]): number[] {
  let max = 0;
  for (const bucket of buckets) {
    if (bucket.count > max) {
      max = bucket.count;
    }
  }
  if (max <= 0) {
    return buckets.map(() => 0);
  }
  return buckets.map((bucket) => (bucket.count <= 0 ? 0 : Math.max(4, Math.round((bucket.count / max) * 100))));
}

export function bucketLabel(bucket: LatencyBucket): string {
  return `${formatNanos(bucket.lowerNanos)} – ${formatNanos(bucket.upperNanos)} · ${bucket.count}`;
}
