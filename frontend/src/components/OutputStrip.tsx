import { countSlots, describeCursors, downsampleOccupancy } from "../lib/ring";
import { describeMarshaller, describePublication } from "../lib/output";
import type { OutputStatus } from "../types";

const METER_BUCKETS = 64;

export function OutputStrip({ status, error }: { status: OutputStatus | null; error: string | null }) {
  const headline = error && !status ? error : status ? describeMarshaller(status) : "Reading the output ring…";
  const cells = status ? downsampleOccupancy(status.occupancy, METER_BUCKETS) : [];
  const counts = status ? countSlots(status.occupancy) : null;

  return (
    <section className="output" aria-label="Output ring">
      <div className="output-title">
        <h2>Output ring</h2>
        <p>{headline}</p>
      </div>
      <div className="output-meter-wrap">
        {status && counts ? (
          <>
            <div
              className="ring-meter"
              aria-hidden="true"
              title={`${counts.published} published, ${counts.claimed} claimed, ${counts.free} free`}
            >
              {cells.map((state, index) => (
                <span key={index} className={state} />
              ))}
            </div>
            <p className="output-cursors">{describeCursors(status)}</p>
          </>
        ) : (
          <p className="output-cursors">The meter appears once the cursors are read.</p>
        )}
      </div>
      <div className="output-side">
        {status ? (
          <>
            <p className="output-counts">
              <span>
                Markets <strong>{status.markets}</strong>
              </span>
              <span>
                Snapshots <strong>{status.snapshots}</strong>
              </span>
              <span>
                Unsubscribes <strong>{status.unsubscribes}</strong>
              </span>
              <span>
                Messages <strong>{status.messages}</strong>
              </span>
              <span>
                Faults <strong>{status.faults}</strong>
              </span>
              <span>
                Parks <strong>{status.backpressure}</strong>
              </span>
            </p>
            <p className="output-last">{describePublication(status)}</p>
          </>
        ) : null}
        {error && status ? <p className="output-error">{error}</p> : null}
      </div>
    </section>
  );
}
