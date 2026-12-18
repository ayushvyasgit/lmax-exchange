import type { Order } from "../types";
import { preventionLabel, preventedQuantity } from "../lib/prevention";
import { formatQuantity } from "../lib/price";

export function WorkingOrders({
  orders,
  account,
  busyId,
  onCancel,
}: {
  orders: Order[];
  account: string;
  busyId: number | null;
  onCancel: (id: number) => void;
}) {
  return (
    <section className="blotter-view" aria-label="Working orders">
      <header className="panel-head">
        <h2>Working orders</h2>
        <p>{orders.length === 0 ? `Nothing resting for ${account}` : `${orders.length} live`}</p>
      </header>
      {orders.length === 0 ? (
        <p className="empty">No working orders. A resting limit shows up here.</p>
      ) : (
        <div className="table-wrap">
          <table>
            <thead>
              <tr>
                <th>Id</th>
                <th>Side</th>
                <th>Price</th>
                <th>Qty</th>
                <th>Filled</th>
                <th>Open</th>
                <th>Prevented</th>
                <th>Mode</th>
                <th>Status</th>
                <th />
              </tr>
            </thead>
            <tbody>
              {orders.map((order) => (
                <tr key={order.id}>
                  <td>{order.id}</td>
                  <td className={order.side === "BUY" ? "buy" : "sell"}>{order.side}</td>
                  <td>{order.price ?? "MKT"}</td>
                  <td>{formatQuantity(order.quantity)}</td>
                  <td>{formatQuantity(order.executedQuantity)}</td>
                  <td>{formatQuantity(order.leavesQuantity)}</td>
                  <td>{formatQuantity(preventedQuantity(order))}</td>
                  <td>{preventionLabel(order.prevention)}</td>
                  <td>{order.status}</td>
                  <td>
                    <button type="button" onClick={() => onCancel(order.id)} disabled={busyId === order.id}>
                      {busyId === order.id ? "Cancelling…" : "Cancel"}
                    </button>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
    </section>
  );
}
