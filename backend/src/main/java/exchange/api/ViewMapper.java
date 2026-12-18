package exchange.api;

import exchange.api.dto.AccountDto;
import exchange.api.dto.DecodedCommandDto;
import exchange.api.dto.DepthDto;
import exchange.api.dto.DurableDto;
import exchange.api.dto.DurableEntryDto;
import exchange.api.dto.ExecutionReportDto;
import exchange.api.dto.InstrumentDto;
import exchange.api.dto.JournalDto;
import exchange.api.dto.JournalEntryDto;
import exchange.api.dto.OrderDto;
import exchange.api.dto.OrdersDto;
import exchange.api.dto.PlaceOrderResponse;
import exchange.api.dto.PositionDto;
import exchange.api.dto.ReplicaEntryDto;
import exchange.api.dto.ReplayDto;
import exchange.api.dto.ReplayMismatchDto;
import exchange.api.dto.ReplicationDto;
import exchange.api.dto.SnapshotBookDto;
import exchange.api.dto.SnapshotCatalogDto;
import exchange.api.dto.SnapshotCheckDto;
import exchange.api.dto.SnapshotDetailDto;
import exchange.api.dto.SnapshotMismatchDto;
import exchange.api.dto.SnapshotSummaryDto;
import exchange.api.dto.TradeDto;
import exchange.api.dto.UnmarshalDto;
import exchange.domain.Account;
import exchange.domain.DepthSnapshot;
import exchange.domain.ExecutionReport;
import exchange.domain.Instrument;
import exchange.domain.Mark;
import exchange.domain.NewOrder;
import exchange.domain.Order;
import exchange.domain.Position;
import exchange.domain.Price;
import exchange.domain.Trade;
import exchange.durability.DurableStatus;
import exchange.engine.MatchResult;
import exchange.journal.Journal;
import exchange.journal.JournalChain;
import exchange.journal.JournalKind;
import exchange.journal.JournalOutcome;
import exchange.journal.JournalRecord;
import exchange.journal.ReplayMismatch;
import exchange.journal.ReplayReport;
import exchange.snapshot.BookImage;
import exchange.snapshot.ExchangeSnapshot;
import exchange.snapshot.SnapshotMismatch;
import exchange.snapshot.SnapshotReport;
import exchange.snapshot.SnapshotStore;
import exchange.snapshot.SymbolBook;
import exchange.replicate.ReplicaRecord;
import exchange.replicate.ReplicationStatus;
import exchange.unmarshal.DecodedCommand;
import exchange.unmarshal.UnmarshalStatus;

import java.util.ArrayList;
import java.util.List;

/** Formats engine ticks as the instrument's decimal price strings. */
public final class ViewMapper {
    public AccountDto account(Account account) {
        return new AccountDto(account.id(), account.name());
    }

    public InstrumentDto instrument(Instrument instrument) {
        return new InstrumentDto(
                instrument.symbol(),
                instrument.description(),
                instrument.priceScale(),
                instrument.tickSize(),
                instrument.lotSize()
        );
    }

    public OrderDto order(Order order, Instrument instrument) {
        return new OrderDto(
                order.id(),
                order.clientOrderId(),
                order.symbol(),
                order.side(),
                order.type(),
                order.timeInForce(),
                money(order.priceTicks(), instrument),
                order.quantity(),
                order.executedQuantity(),
                order.leavesQuantity(),
                order.status(),
                order.rejectReason(),
                order.sequence(),
                order.accountId(),
                order.prevention(),
                order.preventedQuantity()
        );
    }

    public TradeDto trade(Trade trade, Instrument instrument) {
        return new TradeDto(
                trade.tradeId(),
                trade.symbol(),
                Price.format(trade.priceTicks(), instrument.priceScale()),
                trade.quantity(),
                trade.aggressorOrderId(),
                trade.restingOrderId(),
                trade.aggressorSide(),
                trade.sequence()
        );
    }

    public ExecutionReportDto report(ExecutionReport report, Instrument instrument) {
        return new ExecutionReportDto(
                report.orderId(),
                report.clientOrderId(),
                report.symbol(),
                report.accountId(),
                report.execType(),
                report.orderStatus(),
                report.side(),
                report.type(),
                report.timeInForce(),
                money(report.orderPriceTicks(), instrument),
                report.orderQuantity(),
                report.lastQuantity(),
                money(report.lastPriceTicks(), instrument),
                report.cumulativeQuantity(),
                report.leavesQuantity(),
                report.tradeId(),
                report.rejectReason(),
                report.text(),
                report.sequence(),
                report.prevention(),
                report.preventedQuantity()
        );
    }

