import { useEffect, useState } from "react";
import { httpClient, type ExchangeApi } from "./api/client";
import { ExecBanner } from "./components/ExecBanner";
import { OrderBook } from "./components/OrderBook";
import { OrderTicket, type TicketValue } from "./components/OrderTicket";
import { TradeTape } from "./components/TradeTape";
import { WorkingOrders } from "./components/WorkingOrders";
import { sampleLiquidity } from "./lib/seed";
import type { Instrument, PlaceOrderRequest, PlaceOrderResponse, Side } from "./types";
import { useMarket } from "./useMarket";

const EMPTY_TICKET: TicketValue = {
  side: "BUY",
  type: "LIMIT",
  timeInForce: "GTC",
  price: "",
  quantity: "1",
};

let orderNonce = 0;

function nextClientOrderId(): string {
  orderNonce += 1;
  return `ui-${Date.now().toString(36)}-${orderNonce}`;
}

export function App({ client = httpClient, pollMs = 700 }: { client?: ExchangeApi; pollMs?: number }) {
  const [instruments, setInstruments] = useState<Instrument[]>([]);
  const [symbol, setSymbol] = useState("BTC-USD");
  const [loadError, setLoadError] = useState<string | null>(null);
  const [ticket, setTicket] = useState<TicketValue>(EMPTY_TICKET);
  const [busy, setBusy] = useState(false);
  const [cancelId, setCancelId] = useState<number | null>(null);
  const [result, setResult] = useState<PlaceOrderResponse | null>(null);
  const [formError, setFormError] = useState<string | null>(null);
  const { book, trades, orders, health, reload } = useMarket(client, symbol, pollMs);

  useEffect(() => {
    let cancelled = false;
    client
      .instruments()
      .then((list) => {
        if (cancelled) {
          return;
        }
        setInstruments(list);
        setSymbol((current) => (list.some((item) => item.symbol === current) ? current : (list[0]?.symbol ?? current)));
      })
      .catch((error: unknown) => {
        if (!cancelled) {
          setLoadError(error instanceof Error ? error.message : "Could not load instruments");
        }
      });
    return () => {
      cancelled = true;
    };
  }, [client]);

  const instrument = instruments.find((item) => item.symbol === symbol) ?? null;

  function chooseSymbol(next: string) {
    setSymbol(next);
    setTicket((current) => ({ ...current, price: "" }));
    setResult(null);
    setFormError(null);
  }

  function selectPrice(side: Side, price: string) {
    setTicket((current) => ({ ...current, side, type: "LIMIT", price }));
  }

  async function submit(order: PlaceOrderRequest) {
    setBusy(true);
    setFormError(null);
    try {
      const placed = await client.place({ ...order, clientOrderId: nextClientOrderId() });
      setResult(placed);
      await reload();
    } catch (error) {
      setFormError(error instanceof Error ? error.message : "Order failed");
    } finally {
      setBusy(false);
    }
  }

  async function seed() {
    if (!instrument) {
      return;
    }
    setBusy(true);
    setFormError(null);
    try {
      for (const order of sampleLiquidity(instrument.symbol, Date.now())) {
        await client.place(order);
      }
      setResult(null);
      await reload();
    } catch (error) {
      setFormError(error instanceof Error ? error.message : "Could not seed the book");
    } finally {
      setBusy(false);
    }
  }

  async function cancel(id: number) {
    setCancelId(id);
    setFormError(null);
    try {
      await client.cancel(id);
      await reload();
    } catch (error) {
      setFormError(error instanceof Error ? error.message : "Cancel failed");
    } finally {
      setCancelId(null);
    }
  }

  if (!instrument) {
    return (
      <main className="boot">
        <h1>
          LMAX <span>Exchange</span>
        </h1>
        <p>{loadError ?? "Opening the pit…"}</p>
      </main>
    );
  }

  return (
    <div className="pit">
      <header className="rail">
        <div className="brand">
          <h1>
            LMAX <span>Exchange</span>
          </h1>
          <p>In-memory price-time book</p>
        </div>
        <nav className="symbols" aria-label="Symbols">
          {instruments.map((item) => (
            <button
              key={item.symbol}
              type="button"
              aria-pressed={item.symbol === symbol}
              onClick={() => chooseSymbol(item.symbol)}
            >
              <strong>{item.symbol}</strong>
              <small>{item.description}</small>
            </button>
          ))}
        </nav>
        <div className="rail-meta">
          <button type="button" className="seed" onClick={() => void seed()} disabled={busy}>
            Sample liquidity
          </button>
          <span className={health === "up" ? "pulse up" : "pulse down"} role="status">
            {health === "up" ? "Engine live" : "Engine down"}
          </span>
        </div>
      </header>

      <div className="workspace">
        <section className="panel ticket">
          <OrderTicket instrument={instrument} value={ticket} busy={busy} onChange={setTicket} onSubmit={(order) => void submit(order)} />
          <ExecBanner result={result} error={formError} />
        </section>
        <section className="panel book">
          <OrderBook depth={book} priceScale={instrument.priceScale} onSelectPrice={selectPrice} />
        </section>
        <section className="panel tape">
          <TradeTape trades={trades} />
        </section>
        <section className="panel blotter">
          <WorkingOrders orders={orders} busyId={cancelId} onCancel={(id) => void cancel(id)} />
        </section>
      </div>
    </div>
  );
}
