import { useEffect, useState } from "react";
import { httpClient, type ExchangeApi } from "./api/client";
import { browserMarket, type MarketConnect } from "./api/stream";
import { ExecBanner } from "./components/ExecBanner";
import { Executions } from "./components/Executions";
import { IngressStrip } from "./components/IngressStrip";
import { OutputStrip } from "./components/OutputStrip";
import { JournalStrip } from "./components/JournalStrip";
import { ReplicaStrip } from "./components/ReplicaStrip";
import { DurableStrip } from "./components/DurableStrip";
import { LatencyStrip } from "./components/LatencyStrip";
import { SnapshotStrip } from "./components/SnapshotStrip";
import { OrderBook } from "./components/OrderBook";
import { OrderTicket, type TicketValue } from "./components/OrderTicket";
import { Positions } from "./components/Positions";
import { TradeTape } from "./components/TradeTape";
import { WorkingOrders } from "./components/WorkingOrders";
import { sampleLiquidity } from "./lib/seed";
import type { Account, Instrument, PlaceOrderRequest, PlaceOrderResponse, Side } from "./types";
import { useIngress } from "./useIngress";
import { useOutput } from "./useOutput";
import { useJournal } from "./useJournal";
import { useDurability } from "./useDurability";
import { useLatency } from "./useLatency";
import { useSnapshots } from "./useSnapshots";
import { useMarket } from "./useMarket";
import { useReplica } from "./useReplica";
import { useUnmarshal } from "./useUnmarshal";

const EMPTY_TICKET: TicketValue = {
  side: "BUY",
  type: "LIMIT",
  timeInForce: "GTC",
  prevention: "ALLOW",
  price: "",
  quantity: "1",
};

const FALLBACK_ACCOUNTS: Account[] = [
  { id: "DESK", name: "Desk" },
  { id: "TAKER", name: "Taker" },
];

let orderNonce = 0;

function nextClientOrderId(): string {
  orderNonce += 1;
  return `ui-${Date.now().toString(36)}-${orderNonce}`;
}

export function App({
  client = httpClient,
  pollMs = 700,
  market,
}: {
  client?: ExchangeApi;
  pollMs?: number;
  market?: MarketConnect | null;
}) {
  const feed = market === undefined ? (client === httpClient ? browserMarket : null) : market;
  const [instruments, setInstruments] = useState<Instrument[]>([]);
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [account, setAccount] = useState("TAKER");
  const [symbol, setSymbol] = useState("BTC-USD");
  const [loadError, setLoadError] = useState<string | null>(null);
  const [ticket, setTicket] = useState<TicketValue>(EMPTY_TICKET);
  const [busy, setBusy] = useState(false);
  const [cancelId, setCancelId] = useState<number | null>(null);
  const [result, setResult] = useState<PlaceOrderResponse | null>(null);
  const [formError, setFormError] = useState<string | null>(null);
  const instrument = instruments.find((item) => item.symbol === symbol) ?? null;
  const ingress = useIngress(client, pollMs > 0 ? Math.min(pollMs, 500) : 0);
  const output = useOutput(client, pollMs > 0 ? Math.min(pollMs, 500) : 0);
  const journal = useJournal(client, pollMs > 0 ? Math.min(pollMs, 500) : 0);
  const snapshots = useSnapshots(client, pollMs > 0 ? Math.min(pollMs, 500) : 0);
  const durable = useDurability(client, pollMs > 0 ? Math.min(pollMs, 500) : 0);
  const latency = useLatency(client, pollMs > 0 ? Math.min(pollMs, 500) : 0);
  const replica = useReplica(client, pollMs > 0 ? Math.min(pollMs, 500) : 0);
  const decoded = useUnmarshal(client, pollMs > 0 ? Math.min(pollMs, 500) : 0);
  const { book, trades, orders, positions, reports, health, reload } = useMarket(
    client,
    symbol,
    pollMs,
    account,
    feed,
    instrument?.priceScale ?? 2,
  );

  useEffect(() => {
    let cancelled = false;
    Promise.all([
      client.instruments(),
      client.accounts().catch(() => FALLBACK_ACCOUNTS),
    ])
      .then(([list, loaded]) => {
        if (cancelled) {
          return;
        }
        setInstruments(list);
        setAccounts(loaded.length > 0 ? loaded : FALLBACK_ACCOUNTS);
        setSymbol((current) => (list.some((item) => item.symbol === current) ? current : (list[0]?.symbol ?? current)));
        setAccount((current) => (loaded.some((item) => item.id === current) ? current : (loaded[0]?.id ?? current)));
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

  const shownReports = reports.length > 0 ? reports : (result?.reports ?? []);
  const feedLabel = feed ? (health === "up" ? "Feed live" : "Feed down") : health === "up" ? "Engine live" : "Engine down";

  return (
    <div className="pit">
      <header className="rail">
        <div className="brand">
          <h1>
            LMAX <span>Exchange</span>
          </h1>
          <p>Marshalled off the book</p>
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
          <button type="button" className="seed" title="Rests a ladder on DESK" onClick={() => void seed()} disabled={busy}>
            Sample liquidity
          </button>
          <span className={health === "up" ? "pulse up" : "pulse down"} role="status">
            {feedLabel}
          </span>
        </div>
      </header>
      <IngressStrip status={ingress.status} error={ingress.error} />
      <OutputStrip status={output.status} error={output.error} />
      <JournalStrip
        snapshot={journal.snapshot}
        error={journal.error}
        replay={journal.replay}
        replayError={journal.replayError}
        replaying={journal.replaying}
        symbol={symbol}
        onReplay={() => void journal.replayNow()}
      />
      <SnapshotStrip
        catalog={snapshots.catalog}
        error={snapshots.error}
        selectedId={snapshots.selectedId}
        detail={snapshots.detail}
        detailError={snapshots.detailError}
        symbol={symbol}
        appended={journal.snapshot?.appended ?? null}
        taking={snapshots.taking}
        checking={snapshots.checking}
        check={snapshots.check}
        checkError={snapshots.checkError}
        onSelect={snapshots.select}
        onTake={() => void snapshots.take()}
        onCheck={() => void snapshots.checkNow()}
      />
      <DurableStrip status={durable.status} error={durable.error} />
      <ReplicaStrip
        status={replica.status}
        error={replica.error ?? decoded.error}
        journal={journal.snapshot?.entries ?? []}
        decoded={decoded.status}
      />
      <LatencyStrip
        report={latency.report}
        error={latency.error}
        measuring={latency.measuring || Boolean(latency.report?.running)}
        onMeasure={() => void latency.measure(symbol)}
      />

      <div className="workspace">
        <section className="panel ticket">
          <OrderTicket
            instrument={instrument}
            value={ticket}
            busy={busy}
            accounts={accounts}
            account={account}
            onAccount={setAccount}
            onChange={setTicket}
            onSubmit={(order) => void submit(order)}
          />
          <ExecBanner result={result} error={formError} />
        </section>
        <section className="panel book">
          <OrderBook depth={book} priceScale={instrument.priceScale} onSelectPrice={selectPrice} />
        </section>
        <section className="panel tape">
          <TradeTape trades={trades} />
        </section>
        <section className="panel blotter">
          <WorkingOrders orders={orders} account={account} busyId={cancelId} onCancel={(id) => void cancel(id)} />
        </section>
        <section className="panel positions">
          <Positions positions={positions} account={account} />
        </section>
        <section className="panel execs">
          <Executions reports={shownReports} />
        </section>
      </div>
    </div>
  );
}
