import type { Position } from "../types";
import { formatQuantity } from "../lib/price";

export function Positions({ positions, account }: { positions: Position[]; account: string }) {
  return (
    <section className="blotter-view" aria-label="Positions">
      <header className="panel-head">
        <h2>Positions</h2>
        <p>{account}</p>
      </header>
      {positions.length === 0 ? (
        <p className="empty">Flat. A fill on this account shows up here.</p>
      ) : (
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Symbol</th>
                <th>Exposure</th>
                <th>Net</th>
                <th>Average</th>
                <th>Realized</th>
                <th>Unrealized</th>
              </tr>
            </thead>
            <tbody>
              {positions.map((position) => (
                <tr key={position.symbol}>
                  <td>{position.symbol}</td>
                  <td className={tone(position.exposure)}>{position.exposure}</td>
                  <td>{formatQuantity(position.netQuantity)}</td>
                  <td>{position.averagePrice ?? "—"}</td>
                  <td className={pnlTone(position.realizedPnl)}>{position.realizedPnl}</td>
                  <td className={pnlTone(position.unrealizedPnl)}>{position.unrealizedPnl ?? "—"}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}

function tone(exposure: Position["exposure"]): string {
  if (exposure === "LONG") return "buy";
  if (exposure === "SHORT") return "sell";
  return "";
}

function pnlTone(value: string | null): string {
  if (!value || value === "0" || value === "0.00" || /^0\.0+$/.test(value)) {
    return "";
  }
  return value.startsWith("-") ? "sell" : "buy";
}
