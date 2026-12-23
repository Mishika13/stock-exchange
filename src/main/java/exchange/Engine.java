package exchange;

import java.util.*;

/** Price-time priority matching. Prices are in paise to avoid rounding errors. */
public class Engine {
    public enum Side { BUY, SELL }

    public static final class Order {
        public final long id, userId, price; // price 0 means market order
        public final String symbol;
        public final Side side;
        public long remaining;

        public Order(long id, long userId, String symbol, Side side, long price, long quantity) {
            if (quantity <= 0 || price < 0) throw new IllegalArgumentException("Invalid price or quantity");
            this.id = id; this.userId = userId; this.symbol = symbol;
            this.side = side; this.price = price; this.remaining = quantity;
        }
    }

    public record Trade(long buyOrderId, long sellOrderId, long price, long quantity) {}

    private static final class Book {
        // ids increase with time, so they break ties between equal prices
        final PriorityQueue<Order> bids = new PriorityQueue<>(
            Comparator.<Order>comparingLong(o -> -o.price).thenComparingLong(o -> o.id));
        final PriorityQueue<Order> asks = new PriorityQueue<>(
            Comparator.<Order>comparingLong(o -> o.price).thenComparingLong(o -> o.id));
    }

    private final Map<String, Book> books = new HashMap<>();
    private final Map<Long, Order> open = new HashMap<>();

    private Book book(String symbol) { return books.computeIfAbsent(symbol, s -> new Book()); }

    private void rest(Order o) {
        (o.side == Side.BUY ? book(o.symbol).bids : book(o.symbol).asks).add(o);
        open.put(o.id, o);
    }

    /** Reload a resting limit order after a restart. */
    public void restore(Order o) { rest(o); }

    public List<Trade> submit(Order in) {
        var other = in.side == Side.BUY ? book(in.symbol).asks : book(in.symbol).bids;
        var trades = new ArrayList<Trade>();
        while (in.remaining > 0 && !other.isEmpty()) {
            Order best = other.peek();
            boolean crosses = in.price == 0
                || (in.side == Side.BUY ? best.price <= in.price : best.price >= in.price);
            if (!crosses) break;
            long q = Math.min(in.remaining, best.remaining);
            in.remaining -= q;
            best.remaining -= q;
            trades.add(in.side == Side.BUY
                ? new Trade(in.id, best.id, best.price, q)
                : new Trade(best.id, in.id, best.price, q));
            if (best.remaining == 0) { other.poll(); open.remove(best.id); }
        }
        if (in.remaining > 0 && in.price > 0) rest(in); // unfilled market quantity is dropped
        return trades;
    }

    public boolean cancel(long orderId, long userId) {
        Order o = open.get(orderId);
        if (o == null || o.userId != userId) return false;
        (o.side == Side.BUY ? book(o.symbol).bids : book(o.symbol).asks).remove(o);
        open.remove(orderId);
        return true;
    }

    public record Level(long price, long quantity) {}

    public Map<String, List<Level>> snapshot(String symbol) {
        Book b = books.getOrDefault(symbol, new Book());
        return Map.of("bids", levels(b.bids), "asks", levels(b.asks));
    }

    private List<Level> levels(PriorityQueue<Order> q) {
        var copy = new PriorityQueue<>(q);
        var out = new LinkedHashMap<Long, Long>();
        while (!copy.isEmpty()) { Order o = copy.poll(); out.merge(o.price, o.remaining, Long::sum); }
        return out.entrySet().stream().map(e -> new Level(e.getKey(), e.getValue())).toList();
    }
}
