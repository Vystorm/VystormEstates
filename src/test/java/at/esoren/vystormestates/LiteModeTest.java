package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class LiteModeTest {
    @Test void freeRentExtendsUntilLimitAndCanBeTakenAfterExpiry() {
        Plot p = new Plot("shop", "world", 0, 0, 0, 1, 1, 1, Plot.Mode.RENT, 0, 10, 20);
        UUID a = UUID.randomUUID(), b = UUID.randomUUID();
        LiteMode.take(p, a, "Alice", 100);
        assertEquals(110, p.until);
        LiteMode.take(p, b, "Bob", 101);
        assertEquals(a, p.owner);
        LiteMode.take(p, a, "Alice", 101);
        LiteMode.take(p, a, "Alice", 101);
        assertEquals(120, p.until);
        LiteMode.take(p, b, "Bob", 120);
        assertEquals(b, p.owner);
        assertEquals(130, p.until);
    }

    @Test void onlyFreeSalesCanBeClaimed() {
        Plot p = new Plot("shop", "world", 0, 0, 0, 1, 1, 1, Plot.Mode.BUY, 50, 0, 0);
        UUID owner = UUID.randomUUID();
        LiteMode.take(p, owner, "Alice", 100);
        assertNull(p.owner);
        p.price = 0;
        LiteMode.take(p, owner, "Alice", 100);
        LiteMode.take(p, UUID.randomUUID(), "Bob", 1000);
        assertEquals(owner, p.owner);
    }
}
