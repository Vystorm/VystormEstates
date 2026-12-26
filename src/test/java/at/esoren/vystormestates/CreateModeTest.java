package at.esoren.vystormestates;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/** /estates create &lt;name&gt; &lt;rent|buy&gt; &lt;price&gt;: a mistyped mode must not create a rental plot silently. */
class CreateModeTest {
    @Test void onlyRentAndBuyAreAccepted() {
        assertEquals(Plot.Mode.RENT, EstatesAdminActions.createMode("rent"));
        assertEquals(Plot.Mode.BUY, EstatesAdminActions.createMode("buy"));
        assertEquals(Plot.Mode.BUY, EstatesAdminActions.createMode("BUY"));
        assertEquals(Plot.Mode.RENT, EstatesAdminActions.createMode("Rent"));
        assertNull(EstatesAdminActions.createMode("byu"));
        assertNull(EstatesAdminActions.createMode("100"));
        assertNull(EstatesAdminActions.createMode(""));
        assertNull(EstatesAdminActions.createMode(null));
    }
}