    public DepthDto depth(DepthSnapshot snapshot, Instrument instrument) {
        return new DepthDto(
                snapshot.symbol(),
                snapshot.sequence(),
                snapshot.bids().stream().map(level -> level(level, instrument)).toList(),
                snapshot.asks().stream().map(level -> level(level, instrument)).toList()
        );
    }

    public OrdersDto orders(String symbol, List<Order> orders, Instrument instrument) {
        return new OrdersDto(symbol, orders.stream().map(order -> order(order, instrument)).toList());
    }

    public PositionDto position(Position position, Instrument instrument, DepthSnapshot depth, Long lastTradeTicks) {
        return position(position, instrument, Mark.price(depth, lastTradeTicks));
    }

    public PositionDto position(Position position, Instrument instrument, Long markTicks) {
        Long unrealized = Mark.unrealized(position, markTicks);
        return new PositionDto(
                position.accountId(),
                position.symbol(),
                position.netQuantity(),
                position.exposure(),
                position.isFlat() ? null : Price.format(position.averagePriceTicks(), instrument.priceScale()),
                Price.format(position.openCostTicks(), instrument.priceScale()),
                Price.formatSigned(position.realizedPnlTicks(), instrument.priceScale()),
                unrealized == null ? null : Price.formatSigned(unrealized, instrument.priceScale()),
                markTicks == null ? null : Price.format(markTicks, instrument.priceScale()),
                position.buyQuantity(),
                position.sellQuantity(),
                position.tradeCount(),
                position.sequence()
        );
    }

