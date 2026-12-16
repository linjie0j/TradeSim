package com.tradesim.testing;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static com.tradesim.testing.TestDatabaseGuard.*;

class ReleaseDatabaseGuardTest {
    @Test void refusesUnexpectedTargets() {
        var url = urlFor("11972");
        verifyServer(url, "trade_sim_test", 11972, "8.0.46");
        assertThrows(IllegalStateException.class, () -> urlFor("11971"));
        assertThrows(IllegalStateException.class, () -> verifyServer(url, "trade_sim", 11972, "8.0.46"));
        assertThrows(IllegalStateException.class, () -> verifyServer(url, "trade_sim_test", 3306, "8.0.46"));
        assertThrows(IllegalStateException.class, () -> verifyServer(url, "trade_sim_test", 11972, "26.10.0"));
    }
}
