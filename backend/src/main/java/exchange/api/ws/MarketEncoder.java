package exchange.api.ws;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import exchange.api.Json;
import exchange.api.ViewMapper;
import exchange.api.dto.PositionDto;
import exchange.domain.DepthSnapshot;
import exchange.domain.ExecutionReport;
import exchange.domain.Instrument;
import exchange.domain.Trade;
import exchange.output.MarketPublication;
import exchange.output.QuotedPosition;
import exchange.output.SnapshotPublication;

import java.util.ArrayList;
import java.util.List;

/**
 * JSON text for the market socket. The publications are already copied off the
 * book, so this class does not read the engine. Field names match the REST views.
 */
public final class MarketEncoder {
    private final ObjectMapper json = Json.mapper();
    private final ViewMapper views = new ViewMapper();

    public String snapshot(SnapshotPublication image) {
        Instrument instrument = image.instrument();
        ObjectNode node = json.createObjectNode();
        node.put("type", "snapshot");
        node.put("symbol", instrument.symbol());
        if (image.account() == null) {
            node.putNull("account");
        } else {
            node.put("account", image.account());
        }
        node.set("book", json.valueToTree(views.depth(image.book(), instrument)));
        node.set("trades", json.valueToTree(image.trades().stream()
                .map(trade -> views.trade(trade, instrument))
                .toList()));
        node.set("orders", json.valueToTree(image.orders().stream()
                .map(order -> views.order(order, instrument))
                .toList()));
        node.set("positions", json.valueToTree(image.positions().stream().map(this::position).toList()));
        node.set("reports", json.valueToTree(image.reports().stream()
                .map(report -> views.report(report, instrumentFor(instrument, report.symbol())))
                .toList()));
        return write(node);
    }

    public List<String> incremental(Subscription view, MarketPublication update) {
        List<String> messages = new ArrayList<>();
        if (view.symbol().equals(update.symbol())) {
            Instrument instrument = update.instrument();
            messages.add(book(instrument, trim(update.depth(), view.depth())));
            for (Trade trade : update.trades()) {
                messages.add(trade(instrument, trade));
            }
            for (ExecutionReport report : update.reports()) {
                if (view.account() == null || view.account().equals(report.accountId())) {
                    messages.add(execution(instrumentFor(instrument, report.symbol()), report));
                }
            }
        }
        for (QuotedPosition position : update.positions()) {
            if (view.account() == null || view.account().equals(position.position().accountId())) {
                messages.add(positionMessage(position));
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

    private String positionMessage(QuotedPosition position) {
        ObjectNode node = json.createObjectNode();
        node.put("type", "position");
        node.set("position", json.valueToTree(position(position)));
        return write(node);
    }

    private PositionDto position(QuotedPosition quoted) {
        return views.position(quoted.position(), quoted.instrument(), quoted.markTicks());
    }

    private static Instrument instrumentFor(Instrument book, String symbol) {
        if (!book.symbol().equals(symbol)) {
            throw new IllegalArgumentException("report symbol " + symbol + " is not " + book.symbol());
        }
        return book;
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
        } catch (JsonProcessingException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
