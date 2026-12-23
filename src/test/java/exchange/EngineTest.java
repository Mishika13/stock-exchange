package exchange;

import static exchange.Engine.Side.*;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

class EngineTest {
    private static Engine.Order o(long id, Engine.Side s, long price, long q) {
        return new Engine.Order(id, id, "ABC", s, price, q);
    }

    @Test void bestPriceThenOldestFirst() {
        var e = new Engine();
        e.submit(o(1, SELL, 101, 5)); e.submit(o(2, SELL, 100, 5)); e.submit(o(3, SELL, 100, 5));
        var t = e.submit(o(4, BUY, 101, 12));
        assertEquals(List.of(2L, 3L, 1L), t.stream().map(Engine.Trade::sellOrderId).toList());
        assertEquals(List.of(new Engine.Level(101, 3)), e.snapshot("ABC").get("asks"));
    }

    @Test void marketRemainderDoesNotRest() {
        var e = new Engine();
        e.submit(o(1, SELL, 100, 2));
        assertEquals(1, e.submit(o(2, BUY, 0, 5)).size());
        assertTrue(e.snapshot("ABC").get("bids").isEmpty());
    }

    @Test void onlyOwnerCanCancel() {
        var e = new Engine();
        e.submit(o(1, BUY, 99, 5));
        assertFalse(e.cancel(1, 2));
        assertTrue(e.cancel(1, 1));
        assertTrue(e.submit(o(3, SELL, 99, 5)).isEmpty());
    }
}
