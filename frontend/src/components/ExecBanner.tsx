import type { PlaceOrderResponse } from "../types";
import { describeExecution } from "../lib/report";

export function ExecBanner({ result, error }: { result: PlaceOrderResponse | null; error: string | null }) {
  if (!result && !error) {
    return <p className="banner quiet">Send an order to see the execution report.</p>;
  }
  const rejected = result?.order.status === "REJECTED";
  const tone = error || rejected ? "bad" : "good";
  return (
    <p className={`banner ${tone}`} role="status">
      {error ?? (result ? describeExecution(result) : "")}
    </p>
  );
}
