# LMAX Exchange

A small LMAX-style trading system: a single-threaded in-memory matching engine, a REST order-entry API, and a web trading screen. The engine is deterministic. The same orders, replayed in the same order, produce the same trades and ids. Clocks never enter the match.

This is a learning system. It has no authentication, and the book lives in memory until the journal lands.

## Roadmap

### Foundation

- [x] Repository scaffold, license, and CI for the backend and the frontend
- [x] Domain model for instruments, orders, trades, and prices
- [x] Single-threaded price-time priority matching engine
- [ ] REST order entry, cancel, depth, and trade tape
- [ ] Web order ticket and live order book

### Ingress and egress

- [ ] Input disruptor ring buffer receiving orders
- [ ] Journaling stage
- [ ] Replication stage
- [ ] Unmarshalling stage
- [ ] Output disruptor
- [ ] Marshalling and publishing of execution reports and market data

### Event sourcing

- [ ] Append-only journal and deterministic replay
- [ ] Snapshots and recovery
- [ ] Admin view for journal replay and snapshots

### Trading UI

- [ ] WebSocket market-data feed
- [ ] Live order book driven by the WebSocket feed
- [ ] Live trade tape
- [ ] My orders and positions
- [ ] Execution report stream

### Performance

- [ ] JMH benchmarks for the matching path
- [ ] Latency and throughput report
- [ ] Latency and throughput dashboard

## Layout

```
backend/    Java 21, Gradle, JUnit 5. The matching engine and HTTP API.
frontend/   TypeScript, React, Vite. The trading screen.
```

Orders are serialized onto one business-logic thread. That thread is the stand-in for the input disruptor: callers block on a single-thread executor, and the book itself has no locks.

## Run the tests

```bash
cd backend && ./gradlew test
cd frontend && npm ci && npm test
```

Continuous integration runs both suites on every push and pull request.

## Instruments

| Symbol  | Quote | Tick        |
|---------|-------|-------------|
| BTC-USD | USD   | 0.01        |
| ETH-USD | USD   | 0.01        |
| XAU-USD | USD   | 0.10        |

Prices are integer ticks so the match never uses floating point. A BTC price of `65000.00` is `6500000` ticks at scale 2.

## Matching

The book is price-time priority. A better price stands in front of a worse one, and at the same price the earlier order is filled first. A trade prints at the resting order's price. Good-till-cancel limits rest. IOC and market orders take what is available and expire the rest, or reject when nothing crosses. A fill-or-kill order fills entirely or not at all, and a rejected one does not print.

Commands enter through one business-logic thread. That thread is the stand-in for the input disruptor. The book has no locks, and it does not read the clock.
