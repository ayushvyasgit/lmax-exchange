import type { Trade } from "../types";
import { formatQuantity } from "../lib/price";

export function TradeTape({ trades }: { trades: Trade[] }) {
  return (
    <section className="tape" aria-label="Trade tape">
      <header className="panel-head">
        <h2>Tape</h2>
        <p>Newest print first. Price is the resting order.</p>
      </header>
      {trades.length === 0 ? <p className="empty">No prints yet.</p> : null}
      <ol>
        {trades.map((trade) => (
          <li key={trade.tradeId} className={trade.aggressorSide === "BUY" ? "buy" : "sell"}>
            <span className="px">{trade.price}</span>
            <span className="qty">{formatQuantity(trade.quantity)}</span>
            <span className="meta">{trade.aggressorSide === "BUY" ? "Lifted" : "Hit"} · #{trade.tradeId}</span>
          </li>
        ))}
      </ol>
    </section>
  );
}
