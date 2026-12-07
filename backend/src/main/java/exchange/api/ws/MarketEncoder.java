package exchange.api.ws;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import exchange.api.Json;
import exchange.api.ViewMapper;
import exchange.domain.DepthSnapshot;
import exchange.domain.ExecutionReport;
import exchange.domain.Instrument;
import exchange.domain.Position;
import exchange.domain.Trade;
import exchange.engine.MarketUpdate;
import exchange.engine.MatchingEngine;

import java.util.ArrayList;
import java.util.List;

/** JSON text for the market socket. Field names match the REST views. */
public final class MarketEncoder {
    private final ObjectMapper json = Json.mapper();
    private final ViewMapper views = new ViewMapper();

    public String snapshot(MatchingEngine engine, String symbol, String account, int depth, int trades) {
        Instrument instrument = engine.requireInstrument(symbol);
        String accountId = account == null || account.isBlank() ? null : engine.requireAccount(account).id();
        ObjectNode node = json.createObjectNode();
        node.put("type", "snapshot");
        node.put("symbol", instrument.symbol());
        if (accountId == null) {
            node.putNull("account");
        } else {
            node.put("account", accountId);
        }
        node.set("book", json.valueToTree(views.depth(engine.depth(instrument.symbol(), depth), instrument)));
        node.set("trades", json.valueToTree(engine.trades(instrument.symbol(), trades).stream()
                .map(trade -> views.trade(trade, instrument))
                .toList()));
        node.set("orders", json.valueToTree(engine.orders(instrument.symbol(), true, accountId).stream()
                .map(order -> views.order(order, instrument))
                .toList()));
        List<Position> positions = accountId == null ? engine.allPositions() : engine.positions(accountId);
        node.set("positions", json.valueToTree(positions.stream().map(position -> position(engine, position)).toList()));
        node.set("reports", json.valueToTree(engine.reports(instrument.symbol(), accountId, 20).stream()
                .map(report -> views.report(report, engine.requireInstrument(report.symbol())))
                .toList()));
        return write(node);
    }

    public List<String> incremental(MatchingEngine engine, Subscription view, MarketUpdate update) {
        List<String> messages = new ArrayList<>();
        if (view.symbol().equals(update.symbol())) {
            Instrument instrument = engine.requireInstrument(update.symbol());
            messages.add(book(instrument, trim(update.depth(), view.depth())));
            for (Trade trade : update.trades()) {
                messages.add(trade(instrument, trade));
            }
            for (ExecutionReport report : update.reports()) {
                if (view.account() == null || view.account().equals(report.accountId())) {
                    messages.add(execution(engine.requireInstrument(report.symbol()), report));
                }
            }
        }
        for (Position position : update.positions()) {
            if (view.account() == null || view.account().equals(position.accountId())) {
                messages.add(positionMessage(engine, position));
            }
        }
        return messages;
    }

    public String pong() {
        ObjectNode node = json.createObjectNode();
        node.put("type", "pong");
        return write(node);
    }

    public String unsubscribed() {
        ObjectNode node = json.createObjectNode();
        node.put("type", "unsubscribed");
        return write(node);
    }

    public String error(String code, String message) {
        ObjectNode node = json.createObjectNode();
        node.put("type", "error");
        node.put("code", code);
        node.put("message", message);
        return write(node);
    }

    private String book(Instrument instrument, DepthSnapshot depth) {
        ObjectNode node = (ObjectNode) json.valueToTree(views.depth(depth, instrument));
        node.put("type", "book");
        return write(node);
    }

    private String trade(Instrument instrument, Trade trade) {
        ObjectNode node = json.createObjectNode();
        node.put("type", "trade");
        node.set("trade", json.valueToTree(views.trade(trade, instrument)));
        return write(node);
    }

    private String execution(Instrument instrument, ExecutionReport report) {
        ObjectNode node = json.createObjectNode();
        node.put("type", "execution");
        node.set("report", json.valueToTree(views.report(report, instrument)));
        return write(node);
    }

    private String positionMessage(MatchingEngine engine, Position position) {
        ObjectNode node = json.createObjectNode();
        node.put("type", "position");
        node.set("position", json.valueToTree(position(engine, position)));
        return write(node);
    }

    private exchange.api.dto.PositionDto position(MatchingEngine engine, Position position) {
        Instrument instrument = engine.requireInstrument(position.symbol());
        Long last = engine.trades(position.symbol(), 1).stream().findFirst().map(Trade::priceTicks).orElse(null);
        return views.position(position, instrument, engine.depth(position.symbol(), 1), last);
    }

    private static DepthSnapshot trim(DepthSnapshot depth, int levels) {
        return new DepthSnapshot(
                depth.symbol(),
                depth.sequence(),
                depth.bids().stream().limit(levels).toList(),
                depth.asks().stream().limit(levels).toList()
        );
    }

    private String write(ObjectNode node) {
        try {
            return json.writeValueAsString(node);
        } catch (com.fasterxml.jackson.core.JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
