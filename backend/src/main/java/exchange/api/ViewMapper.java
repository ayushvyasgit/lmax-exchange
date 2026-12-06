package exchange.api;

import exchange.api.dto.DepthDto;
import exchange.api.dto.ExecutionReportDto;
import exchange.api.dto.InstrumentDto;
import exchange.api.dto.OrderDto;
import exchange.api.dto.OrdersDto;
import exchange.api.dto.PlaceOrderResponse;
import exchange.api.dto.TradeDto;
import exchange.domain.DepthSnapshot;
import exchange.domain.ExecutionReport;
import exchange.domain.Instrument;
import exchange.domain.Order;
import exchange.domain.Price;
import exchange.domain.Trade;
import exchange.engine.MatchResult;

import java.util.List;

/** Formats engine ticks as the instrument's decimal price strings. */
public final class ViewMapper {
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
                order.sequence()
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
                report.execType(),
                report.orderStatus(),
                report.side(),
                report.lastQuantity(),
                money(report.lastPriceTicks(), instrument),
                report.cumulativeQuantity(),
                report.leavesQuantity(),
                report.tradeId(),
                report.rejectReason(),
                report.text(),
                report.sequence()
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

    private static String money(Long ticks, Instrument instrument) {
        if (ticks == null) {
            return null;
        }
        return Price.format(ticks, instrument.priceScale());
    }
}
