# Changelog

All notable changes to this project are documented in this file.

The format is based on Keep a Changelog. The project will use semantic versioning once it has a numbered release.

## [Unreleased]

### Added

- Repository scaffold, MIT license, and GitHub Actions CI that builds and tests the Java backend and the React frontend.
- Domain model for tick prices, orders, trades, depth, and execution reports. Prices parse as integer ticks and reject off-tick or non-decimal input.
- Price-time priority matching engine for limit, market, IOC, and fill-or-kill orders. Trades print at the resting price, and the same command stream replays to the same ids. Ingress is a single business-logic thread.
- REST API for order entry, cancel, depth, and the trade tape. Prices travel as decimal strings. The HTTP threads hand every command to the single business-logic thread.
- Trading screen with an order ticket, a polled order book and trade tape, and a working-order blotter. Clicking a price prepares the opposite side of the ticket. Sample liquidity rests a non-crossing ladder, including the gold tick.
- Architecture note for the day-1 book and the disruptor seam that replaces the business-logic thread. A JMH harness times a one-level take; a latency report is still open.
