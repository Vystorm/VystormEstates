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
        Auctions auctions = new Auctions(dir.resolve("auctions.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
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
        Auctions back = new Auctions(dir.resolve("auctions.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        assertEquals(B, back.of("Hill").orElseThrow().bidder());
        assertEquals(2, back.of("Hill").orElseThrow().bids());
    }

    @Test
    void failedStartAndRemovalKeepPreviousState(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("auctions.yml");
        var files = org.mockito.Mockito.mock(Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.class);
        org.mockito.Mockito.doThrow(new java.io.IOException()).doNothing().doNothing().doThrow(new java.io.IOException())
                .when(files).write(org.mockito.Mockito.eq(file), org.mockito.ArgumentMatchers.any(byte[].class));
        Auctions a = new Auctions(file, files, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        assertThrows(java.io.IOException.class, () -> a.start("Hill", 100, 1));
        assertFalse(a.running("Hill"));
        a.start("Hill", 100, 1);
        a.bid("Hill", A, "A", 2, 0, 1, 0, 0);
        assertThrows(java.io.IOException.class, () -> a.remove("Hill"));
        assertEquals(A, a.of("Hill").orElseThrow().bidder());
    }

    @Test
    void rejectedOutbidRefundSurvivesRestartAndIsPaidOnce(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("auctions.yml");
        var files = Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT;
        Auctions auctions = new Auctions(file, files, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        auctions.start("Bay", 100, 1);
        auctions.bid("Bay", A, "A", 10, 0, 1, 0, 0);
        auctions.bid("Bay", B, "B", 15, 0, 1, 0, 0);
        assertEquals(0, auctions.leading(A));
        assertEquals(1, auctions.leading(B));
        auctions.payRefunds(r -> false, r -> fail());
        Auctions restarted = new Auctions(file, files, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        var receipts = new java.util.ArrayList<Auctions.Refund>();
        restarted.payRefunds(r -> true, receipts::add);
        restarted.payRefunds(r -> fail(), r -> fail());
        assertEquals(1, receipts.size());
        assertEquals(A, receipts.getFirst().player());
        assertEquals(10, receipts.getFirst().amount());
    }

    @Test
    void damagedBidIsHeldAndPreservedWhileOtherAuctionsChange(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("auctions.yml");
        java.nio.file.Files.writeString(file, "auctions:\n  broken:\n    bidder: invalid-uuid\n    bid: 120\n");
        var files = Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT;
        Auctions auctions = new Auctions(file, files, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        assertTrue(auctions.running("BROKEN"));
        assertTrue(auctions.due(Long.MAX_VALUE).isEmpty());
        assertFalse(auctions.start("Broken", 100, 1));
        auctions.start("Bay", 100, 1);
        var saved = org.bukkit.configuration.file.YamlConfiguration.loadConfiguration(file.toFile());
        assertEquals("invalid-uuid", saved.getString("auctions.broken.bidder"));
        assertEquals(120, saved.getDouble("auctions.broken.bid"));
        saved.set("auctions.broken.bidder", A.toString());
        saved.save(file.toFile());
        assertEquals(A, new Auctions(file, files, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT).of("broken").orElseThrow().bidder());
    }

    @Test
    void interruptedDepositIsNeverIssuedTwice(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("auctions.yml");
        var files = Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT;
        Auctions auctions = new Auctions(file, files, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
        auctions.start("Bay", 100, 1);
        auctions.bid("Bay", A, "A", 10, 0, 1, 0, 0);
        auctions.remove("Bay", true);
        auctions.payRefunds(r -> { throw new IllegalStateException("unknown outcome"); }, r -> fail());
        new Auctions(file, files, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT).payRefunds(r -> fail(), r -> fail());
    }

    @Test
    void givenLateBid_whenPlaced_thenDeadlineMovesAndDueAfterwards(@TempDir Path dir) throws Exception {
        Auctions auctions = new Auctions(dir.resolve("a.yml"), Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT, Vystorm.vystorm_core.config.YamlFilesInterface.DEFAULT);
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
