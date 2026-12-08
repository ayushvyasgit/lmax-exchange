import { countSlots, describeCursors, describeLastOrder, describeProcessor, downsampleOccupancy } from "../lib/ring";
import type { IngressStatus } from "../types";

const METER_BUCKETS = 64;

export function IngressStrip({ status, error }: { status: IngressStatus | null; error: string | null }) {
  const headline = error && !status ? error : status ? describeProcessor(status) : "Reading the ring…";
  const cells = status ? downsampleOccupancy(status.occupancy, METER_BUCKETS) : [];
  const counts = status ? countSlots(status.occupancy) : null;

  return (
    <section className="ingress" aria-label="Input ring">
      <div className="ingress-title">
        <h2>Input ring</h2>
        <p>{headline}</p>
      </div>
      <div className="ingress-meter-wrap">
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
            <p className="ingress-cursors">{describeCursors(status)}</p>
          </>
        ) : (
          <p className="ingress-cursors">The meter appears once the cursors are read.</p>
        )}
      </div>
      <div className="ingress-side">
        {status ? (
          <>
            <p className="ingress-counts">
              <span>
                Enters <strong>{status.entered}</strong>
              </span>
              <span>
                Cancels <strong>{status.cancelled}</strong>
              </span>
              <span>
                Reads <strong>{status.applied}</strong>
              </span>
              <span>
                Faults <strong>{status.failed}</strong>
              </span>
              <span>
                Parks <strong>{status.backpressure}</strong>
              </span>
            </p>
            <p className="ingress-last">{describeLastOrder(status)}</p>
          </>
        ) : null}
        {error && status ? <p className="ingress-error">{error}</p> : null}
      </div>
    </section>
  );
}
