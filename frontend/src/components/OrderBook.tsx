import type { CSSProperties } from "react";
import type { Depth, Side } from "../types";
import { presentBook, type LadderRow } from "../lib/book";
import { formatQuantity } from "../lib/price";

export function OrderBook({
  depth,
  priceScale,
  onSelectPrice,
}: {
  depth: Depth | null;
  priceScale: number;
  onSelectPrice: (side: Side, price: string) => void;
}) {
  const ladder = depth ? presentBook(depth, priceScale) : null;
  const empty = !ladder || (ladder.asks.length === 0 && ladder.bids.length === 0);

  return (
    <section className="book-view" aria-label="Order book">
      <header className="panel-head book-head">
        <div>
          <h2>Order book</h2>
          <p>{depth ? `${depth.symbol} · seq ${depth.sequence}` : "Waiting for the book"}</p>
        </div>
        <div className="spread-readout">
          <span>Spread</span>
          <strong>{ladder?.spread ?? "—"}</strong>
          <span>Mid {ladder?.mid ?? "—"}</span>
        </div>
      </header>
      <div className="ladder-cols" aria-hidden="true">
        <span>Price</span>
        <span>Size</span>
        <span>Cum</span>
      </div>
      <div className="ladder">
        {empty ? <p className="empty">Book is empty. Rest a limit, or load sample liquidity.</p> : null}
        {ladder?.asks.map((row) => (
          <LevelButton key={`ask-${row.price}`} row={row} tone="ask" onClick={() => onSelectPrice("BUY", row.price)} />
        ))}
        {!empty ? <div className="spread-line">Best ask above · best bid below</div> : null}
        {ladder?.bids.map((row) => (
          <LevelButton key={`bid-${row.price}`} row={row} tone="bid" onClick={() => onSelectPrice("SELL", row.price)} />
        ))}
      </div>
    </section>
  );
}

function LevelButton({ row, tone, onClick }: { row: LadderRow; tone: "bid" | "ask"; onClick: () => void }) {
  const action = tone === "ask" ? "Lift" : "Hit";
  const style = { "--depth": `${Math.max(8, Math.round(row.depth * 100))}%` } as CSSProperties;
  return (
    <button type="button" className={`level ${tone}`} style={style} aria-label={`${action} ${row.price}`} onClick={onClick}>
      <span className="px">{row.price}</span>
      <span className="qty">{formatQuantity(row.quantity)}</span>
      <span className="cum">{formatQuantity(row.cumulative)}</span>
    </button>
  );
}