    public JournalDto journal(Journal.Snapshot snapshot, List<Instrument> instruments, int limit, String symbol) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<JournalEntryDto> entries = new ArrayList<>();
        List<JournalRecord> all = snapshot.entries();
        for (int i = all.size() - 1; i >= 0 && entries.size() < limit; i--) {
            JournalEntryDto dto = entry(all.get(i), instruments);
            if (symbol != null && (dto.symbol() == null || !dto.symbol().equalsIgnoreCase(symbol))) {
                continue;
            }
            entries.add(dto);
        }
        return new JournalDto(
                snapshot.capacity(),
                snapshot.appended(),
                snapshot.retained(),
                snapshot.dropped(),
                snapshot.pending(),
                JournalChain.hex(snapshot.chain()),
                List.copyOf(entries)
        );
    }

    public ReplicationDto replication(ReplicationStatus status, int limit) {
        if (limit < 1) {
            throw new IllegalArgumentException("limit must be positive");
        }
        List<ReplicaEntryDto> entries = new ArrayList<>();
        List<ReplicaRecord> all = status.entries();
        for (int i = all.size() - 1; i >= 0 && entries.size() < limit; i--) {
            ReplicaRecord record = all.get(i);
            entries.add(new ReplicaEntryDto(
                    record.index(),
                    record.ringSequence(),
                    JournalChain.hex(record.chain()),
                    record.line(),
                    record.bytes()
            ));
        }
        return new ReplicationDto(
                status.running(),
                status.confirmedIndex(),
                JournalChain.hex(status.confirmedChain()),
                status.primaryAppended(),
                JournalChain.hex(status.primaryChain()),
                status.pending(),
                status.lag(),
                status.inStep(),
                status.chainsEqual(),
                status.prefixMatches(),
                status.chainValid(),
                status.rejected(),
                status.abandoned(),
                status.dropped(),
                status.retained(),
                status.lastReject() == null ? null : status.lastReject().name(),
                status.lastRejectDetail(),
                status.lastRejectIndex(),
                status.bytes(),
                status.capacity(),
                List.copyOf(entries)
        );
    }

    public UnmarshalDto unmarshal(UnmarshalStatus status, List<Instrument> instruments) {
        return new UnmarshalDto(
                status.decoded(),
                status.rejected(),
                status.malformed(),
                status.lastReject() == null ? null : status.lastReject().name(),
                status.lastRejectDetail(),
                status.lastRejectIndex(),
                status.command() == null ? null : command(status.command(), instruments)
        );
    }

    private static DecodedCommandDto command(DecodedCommand command, List<Instrument> instruments) {
        NewOrder order = command.order();
        if (order == null) {
            return new DecodedCommandDto(
                    command.index(),
                    command.kind().name(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    null,
                    command.cancelOrderId(),
                    command.line(),
                    null
            );
        }
        return new DecodedCommandDto(
                command.index(),
                command.kind().name(),
                order.symbol(),
                order.side().name(),
                order.type().name(),
                order.timeInForce().name(),
                journalPrice(order.priceTicks(), order.symbol(), instruments),
                order.priceTicks(),
                order.quantity(),
                order.clientOrderId(),
                order.accountId(),
                null,
                command.line(),
                order.prevention().name()
        );
    }

    public SnapshotCatalogDto snapshots(SnapshotStore.Catalog catalog) {
        List<SnapshotSummaryDto> entries = new ArrayList<>();
        for (ExchangeSnapshot shot : catalog.entries()) {
            entries.add(summary(shot));
        }
        return new SnapshotCatalogDto(
                catalog.capacity(),
                catalog.taken(),
                catalog.retained(),
                catalog.dropped(),
                List.copyOf(entries)
        );
    }

    public SnapshotDetailDto snapshot(ExchangeSnapshot shot, List<Instrument> instruments) {
        BookImage image = shot.image();
        List<OrderDto> orders = new ArrayList<>();
        for (Order order : image.orders()) {
            orders.add(order(order, instrument(order.symbol(), instruments)));
        }
        List<PositionDto> positions = new ArrayList<>();
        for (Position position : image.positions()) {
            Instrument instrument = instrument(position.symbol(), instruments);
            positions.add(position(position, instrument, image.depth(position.symbol()), image.lastTradePrice(position.symbol())));
        }
        List<SnapshotBookDto> books = new ArrayList<>();
        for (SymbolBook book : image.books()) {
            Instrument instrument = instrument(book.symbol(), instruments);
            List<TradeDto> trades = new ArrayList<>();
            for (Trade trade : book.trades()) {
                trades.add(trade(trade, instrument));
            }
            books.add(new SnapshotBookDto(book.symbol(), book.sequence(), book.resting(), List.copyOf(trades)));
        }
        SnapshotSummaryDto counts = summary(shot);
        return new SnapshotDetailDto(
                counts.id(),
                counts.journalIndex(),
                counts.chain(),
                counts.nextOrderId(),
                counts.nextTradeId(),
                counts.nextSequence(),
                counts.orderCount(),
                counts.working(),
                counts.positionCount(),
                counts.tradeCount(),
                List.copyOf(orders),
                List.copyOf(positions),
                List.copyOf(books)
        );
    }

    public SnapshotCheckDto snapshotCheck(SnapshotReport report) {
        List<SnapshotMismatchDto> mismatches = new ArrayList<>();
        for (SnapshotMismatch mismatch : report.mismatches()) {
            if (mismatches.size() == 32) {
                break;
            }
            mismatches.add(new SnapshotMismatchDto(
                    mismatch.scope(),
                    mismatch.index(),
                    mismatch.field(),
                    mismatch.expected(),
                    mismatch.actual()
            ));
        }
        return new SnapshotCheckDto(
                report.snapshotId(),
                report.journalIndex(),
                JournalChain.hex(report.journalChain()),
                report.liveAppended(),
                report.liveDropped(),
                report.anchored(),
                report.recoverable(),
                report.prefixChecked(),
                report.suffixApplied(),
                report.suffixMatched(),
                report.imageAgrees(),
                report.agrees(),
                List.copyOf(mismatches)
        );
    }

    private SnapshotSummaryDto summary(ExchangeSnapshot shot) {
        BookImage image = shot.image();
        return new SnapshotSummaryDto(
                shot.id(),
                shot.journalIndex(),
                JournalChain.hex(shot.journalChain()),
                image.nextOrderId(),
                image.nextTradeId(),
                image.nextSequence(),
                image.orders().size(),
                image.workingCount(),
                image.positions().size(),
                image.tradeCount()
        );
    }

    private static Instrument instrument(String symbol, List<Instrument> instruments) {
        for (Instrument instrument : instruments) {
            if (instrument.symbol().equalsIgnoreCase(symbol)) {
                return instrument;
            }
        }
        throw new IllegalArgumentException("unknown symbol " + symbol);
    }

    public ReplayDto replay(ReplayReport report) {
        List<ReplayMismatchDto> mismatches = new ArrayList<>();
        for (ReplayMismatch mismatch : report.mismatches()) {
            if (mismatches.size() == 32) {
                break;
            }
            mismatches.add(new ReplayMismatchDto(
                    mismatch.index(),
                    mismatch.field(),
                    mismatch.expected(),
                    mismatch.actual()
            ));
        }
        return new ReplayDto(
                report.appended(),
                report.retained(),
                report.dropped(),
                report.pending(),
                report.chainValid(),
                report.complete(),
                report.compared(),
                report.matched(),
                List.copyOf(mismatches)
        );
    }

    public PlaceOrderResponse place(MatchResult result, Instrument instrument) {
        return new PlaceOrderResponse(
                order(result.order(), instrument),
                result.trades().stream().map(trade -> trade(trade, instrument)).toList(),
                result.reports().stream().map(report -> report(report, instrument)).toList()
        );
    }

    private static DepthDto.Level level(exchange.domain.DepthLevel level, Instrument instrument) {
        return new DepthDto.Level(
                Price.format(level.priceTicks(), instrument.priceScale()),
                level.quantity(),
                level.orderCount()
        );
    }

    private JournalEntryDto entry(JournalRecord record, List<Instrument> instruments) {
        NewOrder order = record.order();
        JournalOutcome outcome = record.outcome();
        String symbol = outcome != null && outcome.symbol() != null
                ? outcome.symbol()
                : order == null ? null : order.symbol();
        boolean applied = outcome != null && outcome.applied();
        Long orderId = applied ? Long.valueOf(outcome.orderId()) : null;
        Long engineSequence = applied ? Long.valueOf(outcome.engineSequence()) : null;
        return new JournalEntryDto(
                record.index(),
                record.ringSequence(),
                record.kind().name(),
                symbol,
                order == null ? null : order.side(),
                order == null ? null : order.type(),
                order == null ? null : order.timeInForce(),
                order == null ? null : journalPrice(order.priceTicks(), symbol, instruments),
                order == null ? null : order.quantity(),
                order == null ? null : order.clientOrderId(),
                order == null ? null : order.accountId(),
                record.kind() == JournalKind.CANCEL ? record.cancelOrderId() : null,
                outcome != null,
                applied,
                orderId,
                applied ? outcome.status() : null,
                engineSequence,
                outcome == null ? List.of() : outcome.tradeIds(),
                applied ? outcome.rejectReason() : null,
                outcome == null ? null : outcome.fault(),
                outcome == null ? null : outcome.faultMessage(),
                record.line(),
                JournalChain.hex(record.chain()),
                order == null ? null : order.prevention().name()
        );
    }

    public DurableDto durability(DurableStatus status) {
        List<DurableEntryDto> entries = new ArrayList<>();
        for (DurableStatus.Entry entry : status.entries()) {
            entries.add(new DurableEntryDto(
                    entry.index(),
                    entry.chain(),
                    entry.line(),
                    entry.applied(),
                    entry.orderId()
            ));
        }
        return new DurableDto(
                status.enabled(),
                status.directory(),
                status.appended(),
                status.firstIndex(),
                status.dropped(),
                status.bytes(),
                status.chain(),
                status.snapshots(),
                status.tornSnapshots(),
                status.newestSnapshotId(),
                status.newestSnapshotIndex(),
                status.recoverySnapshotId(),
                status.recoveryIndex(),
                status.suffixApplied(),
                status.suffixMatched(),
                status.genesis(),
                status.tornBytes(),
                status.fault(),
                List.copyOf(entries)
        );
    }

    private static String journalPrice(Long ticks, String symbol, List<Instrument> instruments) {
        if (ticks == null) {
            return null;
        }
        if (symbol != null) {
            for (Instrument instrument : instruments) {
                if (instrument.symbol().equalsIgnoreCase(symbol)) {
                    return Price.format(ticks, instrument.priceScale());
                }
            }
        }
        return Long.toString(ticks);
    }

    private static String money(Long ticks, Instrument instrument) {
        if (ticks == null) {
            return null;
        }
        return Price.format(ticks, instrument.priceScale());
    }
}
