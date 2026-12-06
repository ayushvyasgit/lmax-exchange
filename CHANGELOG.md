# Changelog

All notable changes to this project are documented in this file.

The format is based on Keep a Changelog. The project will use semantic versioning once it has a numbered release.

## [Unreleased]

### Added

- Repository scaffold, MIT license, and GitHub Actions CI that builds and tests the Java backend and the React frontend.
- Domain model for tick prices, orders, trades, depth, and execution reports. Prices parse as integer ticks and reject off-tick or non-decimal input.
