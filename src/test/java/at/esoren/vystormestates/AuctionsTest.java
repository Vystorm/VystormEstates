package at.esoren.vystormestates;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class AuctionsTest {
    private static final UUID A = UUID.randomUUID(), B = UUID.randomUUID();

    @Test
    void givenBids_whenPlaced_thenMinimumIncrementAndOutbidHold(@TempDir Path dir) throws Exception {
        Auctions auctions = new Auctions(dir.resolve("auctions.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        assertTrue(auctions.start("Hill", 1_000_000, 100));
        assertFalse(auctions.start("hill", 1_000_000, 100), "one auction per plot, name case-insensitive");
        assertEquals("low", auctions.bid("Hill", A, "A", 99, 0, 10, 0, 0).code());
        var first = auctions.bid("Hill", A, "A", 100, 0, 10, 0, 0);
        assertEquals("ok", first.code());
        assertNull(first.outbid());
        assertEquals("own", auctions.bid("Hill", A, "A", 200, 0, 10, 0, 0).code());
        assertEquals("low", auctions.bid("Hill", B, "B", 105, 0, 10, 0, 0).code());
        var second = auctions.bid("Hill", B, "B", 110, 0, 10, 0, 0);
        assertEquals("ok", second.code());
        assertEquals(A, second.outbid().bidder());
        assertEquals(100, second.outbid().bid());
        Auctions back = new Auctions(dir.resolve("auctions.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        assertEquals(B, back.of("Hill").orElseThrow().bidder());
        assertEquals(2, back.of("Hill").orElseThrow().bids());
    }

    @Test
    void givenLateBid_whenPlaced_thenDeadlineMovesAndDueAfterwards(@TempDir Path dir) throws Exception {
        Auctions auctions = new Auctions(dir.resolve("a.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        auctions.start("Bay", 10_000, 0);
        var late = auctions.bid("Bay", A, "A", 5, 9_000, 1, 2_000, 2_000);
        assertEquals(11_000, late.auction().end());
        assertTrue(auctions.due(10_500).isEmpty());
        assertEquals(1, auctions.due(11_000).size());
        assertEquals("closed", auctions.bid("Bay", B, "B", 50, 11_000, 1, 0, 0).code());
        assertNotNull(auctions.remove("Bay"));
        assertFalse(auctions.running("Bay"));
    }
}
