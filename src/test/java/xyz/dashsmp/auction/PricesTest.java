package xyz.dashsmp.auction;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PricesTest {
    @Test void suffixes() {
        assertEquals(1500.0, Prices.parse("1.5k",1,1e12));
        assertEquals(2e9, Prices.parse("2B",1,1e12));
        assertEquals(1e12, Prices.parse("1t",1,1e12));
    }
    @Test void invalid() {
        for (String s : new String[]{"NaN","Infinity","-1","0","1e9","1.001","2t","1,000","1kabc"})
            assertThrows(RuntimeException.class, () -> Prices.parse(s,1,1e12));
    }
}
