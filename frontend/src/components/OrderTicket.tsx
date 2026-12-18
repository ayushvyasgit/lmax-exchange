import { useEffect, useState, type FormEvent } from "react";
import type { Account, Instrument, OrderType, PlaceOrderRequest, SelfTradeMode, Side, TimeInForce } from "../types";
import { PREVENTION_MODES, preventionDetail } from "../lib/prevention";
import { formatTicks } from "../lib/price";
import { hasErrors, validateTicket, type TicketErrors } from "../lib/validate";

export interface TicketValue {
  side: Side;
  type: OrderType;
  timeInForce: TimeInForce;
  prevention: SelfTradeMode;
  price: string;
  quantity: string;
}

export function OrderTicket({
  instrument,
  value,
  busy,
  accounts,
  account,
  onAccount,
  onChange,
  onSubmit,
}: {
  instrument: Instrument;
  value: TicketValue;
  busy: boolean;
  accounts?: Account[];
  account?: string;
  onAccount?: (accountId: string) => void;
  onChange: (next: TicketValue) => void;
  onSubmit: (order: PlaceOrderRequest) => void;
}) {
  const [errors, setErrors] = useState<TicketErrors>({});

  useEffect(() => {
    setErrors({});
  }, [value]);

  function patch(partial: Partial<TicketValue>) {
    onChange({ ...value, ...partial });
  }

  function submit(event: FormEvent) {
    event.preventDefault();
    const next = validateTicket({
      type: value.type,
      price: value.price,
      quantity: value.quantity,
      priceScale: instrument.priceScale,
      tickSize: instrument.tickSize,
      lotSize: instrument.lotSize,
    });
    setErrors(next);
    if (hasErrors(next)) {
      return;
    }
    const order: PlaceOrderRequest = {
      symbol: instrument.symbol,
      side: value.side,
      type: value.type,
      timeInForce: value.timeInForce,
      prevention: value.prevention,
      quantity: Number(value.quantity.trim()),
    };
    if (value.type === "LIMIT") {
      order.price = value.price.trim();
    }
    if (account) {
      order.accountId = account;
    }
    onSubmit(order);
  }

  const action = value.side === "BUY" ? "Buy" : "Sell";

  return (
    <form className="ticket-form" onSubmit={submit}>
      <header className="panel-head">
        <h2>Order ticket</h2>
        <p>
          {instrument.description}. Tick {formatTicks(instrument.tickSize, instrument.priceScale)}, lot{" "}
          {instrument.lotSize}.
        </p>
      </header>

      <div className="segment" role="group" aria-label="Side">
        {(["BUY", "SELL"] as const).map((side) => (
          <button
            key={side}
            type="button"
            className={value.side === side ? `on ${side.toLowerCase()}` : side.toLowerCase()}
            aria-pressed={value.side === side}
            onClick={() => patch({ side })}
          >
            {side === "BUY" ? "Buy" : "Sell"}
          </button>
        ))}
      </div>

      <div className="segment" role="group" aria-label="Order type">
        {(["LIMIT", "MARKET"] as const).map((type) => (
          <button
            key={type}
            type="button"
            className={value.type === type ? "on" : ""}
            aria-pressed={value.type === type}
            onClick={() => patch({ type })}
          >
            {type === "LIMIT" ? "Limit" : "Market"}
          </button>
        ))}
      </div>

      <label className="field">
        <span>Price</span>
        <input
          inputMode="decimal"
          value={value.price}
          disabled={value.type === "MARKET" || busy}
          placeholder={value.type === "MARKET" ? "Market" : "0.00"}
          aria-invalid={Boolean(errors.price)}
          onChange={(event) => patch({ price: event.target.value })}
        />
        {errors.price ? <small>{errors.price}</small> : null}
      </label>

      <label className="field">
        <span>Quantity</span>
        <input
          inputMode="numeric"
          value={value.quantity}
          disabled={busy}
          aria-invalid={Boolean(errors.quantity)}
          onChange={(event) => patch({ quantity: event.target.value })}
        />
        {errors.quantity ? <small>{errors.quantity}</small> : null}
      </label>

      {accounts && accounts.length > 0 ? (
        <label className="field">
          <span>Account</span>
          <select
            aria-label="Account"
            value={account}
            disabled={busy}
            onChange={(event) => onAccount?.(event.target.value)}
          >
            {accounts.map((item) => (
              <option key={item.id} value={item.id}>
                {item.name}
              </option>
            ))}
          </select>
        </label>
      ) : null}

      <label className="field">
        <span>Self-trade prevention</span>
        <select
          aria-label="Self-trade prevention"
          value={value.prevention}
          disabled={busy}
          onChange={(event) => patch({ prevention: event.target.value as SelfTradeMode })}
        >
          {PREVENTION_MODES.map((item) => (
            <option key={item.mode} value={item.mode}>
              {item.label}
            </option>
          ))}
        </select>
        <small>{preventionDetail(value.prevention)}</small>
      </label>

      <label className="field">
        <span>Time in force</span>
        <select
          value={value.timeInForce}
          disabled={busy}
          onChange={(event) => patch({ timeInForce: event.target.value as TimeInForce })}
        >
          <option value="GTC">Good till cancel</option>
          <option value="IOC">Immediate or cancel</option>
          <option value="FOK">Fill or kill</option>
        </select>
      </label>

      <button className={`submit ${value.side.toLowerCase()}`} type="submit" disabled={busy}>
        {busy ? "Sending…" : `${action} ${instrument.symbol}`}
      </button>
    </form>
  );
}
