package exchange.api.dto;

import java.util.List;

public record DepthDto(String symbol, long sequence, List<Level> bids, List<Level> asks) {
    public record Level(String price, long quantity, int orderCount) {
    }
}
